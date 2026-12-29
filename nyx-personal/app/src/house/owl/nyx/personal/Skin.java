package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.WindowInsetsController;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

/** The colours of her own screens: they go with the look you picked, and with light or dark (Comfort). */
record Skin(int top, int bottom, int ink, int quiet, int card, int line, int accent, int on, boolean dark) {
    /** The small panel over other apps, dark: a little of the app behind it shines through. */
    static final Skin PANEL = new Skin(0xFA35284F, 0xFA1F1830, 0xFFFFFFFF, 0xB3FFFFFF, 0x33FFFFFF, 0x66F39AC7, 0xFFF7A9CF, 0xFF2B1B33, true);

    static Skin of(Context c) {
        Skin k = plain(c);
        if (!Comfort.contrast(c)) return k;
        // words as clear as they get, edges you can see, and nothing behind them but one colour
        return k.dark ? new Skin(0xFF000000, 0xFF000000, 0xFFFFFFFF, 0xFFF0EAF5, 0xFF17111F, 0xFFB9A9CC, k.accent, k.on, true)
                : new Skin(0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000, 0xFF2E2536, 0xFFFFFFFF, 0xFF6A5878, k.accent == 0xFFB52E74 ? 0xFF8E1455 : 0xFF5D1A85, k.on, false);
    }

    /** For the panel over another app. */
    static Skin panel(Context c) {
        Skin k = of(c);
        return k.dark && !Comfort.contrast(c) && !Face.look(c).equals(Face.GOTH) ? PANEL : k;
    }

    private static Skin plain(Context c) {
        boolean dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (Face.look(c).equals(Face.GOTH)) return dark ? new Skin(0xFF251A2B, 0xFF0F0A13, 0xFFF6EEF8, 0xFFBFAFC6, 0xFF2A1D31, 0xFF4A3358, 0xFFD98BFF, 0xFF22102B, true)
                : new Skin(0xFFF6F0F8, 0xFFE9DFF0, 0xFF251A2B, 0xFF625069, 0xFFFFFFFF, 0xFFDCCDE4, 0xFF7A2FA6, 0xFFFFFFFF, false);
        return dark ? new Skin(0xFF35284F, 0xFF1F1830, 0xFFFFFFFF, 0xFFCFC4E0, 0xFF40335A, 0xFF57496F, 0xFFF7A9CF, 0xFF2B1B33, true)
                : new Skin(0xFFFFF3FA, 0xFFEFE8FF, 0xFF2B1B33, 0xFF6A5878, 0xFFFFFFFF, 0xFFE6DAF0, 0xFFB52E74, 0xFFFFFFFF, false);
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** From edge to edge, with the phone's own clock and battery readable on it. */
    void window(Activity a) {
        a.getWindow().setBackgroundDrawable(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom}));
        a.getWindow().setDecorFitsSystemWindows(false);
        a.getWindow().setStatusBarColor(Color.TRANSPARENT);
        a.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        a.getWindow().setNavigationBarContrastEnforced(false);
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController w = a.getWindow().getDecorView().getWindowInsetsController();
        if (w != null) w.setSystemBarsAppearance(dark ? 0 : bars, bars);
    }

    TextView text(Context c, String s, int sp, int colour, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(colour);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    ImageView icon(Context c, int res, int colour) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setColorFilter(colour);
        return i;
    }

    /** A round button with one icon; `says` is for those who hear the screen. */
    ImageButton round(Context c, int res, String says, Runnable r) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(res);
        b.setColorFilter(ink);
        b.setBackground(touch(box(c, card, line, 24), 24, c));
        b.setContentDescription(says);
        b.setTooltipText(says);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    static GradientDrawable box(Context c, int fill, int edge, float corner) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, corner));
        g.setColor(fill);
        if (edge != 0) g.setStroke(dp(c, 1), edge);
        return g;
    }

    /** With a ripple where you tap it. */
    Drawable touch(Drawable d, float corner, Context c) {
        return new RippleDrawable(ColorStateList.valueOf(accent & 0xFFFFFF | 0x33000000), d, box(c, 0xFFFFFFFF, 0, corner));
    }

    /** Read out as one thing, and as a button. */
    static void button(View v, String says, Runnable r) {
        v.setContentDescription(says);
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(x -> r.run());
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(host, i);
                i.setClassName("android.widget.Button");
            }
        });
    }
}
