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
    private ScrollView scroll;
    private String stamp;

    abstract String title();

    /** Fills the page; again each time you come back to it. */
    abstract void fill();

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        Comfort.dress(this, base);
    }

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        start();
        setTitle(title());
        stamp = Comfort.stamp(this);
        if (b != null) reader = b.getInt("reader", -1);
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
        ScrollView s = scroll = new ScrollView(this);
        s.setId(R.id.scroll);                        // so that it stays where it was when the page is made again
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
        if (stale()) recreate();
        else draw();
    }

    private boolean stale() {
        return !stamp.equals(Comfort.stamp(this)) || !k.equals(Skin.of(this));
    }

    /** Before anything is drawn. */
    void start() {
    }

    /** You changed something here: shows it, in the new colours or size if that is what it was. */
    final void changed() {
        if (stale()) recreate();
        else draw();
    }

    final void top() {
        scroll.smoothScrollTo(0, 0);
    }

    final void draw() {
        list.removeAllViews();
        fill();
        int at = reader;
        reader = -1;
        if (at >= 0) list.postDelayed(() -> {
            View v = list.getChildAt(at);
            if (v != null) v.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }, 200);
    }

    /** The row a screen reader was on when you changed it: it goes on from there, also when the page is made again. */
    private int reader = -1;

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("reader", reader);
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

    /** One of a few: the chosen one has a filled dot. */
    View choice(String title, String detail, boolean on, Runnable tap) {
        return option(title, detail, on, true, tap);
    }

    /** On or off. */
    View flip(String title, String detail, boolean on, Runnable tap) {
        return option(title, detail, on, false, tap);
    }

    private View option(String title, String detail, boolean on, boolean one, Runnable tap) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(dp(4), dp(10), dp(4), dp(10));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(0, 0, dp(12), 0);
        words.addView(k.text(this, title, 17, k.ink(), on && one));
        if (detail != null) words.addView(k.text(this, detail, 14, k.quiet(), false));
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.CompoundButton b = one ? new android.widget.RadioButton(this) : new android.widget.Switch(this);
        b.setChecked(on);
        android.content.res.ColorStateList dot = new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{k.accent(), k.quiet()});
        b.setButtonTintList(dot);
        if (b instanceof android.widget.Switch s) {
            s.setThumbTintList(dot);
            s.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{k.accent() & 0xFFFFFF | 0x66000000, k.quiet() & 0xFFFFFF | 0x66000000}));
        }
        b.setClickable(false);                              // the whole row is the button
        b.setFocusable(false);
        b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        r.addView(b);
        r.setBackground(k.touch(null, 12, this));
        r.setContentDescription(title + (detail == null ? "" : ". " + detail));
        r.setOnClickListener(v -> {
            if (v.isAccessibilityFocused()) reader = list.indexOfChild(v);
            tap.run();
        });
        r.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(host, i);
                i.setClassName(one ? "android.widget.RadioButton" : "android.widget.Switch");
                i.setCheckable(true);
                i.setChecked(on);
            }
        });
        list.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** A box to search with, as wide as the page. */
    android.widget.EditText search(String hint, java.util.function.Consumer<String> then) {
        android.widget.EditText box = new android.widget.EditText(this);
        box.setHint(hint);
        box.setSingleLine();
        box.setTextSize(17);
        box.setTextColor(k.ink());
        box.setHintTextColor(k.quiet());
        box.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        box.setMinHeight(dp(52));
        box.setBackground(Skin.box(this, k.card(), k.line(), 26));
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int c, int d) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                then.accept(s.toString().toLowerCase(java.util.Locale.US).strip());
            }
        });
        list.setFocusableInTouchMode(true);                 // or the keyboard covers the list
        return box;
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
