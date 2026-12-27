package house.owl.nyx.personal;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** One of her settings pages: a title with a way back, then headings and rows. A row says how it stands, and a tap changes it. */
abstract class Page extends Activity {
    /** How something stands, in words. */
    static final String WORKING = "Working", NOT_YET = "Not set up", ATTENTION = "Needs attention";

    Skin k;
    LinearLayout list;

    abstract String title();

    /** Fills the page; again each time you come back to it. */
    abstract void fill();

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        setTitle(title());
        k = Skin.of(this);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(p, dp(8), p, dp(8));
        head.addView(k.round(this, R.drawable.ui_back, "Back", this::finish), new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = k.text(this, title(), 22, k.ink(), true);
        t.setAccessibilityHeading(true);
        t.setPadding(dp(14), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        all.addView(head);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(p, 0, p, p);
        ScrollView s = new ScrollView(this);
        s.setClipToPadding(false);
        s.addView(list);
        all.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        all.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, 0);
            s.setPadding(0, 0, 0, i.bottom);
            return in;
        });
        setContentView(all);
        k.window(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!k.equals(Skin.of(this))) recreate();
        else draw();
    }

    final void draw() {
        list.removeAllViews();
        fill();
    }

    int dp(float v) {
        return Skin.dp(this, v);
    }

    void head(String s) {
        TextView t = k.text(this, s, 14, k.accent(), true);
        t.setAccessibilityHeading(true);
        t.setPadding(dp(4), dp(22), 0, dp(6));
        list.addView(t);
    }

    void say(String s) {
        TextView t = k.text(this, s, 15, k.quiet(), false);
        t.setPadding(dp(4), dp(4), dp(4), dp(8));
        list.addView(t);
    }

    /** `detail` under the title and `state` at the end may be null; `hot`: it needs you. */
    View row(int icon, String title, String detail, String state, boolean hot, Runnable tap) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(60));
        r.setPadding(dp(4), dp(10), dp(4), dp(10));
        r.addView(k.icon(this, icon, k.accent()), new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(16), 0, dp(8), 0);
        words.addView(k.text(this, title, 17, k.ink(), true));
        if (detail != null) {
            TextView d = k.text(this, detail, 14, k.quiet(), false);
            d.setMaxLines(6);
            d.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(d);
        }
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        if (state != null) {
            TextView s = k.text(this, state, 14, hot ? k.accent() : k.quiet(), hot);
            s.setGravity(Gravity.END);
            s.setMaxWidth(dp(130));
            r.addView(s);
        } else r.addView(k.icon(this, R.drawable.ui_next, k.quiet()), new LinearLayout.LayoutParams(dp(20), dp(20)));
        r.setBackground(k.touch(null, 12, this));
        Skin.button(r, title + (state == null ? "" : ", " + state) + (detail == null ? "" : ". " + detail), tap);
        list.addView(r, new LinearLayout.LayoutParams(-1, -2));
        View line = new View(this);
        line.setBackgroundColor(k.line());
        list.addView(line, new ViewGroup.LayoutParams(-1, Math.max(1, dp(1) / 2)));
        return r;
    }
}
