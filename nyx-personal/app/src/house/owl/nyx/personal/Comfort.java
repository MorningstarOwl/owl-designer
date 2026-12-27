package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** How her screens look and feel to you: light or dark, how large, how clear, how much moves. It goes for her own screens only, not for the phone. */
final class Comfort {
    static final String AUTO = "auto", LIGHT = "light", DARK = "dark";
    /** Text sizes, times the phone's own. */
    static final float[] SIZES = {1, 1.15f, 1.3f};
    /** Her answers, in sp, before the text size. */
    static final int[] ANSWERS = {19, 24, 30};
    /** Beyond this, words no longer fit beside their buttons. */
    private static final float MOST = 2;

    private Comfort() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("comfort", 0);
    }

    static String light(Context c) {
        return prefs(c).getString("light", AUTO);
    }

    static int size(Context c) {
        return Math.max(0, Math.min(SIZES.length - 1, prefs(c).getInt("size", 0)));
    }

    static int answers(Context c) {
        return Math.max(0, Math.min(ANSWERS.length - 1, prefs(c).getInt("answers", 0)));
    }

    /** How large she is, times the usual; 0 for not there at all. */
    static final float[] HER = {1, .75f, .5f, 0};

    static int her(Context c) {
        return Math.max(0, Math.min(HER.length - 1, prefs(c).getInt("her", 0)));
    }

    static boolean contrast(Context c) {
        return prefs(c).getBoolean("contrast", false);
    }

    /** Less movement: she keeps still, whatever the phone's own setting says. */
    static boolean still(Context c) {
        return prefs(c).getBoolean("still", false);
    }

    static boolean buzzes(Context c) {
        return prefs(c).getBoolean("buzz", true);
    }

    /** She begins to listen, or stops. */
    static void buzz(View v, boolean begins) {
        if (buzzes(v.getContext())) v.performHapticFeedback(begins ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.GESTURE_END);
    }

    /** What a screen was made with; when this has changed, it has to be made again. */
    static String stamp(Context c) {
        return light(c) + size(c) + answers(c) + contrast(c) + still(c) + her(c) + Face.look(c);
    }

    /** Only what differs from the phone; null when nothing does. */
    private static Configuration over(Context base) {
        Configuration is = base.getResources().getConfiguration(), o = new Configuration();
        String light = light(base);
        float size = SIZES[size(base)];
        if (light.equals(AUTO) && size == 1) return null;
        if (!light.equals(AUTO)) o.uiMode = is.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | (light.equals(DARK) ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        if (size > 1) o.fontScale = Math.max(is.fontScale, Math.min(MOST, is.fontScale * size));
        return o;
    }

    /** From attachBaseContext, right after super. */
    static void dress(Activity a, Context base) {
        Configuration o = over(base);
        if (o != null) a.applyOverrideConfiguration(o);
    }

    /** The same for a window that is no activity. */
    static Context dress(Context c) {
        Configuration o = over(c);
        if (o == null) return c;
        ContextThemeWrapper w = new ContextThemeWrapper(c, android.R.style.Theme_DeviceDefault_DayNight);
        w.applyOverrideConfiguration(o);
        return w;
    }
}
