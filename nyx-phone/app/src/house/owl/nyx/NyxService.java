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
    private ApiServer api;

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, NyxService.class));
        } catch (RuntimeException e) {
            Log.e(Owner.TAG, "could not start the service", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Nyx", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("Nyx is awake")
                .setOngoing(true)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        api = new ApiServer(this, 8370);
        api.start();
        house.owl.nyx.voice.Brain.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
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
