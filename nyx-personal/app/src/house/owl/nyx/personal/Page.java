package house.owl.nyx.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import house.owl.nyx.brain.Style;

/** One of her settings pages: a title with a way back, then headings and rows. A row says how it stands, and a tap changes it. */
abstract class Page extends Activity {
    /** How something stands, in words. */
    static final String WORKING = "Working", NOT_YET = "Not set up", ATTENTION = "Needs attention";

    Skin k;
    LinearLayout list;
    /** Stays at the bottom, under what scrolls; empty on most pages. */
    LinearLayout foot;
    private TextView name;
    private ScrollView scroll;
    private int below;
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
        head.addView(k.round(this, R.drawable.ui_back, "Back", this::back), new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = name = k.text(this, title(), 22, k.ink(), true);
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
        foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        all.addView(foot);
        all.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, 0);
            below = i.bottom;
            fit();
            return in;
        });
        setContentView(all);
        k.window(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        onUserInteraction();
        if (stale()) recreate();
        else draw();
    }

    /** A page left open at the bedside would shine all night. */
    private static final long IDLE_MS = 180_000;
    private final Runnable leave = this::finish;

    @Override
    public void onUserInteraction() {
        View v = getWindow().getDecorView();
        v.removeCallbacks(leave);
        if (Stay.on(this)) v.postDelayed(leave, IDLE_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        getWindow().getDecorView().removeCallbacks(leave);
    }

    private boolean stale() {
        return !stamp.equals(Comfort.stamp(this)) || !k.equals(Skin.of(this));
    }

    private void fit() {
        boolean footed = foot.getChildCount() > 0;
        scroll.setPadding(0, 0, 0, footed ? 0 : below);
        foot.setPadding(dp(16), footed ? dp(8) : 0, dp(16), footed ? below + dp(8) : 0);
    }

    void back() {
        finish();
    }

    /** For those who hear the screen: another page has come, though the window stayed. */
    final void speakTitle() {
        name.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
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
        name.setText(title());
        fill();
        fit();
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
        return option(title, detail, on, true, tap, null);
    }

    /** One of a few that you can hear first, with a button of its own; `hear` may be null. */
    View choice(String title, String detail, boolean on, Runnable tap, Runnable hear) {
        return option(title, detail, on, true, tap, hear);
    }

    /** On or off. */
    View flip(String title, String detail, boolean on, Runnable tap) {
        return option(title, detail, on, false, tap, null);
    }

    private View option(String title, String detail, boolean on, boolean one, Runnable tap, Runnable hear) {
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
        if (hear != null) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48));
            p.rightMargin = dp(8);
            r.addView(k.round(this, R.drawable.ui_wave, "Hear " + title, hear), p);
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

    // ------------------------------------------------------------------ what both her settings and her first setup ask

    /** Her two looks, as pictures. */
    void looks() {
        LinearLayout two = new LinearLayout(this);
        String now = Face.look(this);
        for (String set : new String[]{Face.NYX, Face.GOTH}) {
            boolean on = set.equals(now);
            String name = set.equals(Face.NYX) ? "Colorful" : "Gothic";
            LinearLayout one = new LinearLayout(this);
            one.setOrientation(LinearLayout.VERTICAL);
            one.setGravity(Gravity.CENTER_HORIZONTAL);
            one.setPadding(dp(8), dp(8), dp(8), dp(12));
            android.graphics.drawable.GradientDrawable box = Skin.box(this, k.card(), k.line(), 20);
            if (on) box.setStroke(dp(3), k.accent());
            one.setBackground(k.touch(box, 20, this));
            ImageView pic = new ImageView(this);
            pic.setImageBitmap(Face.portrait(this, set));
            pic.setAdjustViewBounds(true);
            one.addView(pic, new LinearLayout.LayoutParams(-1, dp(140)));
            TextView t = k.text(this, (on ? "✓ " : "") + name, 16, on ? k.accent() : k.ink(), true);
            t.setGravity(Gravity.CENTER);
            one.addView(t);
            Skin.button(one, name + (on ? ", in use" : ""), () -> {
                Face.look(this, set);
                changed();
            });
            one.setSelected(on);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (two.getChildCount() > 0) p.leftMargin = dp(12);
            two.addView(one, p);
        }
        list.addView(two, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * She says `line` in a voice you haven't chosen (yet), or null: the one she has. The kiosk's voice is hers all the time: Voice would put
     * it to sleep.
     */
    void aloud(String line, Voices.One in) {
        Voices.One from = in == null ? Voices.now(this) : in == Voices.OWN ? null : in;
        if (in != null && from != null && !Voices.reach(this)) {
            note("That voice needs your Wi-Fi at home.");
            return;
        }
        long since = android.os.SystemClock.elapsedRealtime();
        Runnable after = () -> runOnUiThread(() -> {
            if (from != null && Voices.failedSince(since) && !isDestroyed()) note("The computer at home didn't answer, so that was the phone's own voice.");
        });
        house.owl.nyx.voice.Conductor room = Stay.on(this) ? house.owl.nyx.voice.Conductor.get() : null;
        if (room == null) Voice.rehearse(this, line, in, after);
        else {
            Voices.trial(in);
            room.announceThen(line, () -> {
                Voices.trial(null);
                after.run();
            });
        }
    }

    private void note(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show();
    }

    /** What the settings page and the kiosk's own say of her voice. */
    static String voice(android.content.Context c) {
        Voices.One v = Voices.now(c);
        return v == null ? "The phone's own" : v.title();
    }

    /** Her styles, each with an example to read and to hear. */
    void styles() {
        Style.Choice is = Manner.now(this);
        String today = Manner.today(this), always = Manner.always(this);
        if (today != null) row(R.drawable.ui_face, Style.title(today) + ", just for today", "You asked for that. It ends at midnight.", "End now", true, () -> manner(() -> Manner.today(this, null)));
        boolean voice = Health.voice(this) || Voices.now(this) != null;
        for (String set : Manner.styles(this)) {
            String line = Style.sample(Manner.as(this, set));
            choice(Style.title(set), switch (set) {
                case Style.MINE -> "Openly flirty and devoted, or whatever you write";
                case Style.SWEET -> "Sunny and gentle, like a kind friend";
                case Style.WITTY -> "Dry, quick and quietly amused";
                case Style.COZY -> "Warm and unhurried, by the fire";
                case Style.EXECUTIVE -> Stay.on(this) ? "Precise and careful. She asks before anything big" : "Precise, composed and brief";
                case Style.MYSTERIOUS -> "Quiet and poised, like an old story";
                default -> "Warm and playful, with a little teasing";
            } + (line == null ? "" : "\n“" + line + "”"), always.equals(set), () -> manner(() -> Manner.always(this, set)), line == null || !voice ? null : () -> aloud(line, null));
        }
        if (is.mine()) row(R.drawable.ui_text, "Write her personality yourself", is.prompt() == null ? "Now: the one she comes with. Tap to read or change it" : "Now: your own words", null, false, this::prompt);
    }

    /** Her whole personality, in your words. */
    private void prompt() {
        android.widget.EditText e = new android.widget.EditText(this);
        String is = Manner.now(this).prompt();
        e.setText(is == null ? Style.MINE_FIRST : is);
        e.setHint("Who she is to you and how she talks");
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Style.PROMPT)});
        e.setMinLines(8);
        e.setMaxLines(14);
        e.setGravity(Gravity.TOP);
        android.widget.FrameLayout in = new android.widget.FrameLayout(this);
        in.setPadding(dp(20), dp(8), dp(20), 0);
        in.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Her personality").setView(in)
                .setPositiveButton("Save", (x, w) -> manner(() -> Manner.prompt(this, e.getText().toString()))).setNegativeButton("Cancel", null)
                .setNeutralButton("Start again", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> e.setText(Style.MINE_FIRST));       // only saved with Save
    }

    void yours() {
        Style.Choice is = Manner.now(this);
        row(R.drawable.ui_text, "Your name", "What you'd like to be called", is.name() == null ? "Not set" : is.name(), false, () -> write("What should she call you?", "name", "Your name or a nickname", Style.NAME, false));
    }

    /** What she said before would pull her back into the old tone. */
    void manner(Runnable r) {
        r.run();
        Manner.forget(this);
        draw();
    }

    void write(String title, String key, String hint, int most, boolean many) {
        android.widget.EditText e = new android.widget.EditText(this);
        String was = Manner.prefs(this).getString(key, "");
        e.setText(was);
        e.setSelection(was.length());
        e.setHint(hint);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | (key.equals("name") ? android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS : many ? android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(most)});
        if (many) e.setMinLines(3);
        android.widget.FrameLayout in = new android.widget.FrameLayout(this);
        in.setPadding(dp(20), dp(8), dp(20), 0);
        in.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(in).setPositiveButton("Save", (x, w) -> manner(() -> Manner.write(this, key, e.getText().toString(), most))).setNegativeButton("Cancel", null).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
    }
}
