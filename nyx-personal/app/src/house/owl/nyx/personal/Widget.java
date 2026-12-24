package house.owl.nyx.personal;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Nyx on the home screen, two by two: a tap and she listens. It shows nothing of yours. */
public final class Widget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context c, AppWidgetManager w, int[] ids) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(c, 0,
                new Intent(c, TalkActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK), PendingIntent.FLAG_IMMUTABLE));
        v.setImageViewResource(R.id.nyx, Face.look(c).equals(Face.GOTH) ? R.drawable.widget_goth : R.drawable.widget_nyx);
        w.updateAppWidget(ids, v);
    }

    /** Her look changed. */
    static void draw(Context c) {
        AppWidgetManager w = c.getSystemService(AppWidgetManager.class);
        int[] ids = w.getAppWidgetIds(new ComponentName(c, Widget.class));
        if (ids.length > 0) new Widget().onUpdate(c, w, ids);
    }

    /** The launcher's own "add to home screen" question; false when it has none. */
    static boolean pin(Context c) {
        AppWidgetManager w = c.getSystemService(AppWidgetManager.class);
        return w.isRequestPinAppWidgetSupported() && w.requestPinAppWidget(new ComponentName(c, Widget.class), null, null);
    }
}
