package house.owl.nyx.personal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.IOException;

import house.owl.nyx.brain.CastWire;

/**
 * Sends what other apps play to a room, after you allowed it on Android's own question, and the screen to the room's TV if you chose that.
 * For the sound alone it never makes a virtual display: that is what lets it go on when the phone locks (cast-test, 2026-12-26). With the
 * screen Android ends it at the lock, so the phone is kept awake. Nothing is kept.
 */
public final class CastService extends Service {
    static final String RESULT = "result", DATA = "data";
    private static final String STOP = "stop", QUIETER = "quieter", LOUDER = "louder";
    private static final int RATE = 48000, CHUNK = RATE / 100 * 2;             // 10 ms, left and right
    private static final long PATIENCE_MS = 30_000;

    /** Picked on the Cast screen just before it starts this. */
    static Cast.Room next;
    static boolean nextPicture;

    private MediaProjection projection;
    private PowerManager.WakeLock awake, lit;
    private CastPicture picture;
    private WifiManager.WifiLock wifi;
    private volatile CastWire wire;
    private volatile boolean over;
    private boolean begun;
    private CastKeys keys;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tell = () -> getSystemService(NotificationManager.class).notify(3, note());
    private final Runnable heard = () -> {
        main.removeCallbacks(tell);
        main.postDelayed(tell, 300);                                             // Android drops what comes faster
    };

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && begun && !over && (QUIETER.equals(i.getAction()) || LOUDER.equals(i.getAction()))) {
            Cast.loud(this, Cast.level + (LOUDER.equals(i.getAction()) ? 10 : -10));
            return START_NOT_STICKY;
        }
        if (i == null || STOP.equals(i.getAction()) || next == null || begun) {
            if (!begun || i != null && STOP.equals(i.getAction())) stopSelf();
            return START_NOT_STICKY;
        }
        begun = true;
        Cast.picture = nextPicture && next.screen() > 0;
        Cast.room = next;
        Cast.ended = null;
        Cast.recall(this, next);
        next = null;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("cast", "Casting to a room", NotificationManager.IMPORTANCE_LOW));
        try {
            startForeground(3, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra(RESULT, 0), i.getParcelableExtra(DATA, Intent.class));
        } catch (RuntimeException e) {
            Journal.put(this, "cast failed", "error", e.getClass().getSimpleName());
        }
        if (projection == null) {
            end("Android didn't let me cast.");
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                if (!over) Journal.put(CastService.this, "cast stopped by android");
                stopSelf();
            }
        }, new Handler(Looper.getMainLooper()));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:cast");
        awake.acquire(12 * 3_600_000L);
        wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "nyx:cast");
        wifi.acquire();
        Cast.hush(this);
        keys = new CastKeys(this);
        Cast.heard.add(heard);
        Cast.changed();
        new Thread(this::send, "nyx-cast").start();
        if (Cast.picture) {
            //noinspection deprecation
            lit = getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "nyx:cast-screen");
            lit.acquire(12 * 3_600_000L);
            picture = new CastPicture(this, projection, Cast.room, this::end);
        }
        return START_NOT_STICKY;
    }

    private Notification note() {
        PendingIntent open = PendingIntent.getActivity(this, 6, new Intent(this, CastActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "cast").setSmallIcon(R.drawable.cast).setColor(0xFFF39AC7).setContentTitle("Casting to " + Cast.room.name())
                .setContentText((Cast.picture ? "Your screen and its sound" : "This phone's sound") + ", volume " + Cast.level + "%").setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
                .addAction(act("Quieter", QUIETER, 8)).addAction(act("Louder", LOUDER, 9)).addAction(act("Stop", STOP, 5)).build();
    }

    private Notification.Action act(String says, String what, int id) {
        return new Notification.Action.Builder(null, says, PendingIntent.getService(this, id, new Intent(this, CastService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build();
    }

    @SuppressWarnings("MissingPermission")
    private void send() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        Cast.Room to = Cast.room;
        byte[] key = Cast.key(this);
        short[] pcm = new short[CHUNK];
        AudioRecord rec = null;
        long lost = SystemClock.elapsedRealtime();
        int again = 0;
        String why = null;
        try {
            if (key == null) throw new IllegalStateException("no key");
            // half a second of its own: while the network stalls, sound older than that is dropped here
            rec = new AudioRecord.Builder().setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()).setBufferSizeInBytes(RATE * 2)
                    .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()).build();
            rec.startRecording();
            while (!over) {
                try (CastWire w = CastWire.open(to.host(), to.port(), key)) {
                    wire = w;
                    while (rec.read(pcm, 0, CHUNK, AudioRecord.READ_NON_BLOCKING) > 0) ;             // what was played before the line was open
                    if (!Cast.playing) Journal.put(this, "casting", "again", again);
                    Cast.playing = true;
                    Cast.changed();
                    while (!over) {
                        int n = rec.read(pcm, 0, CHUNK);
                        if (n < 0) throw new IllegalStateException("capture " + n);
                        w.play(pcm, n, Cast.gain);
                    }
                } catch (CastWire.Over e) {
                    why = e.why.equals("taken") ? "Another phone is casting to " + to.name() + " now." : to.name() + " didn't accept this phone's cast key.";
                    break;
                } catch (IOException e) {
                    if (over) break;
                    long now = SystemClock.elapsedRealtime();
                    if (Cast.playing) {
                        lost = now;
                        again++;
                    }
                    Cast.playing = false;
                    Cast.changed();
                    if (now - lost > PATIENCE_MS) {
                        why = "I lost " + to.name() + ".";
                        break;
                    }
                    SystemClock.sleep(500);
                }
            }
        } catch (RuntimeException e) {
            Journal.put(this, "cast failed", "error", String.valueOf(e.getMessage()));
            why = key == null ? "This phone has no cast key yet. It comes over the cable, from your home computer." : "The phone stopped giving me the sound.";
        } finally {
            if (rec != null) rec.release();
        }
        if (!over) end(why);
    }

    private synchronized void end(String why) {
        if (over) return;
        over = true;
        Cast.ended = why;
        stopSelf();
        if (why != null) new Handler(Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(getApplicationContext(), why, android.widget.Toast.LENGTH_LONG).show());
    }

    @Override
    public void onDestroy() {
        over = true;
        Cast.heard.remove(heard);
        main.removeCallbacks(tell);
        if (keys != null) keys.close();
        if (picture != null) picture.close();
        CastWire w = wire;
        if (w != null) new Thread(w::close).start();                             // closing a socket isn't for the main thread
        if (projection != null) projection.stop();
        if (awake != null && awake.isHeld()) awake.release();
        if (lit != null && lit.isHeld()) lit.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        if (Cast.room != null) Journal.put(this, "cast over");
        Cast.room = null;
        Cast.playing = Cast.picture = Cast.showing = false;
        Cast.unhush(this);
        Cast.changed();
        super.onDestroy();
    }
}
