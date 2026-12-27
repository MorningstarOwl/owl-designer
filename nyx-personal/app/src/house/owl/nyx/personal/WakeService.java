package house.owl.nyx.personal;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.LinkedBlockingQueue;

import house.owl.nyx.voice.HeyNyx;

/**
 * Listens for "Hey Nyx" while the battery allows it, by the rule you picked. Every 10 ms of sound is scored on the phone and dropped; only
 * once she is called does the last second and what follows go to the phone's own recognizer, so you can say it all in one breath.
 * Android shows its green microphone dot, and a notification with Turn off, all the while.
 */
public final class WakeService extends Service {
    static final String OFF = "off", CHARGING = "charging", OUT = "out";
    private static final int FRAME = 160, BEFORE = 130, LOW = 20;               // 10 ms; 1.3 s of sound kept from before
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Object lock = new Object();
    private static final byte[] END = new byte[0];

    private static WakeService me;
    /** The panel is up: the microphone is hers in the ordinary way. */
    private static boolean held;
    private static volatile Call call;
    /** For the connected computer: a recording instead of the microphone, once. */
    private static File instead;

    private volatile boolean stop;

    /** What is said after her name, on its way to the recognizer. */
    private static final class Call {
        final long at;
        /** The last 0.6 s that went through, for a recognizer that has to begin again. */
        final java.util.ArrayDeque<byte[]> last = new java.util.ArrayDeque<>();

        Call(long at) {
            this.at = at;
        }

        synchronized void add(byte[] b) {
            if (over) return;
            sound.add(b);
            last.add(b);
            if (last.size() > 60) last.remove();
        }

        final LinkedBlockingQueue<byte[]> sound = new LinkedBlockingQueue<>();
        volatile boolean over;
        ParcelFileDescriptor read;

        void open() throws IOException {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            read = pipe[0];
            new Thread(() -> {
                try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    for (byte[] b; (b = sound.take()) != END; ) o.write(b);
                } catch (IOException | InterruptedException e) {
                    // the recognizer has gone
                }
            }, "nyx-wake-sound").start();
        }
    }

    // ------------------------------------------------------------------ the rule

    static String mode(Context c) {
        return c.getSharedPreferences("wake", 0).getString("mode", OFF);
    }

    static void set(Context c, String mode) {
        c.getSharedPreferences("wake", 0).edit().putString("mode", mode).apply();
        Journal.put(c, "hey nyx", "mode", mode);
        check(c);
    }

    static boolean plugged(Context c) {
        Intent b = c.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    /** null: she may listen now. Otherwise why not. */
    static String why(Context c) {
        String mode = mode(c);
        if (mode.equals(OFF)) return "it's off";
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "I may not use the microphone";
        if (!Assistant.here()) return "I'm not this phone's assistant";
        if (plugged(c)) return null;
        if (mode.equals(CHARGING)) return "the phone isn't charging";
        if (!connected(c)) return "the phone isn't charging, and no car or headset is connected";
        if (c.getSystemService(PowerManager.class).isPowerSaveMode()) return "power saving is on";
        if (c.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) <= LOW) return "the battery is at " + LOW + " percent or less";
        return null;
    }

    /** A car, or something on your ears. */
    static boolean connected(Context c) {
        if (Car.on()) return true;
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                     AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    /** Whenever something changes that the rule depends on. */
    static void check(Context c) {
        boolean want = why(c) == null;
        if (want == (me != null)) return;
        Context app = c.getApplicationContext();
        if (!want) {
            app.stopService(new Intent(app, WakeService.class));
            return;
        }
        try {
            app.startForegroundService(new Intent(app, WakeService.class));
        } catch (RuntimeException e) {                       // Android wouldn't have it from the background
            Journal.put(app, "hey nyx failed", "error", e.getClass().getSimpleName());
        }
    }

    static boolean listening() {
        return me != null;
    }

    // ------------------------------------------------------------------ with the panel

    static void hold() {
        synchronized (lock) {
            held = true;
        }
    }

    static void letGo() {
        synchronized (lock) {
            held = false;
            lock.notifyAll();
        }
        enough();
    }

    /** The sound of a call she was just woken with, once. */
    static ParcelFileDescriptor take() {
        Call k = call;
        if (k == null || k.over) return null;
        ParcelFileDescriptor p = k.read;
        k.read = null;
        return p;
    }

    /** In the car: what is said from now on, for the answer to something she asked. The microphone is open anyway. */
    static ParcelFileDescriptor open() {
        if (me == null) return null;
        enough();
        Call k = new Call(SystemClock.elapsedRealtime());
        try {
            k.open();
        } catch (IOException e) {
            return null;
        }
        call = k;
        return take();
    }

    /** The recognizer stopped too soon: the same sound for a new one, from just before now on. */
    static ParcelFileDescriptor again() {
        Call old = call;
        if (old == null || old.over) return null;
        Call k = new Call(old.at);
        synchronized (old) {
            for (byte[] b : old.last) k.add(b);
            old.over = true;
            old.sound.add(END);
        }
        try {
            k.open();
        } catch (IOException e) {
            call = null;
            return null;
        }
        call = k;
        return take();
    }

    /** She has heard enough: the recognizer gets the end of the sound and says what it was. */
    static void enough() {
        Call k = call;
        if (k == null || k.over) return;
        k.over = true;
        k.sound.add(END);
        call = null;
        if (k.read != null) close(k.read);
    }

    private static void close(ParcelFileDescriptor p) {
        try {
            p.close();
        } catch (IOException e) {
            // it was over anyway
        }
    }

    static void pretend(File f) {
        instead = f;
    }

    // ------------------------------------------------------------------ the listening

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && OFF.equals(i.getAction())) {
            set(this, OFF);
            if (me == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (me != null) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("wake", "Listening for “Hey Nyx”", NotificationManager.IMPORTANCE_LOW));
        PendingIntent off = PendingIntent.getService(this, 3, new Intent(this, WakeService.class).setAction(OFF), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 4, OptionsActivity.page(this, OptionsActivity.WAKE).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE);
        try {
            startForeground(2, new Notification.Builder(this, "wake").setSmallIcon(R.drawable.note).setColor(0xFFF39AC7).setContentTitle("Listening for “Hey Nyx”")
                    .setContentText(mode(this).equals(CHARGING) ? "Until you unplug the phone." : "While charging, or with a car or headset.").setOngoing(true).setContentIntent(open)
                    .addAction(new Notification.Action.Builder(null, "Turn off", off).build()).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (RuntimeException e) {
            Journal.put(this, "hey nyx failed", "error", e.getClass().getSimpleName());
            stopSelf();
            return START_NOT_STICKY;
        }
        me = this;
        Drain.changed(this);
        Journal.put(this, "hey nyx on", "charging", plugged(this));
        new Thread(this::listen, "nyx-wake").start();
        return START_NOT_STICKY;
    }

    private void listen() {
        PowerManager.WakeLock awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:wake");
        awake.setReferenceCounted(false);
        int failed = 0;
        while (!stop && failed < 5) {
            synchronized (lock) {
                while (held && !stop) {
                    try {
                        lock.wait(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
            if (stop) break;
            awake.acquire();
            try {
                turn();
                failed = 0;
            } catch (Exception | UnsatisfiedLinkError e) {
                failed++;
                Journal.put(this, "hey nyx failed", "error", String.valueOf(e));
                enough();
                SystemClock.sleep(2000);
            } finally {
                awake.release();
            }
        }
        if (failed >= 5) main.post(this::stopSelf);
    }

    /** With the microphone open, until the panel wants it. */
    @SuppressWarnings("MissingPermission")
    private void turn() throws Exception {
        AudioRecord mic = null;
        File f = instead;
        instead = null;
        try (HeyNyx her = new HeyNyx(this); InputStream file = f == null ? null : new FileInputStream(f)) {
            if (file == null) {
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 16000);
                mic.startRecording();
            }
            short[] frame = new short[FRAME];
            byte[][] ring = new byte[BEFORE][];
            for (long k = 0; !stop && instead == null; k++) {
                Call now = call;
                synchronized (lock) {
                    if (held && now == null) return;
                }
                if (file == null) read(mic, frame);
                else if (!read(file, frame)) java.util.Arrays.fill(frame, (short) 0);          // quiet after the recording
                byte[] b = new byte[2 * FRAME];
                for (int i = 0; i < FRAME; i++) {
                    b[2 * i] = (byte) frame[i];
                    b[2 * i + 1] = (byte) (frame[i] >> 8);
                }
                if (now != null) {
                    now.add(b);
                    // nobody came for it, or nobody said when to stop
                    long old = SystemClock.elapsedRealtime() - now.at;
                    if (old > 25_000 || old > 4_000 && now.read != null) enough();
                    continue;
                }
                ring[(int) (k % BEFORE)] = b;
                if (!her.frame(frame)) continue;
                if (getSystemService(AudioManager.class).getMode() != AudioManager.MODE_NORMAL) {
                    Journal.put(this, "hey nyx ignored", "why", "in a call");
                    continue;
                }
                called(ring, k);
            }
        } finally {
            if (mic != null) mic.release();
        }
    }

    private static void read(AudioRecord mic, short[] frame) {
        for (int n = 0; n < FRAME; ) {
            int r = mic.read(frame, n, FRAME - n);
            if (r <= 0) throw new IllegalStateException("microphone " + r);
            n += r;
        }
    }

    private static boolean read(InputStream file, short[] frame) throws IOException, InterruptedException {
        byte[] b = file.readNBytes(2 * FRAME);
        Thread.sleep(10);
        if (b.length < 2 * FRAME) return false;
        for (int i = 0; i < FRAME; i++) frame[i] = (short) (b[2 * i] & 0xff | b[2 * i + 1] << 8);
        return true;
    }

    private void called(byte[][] ring, long k) throws IOException {
        Call n = new Call(SystemClock.elapsedRealtime());
        for (long j = Math.max(0, k - BEFORE + 1); j <= k; j++) n.add(ring[(int) (j % BEFORE)]);
        n.open();
        call = n;
        Journal.put(this, "called", "charging", plugged(this));
        main.post(() -> {
            if (!Assistant.called()) enough();
        });
    }

    @Override
    public void onDestroy() {
        stop = true;
        if (me == this) {
            me = null;
            Journal.put(this, "hey nyx off", "why", why(this));
            Drain.changed(this);
        }
        synchronized (lock) {
            lock.notifyAll();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
