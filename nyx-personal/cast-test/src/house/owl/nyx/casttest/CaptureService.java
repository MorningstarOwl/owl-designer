package house.owl.nyx.casttest;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * Captures what other apps play (and, if asked, the screen) and writes one line of numbers a second to logcat (tag
 * CastTest) and files/log.jsonl. A quiet tone of its own runs for the first three seconds: if that is heard and another
 * app is not, the silence is the other app's or Samsung's doing and not a fault here.
 */
public final class CaptureService extends Service {
    static final String TAG = "CastTest";
    static volatile String last = "Not running.";
    private static final int RATE = 48000, MAX_SECONDS = 20 * 60;

    static volatile boolean running;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread pictures;
    private PowerManager.WakeLock awake;
    private volatile int frames;
    private volatile double mean = -1, spread = -1;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || running) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("test", "Cast test", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "test").setSmallIcon(R.drawable.icon)
                .setContentTitle("Nyx cast test is measuring").build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        boolean picture = i.getBooleanExtra("picture", false);
        projection = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(i.getIntExtra("result", 0), i.getParcelableExtra("data", Intent.class));
        if (projection == null) {
            last = "Android gave no capture.";
            stopSelf();
            return START_NOT_STICKY;
        }
        pictures = new HandlerThread("pictures");
        pictures.start();
        Handler h = new Handler(pictures.getLooper());
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                event("projection stopped by Android, locked=" + locked());
                stopSelf();
            }
        }, h);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:casttest");
        awake.acquire((MAX_SECONDS + 60) * 1000L);
        running = true;
        event("start picture=" + picture);
        if (picture) watchScreen(h);
        new Thread(this::listen, "listen").start();
        new Thread(this::tone, "tone").start();
        return START_NOT_STICKY;
    }

    /** A quarter-size copy of the screen, reduced at once to its average brightness and how much it varies. */
    private void watchScreen(Handler h) {
        DisplayMetrics m = getResources().getDisplayMetrics();
        int w = m.widthPixels / 4 & ~1, ht = m.heightPixels / 4 & ~1;
        reader = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(r -> {
            try (Image im = r.acquireLatestImage()) {
                if (im == null) return;
                frames++;
                Image.Plane p = im.getPlanes()[0];
                ByteBuffer b = p.getBuffer();
                double sum = 0, squares = 0;
                int count = 0;
                for (int y = ht / 4; y < ht * 3 / 4; y += 4)                // the middle half: no bars, no camera hole
                    for (int x = 0; x < w; x += 4) {
                        int at = y * p.getRowStride() + x * p.getPixelStride();
                        double l = 0.299 * (b.get(at) & 255) + 0.587 * (b.get(at + 1) & 255) + 0.114 * (b.get(at + 2) & 255);
                        sum += l;
                        squares += l * l;
                        count++;
                    }
                mean = sum / count;
                spread = Math.sqrt(Math.max(0, squares / count - mean * mean));
            } catch (Exception e) {
                Log.w(TAG, "picture", e);
            }
        }, h);
        display = projection.createVirtualDisplay("casttest", w, ht, m.densityDpi / 4,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);
    }

    private void listen() {
        AudioRecord rec = null;
        try {
            AudioFormat f = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
            rec = new AudioRecord.Builder().setAudioFormat(f).setBufferSizeInBytes(RATE)
                    .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()).build();
            rec.startRecording();
            short[] buf = new short[RATE / 10 * 2];
            long end = SystemClock.elapsedRealtime() + MAX_SECONDS * 1000L;
            while (running && SystemClock.elapsedRealtime() < end) {
                double squares = 0;
                int peak = 0, got = 0, nonzero = 0;
                while (running && got < RATE * 2) {
                    int k = rec.read(buf, 0, buf.length);
                    if (k <= 0) throw new IllegalStateException("read returned " + k);
                    for (int s = 0; s < k; s++) {
                        int v = buf[s];
                        squares += (double) v * v;
                        peak = Math.max(peak, Math.abs(v));
                        if (v != 0) nonzero++;
                    }
                    got += k;
                }
                if (got > 0) line(Math.sqrt(squares / got), peak, 100.0 * nonzero / got);
            }
            event("listening ended");
        } catch (Exception e) {
            event("listening failed: " + e);
        } finally {
            if (rec != null) rec.release();
            stopSelf();
        }
    }

    private void tone() {
        short[] pcm = new short[RATE * 3];
        for (int s = 0; s < pcm.length; s++) pcm[s] = (short) (330 * Math.sin(2 * Math.PI * 440 * s / RATE));     // -40 dBFS
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
        t.write(pcm, 0, pcm.length);
        t.play();
        SystemClock.sleep(3300);
        t.release();
    }

    private boolean locked() { return getSystemService(KeyguardManager.class).isKeyguardLocked(); }

    private void line(double rms, int peak, double nonzero) {
        double db = rms < 0.01 ? -120 : 20 * Math.log10(rms / 32768);
        boolean lock = locked(), on = getSystemService(PowerManager.class).isInteractive();
        int players = getSystemService(AudioManager.class).getActivePlaybackConfigurations().size();
        write(String.format(Locale.ROOT, "{\"t\":%d,\"db\":%.1f,\"peak\":%d,\"nonzero\":%.0f,\"locked\":%b,\"screen\":%b,"
                + "\"players\":%d,\"frames\":%d,\"mean\":%.1f,\"spread\":%.1f}", System.currentTimeMillis(), db, peak, nonzero,
                lock, on, players, frames, mean, spread));
        last = (nonzero == 0 ? "Sound: silence" : String.format(Locale.ROOT, "Sound: heard, %.0f dB", db))
                + (display == null ? "" : String.format(Locale.ROOT, "\nPicture: brightness %.0f, detail %.0f", mean, spread));
        frames = 0;
    }

    private void event(String what) {
        write("{\"t\":" + System.currentTimeMillis() + ",\"event\":\"" + what.replace('"', '\'').replace('\\', '/') + "\"}");
        last = what;
    }

    private synchronized void write(String s) {
        Log.i(TAG, s);
        File dir = getExternalFilesDir(null);
        if (dir == null) return;
        try (FileWriter w = new FileWriter(new File(dir, "log.jsonl"), true)) {
            w.write(s + "\n");
        } catch (Exception e) {
            Log.w(TAG, "log file", e);
        }
    }

    @Override public void onDestroy() {
        if (running) event("stop");
        running = false;
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) projection.stop();
        if (pictures != null) pictures.quitSafely();
        if (awake != null && awake.isHeld()) awake.release();
        super.onDestroy();
    }
}
