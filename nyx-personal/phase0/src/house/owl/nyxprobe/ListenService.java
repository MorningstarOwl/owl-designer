package house.owl.nyxprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import house.owl.nyx.voice.ProbeWake;

import java.util.List;

/**
 * Questions 7 and 8: the house's "Hey Nyx" detector listening in software, with the battery read before, every
 * 15 minutes and after. Compare with Battery.baseline over the same hours. Audio is scored and dropped.
 */
public final class ListenService extends Service {
    static volatile boolean running;
    private volatile boolean stop;
    private PowerManager.WakeLock lock;

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (running) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("listen", "Hey Nyx battery test", NotificationManager.IMPORTANCE_LOW));
        try {
            startForeground(1, new Notification.Builder(this, "listen").setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("Listening for “Hey Nyx”").setContentText("Battery test. Stop it in Nyx Phase 0.")
                    .setOngoing(true).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (RuntimeException e) {
            Log0.put(this, 7, "couldn't listen", "error", e.getClass().getSimpleName());
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyxprobe:listen");
        lock.acquire();
        new Thread(this::listen, "listen").start();
        return START_NOT_STICKY;
    }

    @SuppressWarnings("MissingPermission")
    private void listen() {
        Battery start = Battery.now(this);
        Log0.put(this, 7, "listening on", "battery_pct", start.pct, "charge_uah", start.uah, "charging", start.charging);
        AudioRecord mic = null;
        AudioManager am = getSystemService(AudioManager.class);
        AudioManager.AudioRecordingCallback watch = new AudioManager.AudioRecordingCallback() {
            private Boolean was;

            @Override
            public void onRecordingConfigChanged(List<AudioRecordingConfiguration> all) {
                // a call or another app took the microphone: Android feeds this app silence
                boolean silenced = all.stream().anyMatch(AudioRecordingConfiguration::isClientSilenced);
                if (was != null && was == silenced) return;
                was = silenced;
                Log0.put(ListenService.this, 8, silenced ? "microphone taken away" : "microphone back");
            }
        };
        long wakes = 0;
        try (ProbeWake wake = new ProbeWake(this)) {
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, 16000);
            mic.registerAudioRecordingCallback(getMainExecutor(), watch);
            mic.startRecording();
            short[] f = new short[160];
            long next = SystemClock.elapsedRealtime() + 15 * 60_000;
            while (!stop) {
                int n = 0;
                while (n < 160) {
                    int r = mic.read(f, n, 160 - n);
                    if (r <= 0) throw new IllegalStateException("microphone " + r);
                    n += r;
                }
                if (wake.frame(f)) Log0.put(this, 7, "heard Hey Nyx", "count", ++wakes);
                if (SystemClock.elapsedRealtime() >= next) {
                    next += 15 * 60_000;
                    Battery b = Battery.now(this);
                    Log0.put(this, 7, "still listening", "battery_pct", b.pct, "charge_uah", b.uah, "charging", b.charging);
                }
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            Log0.put(this, 7, "listening failed", "error", String.valueOf(e));
        } finally {
            if (mic != null) {
                mic.unregisterAudioRecordingCallback(watch);
                mic.release();
            }
            start.report(this, "listening", Battery.now(this));
            running = false;
            if (lock.isHeld()) lock.release();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        stop = true;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    /** One battery reading. */
    static final class Battery {
        final long at = System.currentTimeMillis();
        int pct;
        long uah;
        boolean charging;

        static Battery now(Context c) {
            BatteryManager m = c.getSystemService(BatteryManager.class);
            Battery b = new Battery();
            b.pct = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            b.uah = m.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            b.charging = m.isCharging();
            return b;
        }

        void report(Context c, String what, Battery end) {
            report(c, what, at, uah, pct, charging, end);
        }

        static void report(Context c, String what, long at, long uah, int pct, boolean charging, Battery end) {
            double h = (end.at - at) / 3_600_000.0;
            // 3,900 mAh: the S25 Edge's battery
            double perHour = h > 0 ? (uah - end.uah) / 39_000.0 / h : 0;
            Log0.put(c, 7, what + " result", "hours", Math.round(h * 100) / 100.0, "pct_start", pct, "pct_end", end.pct,
                    "pct_per_hour", Math.round(perHour * 100) / 100.0, "charged_during", charging || end.charging);
        }
    }
}
