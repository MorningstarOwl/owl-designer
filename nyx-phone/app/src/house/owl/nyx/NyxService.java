package house.owl.nyx;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.util.Log;

/** Keeps Nyx's process alive (a foreground service), runs the LAN API (ApiServer) and starts her brain. */
public class NyxService extends Service {
    private static final String CHANNEL = "nyx";
    static final String ACTION_EARS = "house.owl.nyx.EARS";
    private Notification note;
    private ApiServer api;

    static void start(Context c) {
        start(c, null);
    }

    /**
     * Starts the service; with ACTION_EARS (from the visible home screen) it also takes the microphone type and
     * turns her ears on. Android only lets a microphone service start while the app is in front, never from boot,
     * so the home screen asks for it each time it shows.
     */
    static void start(Context c, String action) {
        if (!Site.here(c)) return;
        try {
            c.startForegroundService(new Intent(c, NyxService.class).setAction(action));
        } catch (RuntimeException e) {
            Log.e(Owner.TAG, "could not start the service", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Nyx", NotificationManager.IMPORTANCE_MIN));
        note = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("Nyx is awake")
                .setOngoing(true)
                .build();
        startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        if (!Site.here(this)) {                         // a phone someone carries: nothing of this runs there
            stopSelf();
            return;
        }
        serve();
        house.owl.nyx.voice.Brain.start(this);
        // Her voice starts with the service, not with the app being in front: an HA announcement must be spoken
        // after a reboot, and speaking needs audio out only (no mic type here, so no microphone foreground
        // type). Tts.load() is a no-op when it is already loading or ready; ACTION_EARS adds the ears and the
        // wake word later, when the home screen shows.
        house.owl.nyx.voice.Tts.get(this).load();
        // Her alarms too: after a crash Android restarts this service, sometimes long before the home screen (or
        // without it), and the conductor, which also re-arms them, only starts with the ears.
        house.owl.nyx.brain.Timers.get(this).rearm();
        new android.os.Handler(getMainLooper()).postDelayed(() -> showHome(this), HOME_AFTER_MS);
    }

    /** Whether the tools over Wi-Fi are on may have changed. */
    public static void tools(Context c) {
        start(c, ACTION_TOOLS);
    }

    private static final String ACTION_TOOLS = "house.owl.nyx.TOOLS";

    private void serve() {
        boolean on = Site.tools(this);
        if (on == (api != null)) return;
        if (on) {
            api = new ApiServer(this, 8370);
            api.start();
        } else {
            api.shutdown();
            api = null;
        }
    }

    private static final long HOME_AFTER_MS = 8000;

    /** The spare bell (another process) had to ring: bring her back. */
    public static void revive(Context c) {
        start(c);
    }

    /** The home screen, if it isn't up: after a crash the system doesn't always bring it back, and an alarm needs it. */
    public static void showHome(Context c) {
        if (HomeActivity.isShown() || !Site.here(c)) return;
        Log.i(Owner.TAG, "the home screen isn't up; opening it");
        try {
            c.startActivity(new Intent(c, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(Owner.TAG, "couldn't open the home screen", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Site.here(this)) return START_NOT_STICKY;
        if (intent != null && ACTION_TOOLS.equals(intent.getAction())) serve();
        if (intent != null && ACTION_EARS.equals(intent.getAction())) {
            try {
                startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                house.owl.nyx.voice.Ears.get(this).start();
                house.owl.nyx.voice.Stt.get(this).load();
                house.owl.nyx.voice.Conductor.start(this);
            } catch (RuntimeException e) {
                Log.e(Owner.TAG, "could not turn the ears on", e);
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (api != null) api.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
