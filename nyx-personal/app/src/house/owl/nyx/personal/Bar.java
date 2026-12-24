package house.owl.nyx.personal;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Map;

/**
 * Nyx's own search bar, for where Google's was: tap it to type, or use its microphone, map pin (find a place) and sun
 * (your rundown). It shows nothing of yours. Samsung keeps the spot above the dock for Google, so this is a widget.
 */
public final class Bar extends AppWidgetProvider {
    static final String TYPE = "type", FIND = "find";

    @Override
    public void onUpdate(Context c, AppWidgetManager w, int[] ids) {
        // made narrow, it keeps the microphone and drops the shortcuts; a row with room for it gets a larger bar
        w.updateAppWidget(ids, new RemoteViews(Map.of(new SizeF(100, 40), views(c, false, false), new SizeF(270, 40), views(c, true, false),
                new SizeF(100, 74), views(c, false, true), new SizeF(270, 74), views(c, true, true))));
    }

    private static RemoteViews views(Context c, boolean wide, boolean high) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.bar);
        v.setImageViewResource(R.id.nyx, Face.look(c).equals(Face.GOTH) ? R.drawable.bar_goth : R.drawable.bar_nyx);
        v.setViewVisibility(R.id.find, wide ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.rundown, wide ? View.VISIBLE : View.GONE);
        if (high) {
            int dp = TypedValue.COMPLEX_UNIT_DIP;
            v.setViewLayoutHeight(R.id.bar, 56, dp);
            v.setViewLayoutMargin(R.id.bar, RemoteViews.MARGIN_TOP, 16, dp);
            v.setViewLayoutWidth(R.id.nyx, 72, dp);
            v.setViewLayoutHeight(R.id.nyx, 72, dp);
            v.setViewLayoutMargin(R.id.nyx, RemoteViews.MARGIN_START, 20, dp);
            float d = c.getResources().getDisplayMetrics().density;
            v.setViewPadding(R.id.bar, Math.round(92 * d), 0, Math.round(8 * d), 0);
        }
        v.setOnClickPendingIntent(R.id.bar, tap(c, 10, "how", TYPE));
        v.setOnClickPendingIntent(R.id.find, tap(c, 11, "how", FIND));
        v.setOnClickPendingIntent(R.id.rundown, tap(c, 12, "words", "give me my rundown"));
        v.setOnClickPendingIntent(R.id.mic, tap(c, 13, null, null));
        return v;
    }

    private static PendingIntent tap(Context c, int id, String key, String value) {
        Intent i = new Intent(c, TalkActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (key != null) i.putExtra(key, value);
        return PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Her look changed. */
    static void draw(Context c) {
        AppWidgetManager w = c.getSystemService(AppWidgetManager.class);
        int[] ids = w.getAppWidgetIds(new ComponentName(c, Bar.class));
        if (ids.length > 0) new Bar().onUpdate(c, w, ids);
    }

    /** The launcher's own "add to home screen" question; false when it has none. */
    static boolean pin(Context c) {
        AppWidgetManager w = c.getSystemService(AppWidgetManager.class);
        return w.isRequestPinAppWidgetSupported() && w.requestPinAppWidget(new ComponentName(c, Bar.class), null, null);
    }
}
