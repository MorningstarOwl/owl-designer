package house.owl.nyx.personal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** A text you didn't clearly say yes to in the car: a quiet notification that opens it in your messages app, where sending is up to you. */
final class Unsent {
    private Unsent() {
    }

    static void keep(Context c, String name, String number, String words) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("unsent", "Texts you didn't send", NotificationManager.IMPORTANCE_LOW));
        int id = 1000 + Math.floorMod(number.hashCode(), 1000);
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", words).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        nm.notify(id, new Notification.Builder(c, "unsent").setSmallIcon(R.drawable.note).setColor(0xFFF39AC7).setContentTitle("Not sent to " + name).setContentText(words)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        Journal.put(c, "text kept");
    }
}
