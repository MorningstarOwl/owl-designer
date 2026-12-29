package house.owl.nyx.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import house.owl.nyx.brain.Move;

/** The app itself. It opens on Today: Nyx, the few things that matter now, and one place to talk or type. Everything that is set once is in Settings. */
public final class HomeActivity extends Activity implements Panel.Host {
    /** For the talk page's examples: words to put in the box when she is next in front. In memory only. */
    static String put;

    private static final long LEFT_MS = 1000, FRESH_MS = 5 * 60_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Skin k;
    private String stamp;
    private Panel panel;
    private Face small;
    private LinearLayout bar;
    /** A conversation from the history, on its way here. */
    static List<History.Entry> onward;
    private TextView hello, under;
    private LinearLayout cards;
    private Today now = new Today();
    private long loadedAt, leftAt;
    private boolean here, loading;
    private String drawn = "";
    private String asking;
    private final Runnable gone = () -> panel.stop();

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Comfort.dress(this, base);
    }

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        k = Skin.of(this);
        stamp = Comfort.stamp(this);
        panel = new Panel(this, this, k, today());
        setContentView(panel);
        k.window(this);
        History.start(this);
        History.changed = () -> {
            panel.wipe();
            bar();
        };
        if (b == null) came(getIntent());
        if (b == null && !Today.locked(this) && StartActivity.now(this)) startActivity(new Intent(this, StartActivity.class));
    }

    /** Her look, or how you want her screens, changed since this one was made. */
    private boolean stale() {
        return !stamp.equals(Comfort.stamp(this)) || !k.equals(Skin.of(this));
    }

    private void came(Intent i) {
        if (i.getBooleanExtra("carry", false)) panel.carried();
        List<History.Entry> old = onward;
        onward = null;
        if (i.getBooleanExtra("onward", false) && old != null) {
            History.hide(this, false);
            panel.onward(old);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        came(i);
    }

    // ------------------------------------------------------------------ the screen

    private int dp(float v) {
        return Skin.dp(this, v);
    }

    private View today() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(12), dp(16), dp(12));
        FrameLayout ring = new FrameLayout(this);
        ring.setBackground(Skin.box(this, k.card(), k.line(), 40));
        ring.setClipToOutline(true);
        small = new Face(this);
        if (Comfort.her(this) < 3) ring.addView(small, new FrameLayout.LayoutParams(-1, -1));
        else {
            android.widget.ImageView mic = new android.widget.ImageView(this);
            mic.setImageResource(R.drawable.ui_mic);
            mic.setImageTintList(android.content.res.ColorStateList.valueOf(k.accent()));
            ring.addView(mic, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        }
        Skin.button(ring, "Talk to Nyx", () -> panel.start(android.os.SystemClock.elapsedRealtime()));
        small.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(ring, new LinearLayout.LayoutParams(dp(72), dp(72)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(14), 0, dp(8), 0);
        hello = k.text(this, "", 22, k.ink(), true);
        hello.setAccessibilityHeading(true);
        under = k.text(this, "", 15, k.quiet(), false);
        words.addView(hello);
        words.addView(under);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(k.round(this, R.drawable.ui_settings, "Settings", () -> startActivity(new Intent(this, SettingsActivity.class))), new LinearLayout.LayoutParams(dp(48), dp(48)));
        l.addView(head);
        bar = new LinearLayout(this);
        bar.setPadding(dp(16), 0, dp(16), dp(8));
        l.addView(bar);
        bar();
        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        cards.setPadding(dp(16), dp(4), dp(16), dp(8));
        ScrollView s = new ScrollView(this);
        s.addView(cards);
        l.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        return l;
    }

    /** Your history, and whether this one goes into it. */
    private void bar() {
        bar.removeAllViews();
        boolean hidden = History.hidden();
        chip(R.drawable.ui_history, "History", false, () -> startActivity(new Intent(this, HistoryActivity.class)));
        chip(R.drawable.ui_private, hidden ? "End private chat" : "Private chat", hidden, () -> {
            History.hide(this, !hidden);
            android.widget.Toast.makeText(this, hidden ? "Private chat is over. Nothing of it was kept." : "Nothing you ask now is kept.", android.widget.Toast.LENGTH_LONG).show();
        });
        setRecentsScreenshotEnabled(!hidden);
    }

    private void chip(int icon, String s, boolean on, Runnable r) {
        LinearLayout x = new LinearLayout(this);
        x.setGravity(Gravity.CENTER);
        x.setMinimumHeight(dp(48));
        x.setPadding(dp(12), 0, dp(14), 0);
        x.setBackground(k.touch(Skin.box(this, on ? k.accent() : k.card(), k.line(), 24), 24, this));
        x.addView(k.icon(this, icon, on ? k.on() : k.accent()), new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = k.text(this, s, 15, on ? k.on() : k.ink(), on);
        t.setPadding(dp(8), 0, 0, 0);
        x.addView(t);
        Skin.button(x, s, r);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = dp(8);
        bar.addView(x, p);
    }

    private void draw() {
        int h = LocalTime.now().getHour();
        hello.setText(h < 4 ? "Still up?" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening");
        String sky = Rundown.lastSky(this);
        under.setText(LocalDate.now().format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)) + (sky == null ? "" : "\n" + sky));
        List<Today.Card> all = now.cards(this);
        StringBuilder same = new StringBuilder();
        for (Today.Card c : all) same.append(c.id()).append('|').append(c.title()).append('|').append(c.go()).append('\n');
        if (same.toString().equals(drawn) && cards.getChildCount() > 0) {
            // only the time went on: the screen stays as it is under your finger
            for (int n = 0; n < all.size(); n++) {
                View v = cards.getChildAt(n);
                ((TextView) v.getTag()).setText(all.get(n).line());
                v.setContentDescription(says(all.get(n)));
            }
            return;
        }
        drawn = same.toString();
        cards.removeAllViews();
        for (Today.Card c : all) card(c, all);
        if (all.isEmpty() && !Today.locked(this)) nothing();
    }

    private static String says(Today.Card c) {
        return c.title() + ". " + c.line() + ". " + c.go();
    }

    private void card(Today.Card c, List<Today.Card> all) {
        boolean hot = c.kind().equals(Today.PROBLEM);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(72));
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        android.graphics.drawable.GradientDrawable box = Skin.box(this, k.card(), k.line(), 18);
        if (hot) box.setStroke(dp(2), k.accent());
        r.setBackground(k.touch(box, 18, this));
        r.addView(k.icon(this, c.icon(), k.accent()), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(14), 0, dp(10), 0);
        TextView t = k.text(this, c.title(), 17, k.ink(), true), d = k.text(this, c.line(), 15, k.quiet(), false);
        for (TextView v : new TextView[]{t, d}) {
            v.setMaxLines(2);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        words.addView(t);
        words.addView(d);
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(k.text(this, c.go(), 16, k.accent(), true));
        r.setTag(d);
        Skin.button(r, says(c), () -> c.then().accept(this));
        r.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            held(c, all);
            return true;
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.bottomMargin = dp(10);
        cards.addView(r, p);
    }

    /** What you can do with a card you hold. */
    private void held(Today.Card c, List<Today.Card> all) {
        List<String> names = new ArrayList<>();
        List<Runnable> does = new ArrayList<>();
        names.add(c.kind().equals(Today.PROBLEM) ? "Hide until tomorrow" : "Put this one away");
        does.add(() -> Today.away(this, c.id()));
        if (!c.kind().equals(Today.PROBLEM)) {
            String up = null;
            for (Today.Card x : all) {
                if (x.kind().equals(c.kind())) break;
                if (!x.kind().equals(Today.PROBLEM)) up = x.kind();
            }
            if (up != null) {
                String other = up;
                names.add("Move up");
                does.add(() -> Today.before(this, c.kind(), other));
            }
            names.add("Never show: " + Today.name(c.kind()).toLowerCase(Locale.US));
            does.add(() -> {
                Today.hide(this, c.kind(), true);
                android.widget.Toast.makeText(this, "You can bring it back in Settings, under Cards on Today.", android.widget.Toast.LENGTH_LONG).show();
            });
        }
        new AlertDialog.Builder(this).setTitle(c.title()).setItems(names.toArray(new String[0]), (d, w) -> {
            does.get(w).run();
            draw();
        }).show();
    }

    private void nothing() {
        TextView t = k.text(this, "Nothing needs you right now.", 17, k.ink(), true);
        t.setPadding(dp(4), dp(20), dp(4), dp(4));
        cards.addView(t);
        TextView d = k.text(this, "Ask me something, or try one of these:", 15, k.quiet(), false);
        d.setPadding(dp(4), 0, dp(4), dp(12));
        cards.addView(d);
        for (String s : new String[]{"What's on tomorrow?", "Find tacos near me", "Set a timer for 10 minutes"}) {
            TextView x = k.text(this, s, 16, k.ink(), false);
            x.setGravity(Gravity.CENTER_VERTICAL);
            x.setMinHeight(dp(50));
            x.setPadding(dp(18), 0, dp(18), 0);
            x.setBackground(k.touch(Skin.box(this, k.card(), k.line(), 25), 25, this));
            Skin.button(x, s, () -> panel.put(s));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.bottomMargin = dp(8);
            cards.addView(x, p);
        }
    }

    // ------------------------------------------------------------------ keeping it fresh

    private final Runnable tick = this::tick;

    private void tick() {
        main.removeCallbacks(tick);
        if (!here) return;
        if (!panel.talking()) draw();
        if (!Today.locked(this) && (loadedAt == 0 || android.os.SystemClock.elapsedRealtime() - loadedAt > FRESH_MS)) load();
        main.postDelayed(tick, drawn.contains("timer ") ? 1000 : 5000);
    }

    /** Something changed that takes a moment to show. */
    void soon() {
        main.postDelayed(tick, 600);
    }

    private void load() {
        if (loading) return;
        loading = true;
        loadedAt = android.os.SystemClock.elapsedRealtime();
        Context app = getApplicationContext();
        Hermes.background(() -> {
            Today t = Today.load(app);
            main.post(() -> {
                loading = false;
                if (Today.locked(this)) loadedAt = 0;
                now = t;
                if (here && !panel.talking()) draw();
            });
            // after the rest: it goes over the network
            if (!Today.hidden(app).contains(Today.HOUSE) && House.usable(app) && House.glance(app)) main.post(() -> {
                if (here && !panel.talking()) draw();
            });
        });
    }

    private final ContentObserver changes = new ContentObserver(main) {
        @Override
        public void onChange(boolean self) {
            main.removeCallbacks(reload);
            main.postDelayed(reload, 700);
        }
    };
    private final Runnable reload = () -> {
        if (here) load();
    };

    /** While the phone is locked there is nothing to show, so what there is gets read the moment it opens. */
    private final BroadcastReceiver opened = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            loadedAt = 0;
            main.post(tick);
        }
    };

    @Override
    protected void onStart() {
        super.onStart();
        main.removeCallbacks(gone);
        History.pay(this, false);
        registerReceiver(opened, new IntentFilter(Intent.ACTION_USER_PRESENT), RECEIVER_EXPORTED);
        for (String[] s : new String[][]{{"content://mms-sms/", android.Manifest.permission.READ_SMS}, {"content://com.android.calendar/", android.Manifest.permission.READ_CALENDAR}})
            if (checkSelfPermission(s[1]) == PackageManager.PERMISSION_GRANTED) getContentResolver().registerContentObserver(Uri.parse(s[0]), true, changes);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (stale() && !panel.talking()) {
            recreate();
            return;
        }
        here = true;
        // back after a while, it is Today again
        if (panel.talking() && leftAt > 0 && android.os.SystemClock.elapsedRealtime() - leftAt > FRESH_MS) panel.back();
        Cast.take(this);
        if (Cast.room == null) Cast.unhush(this);              // she was stopped in the middle of a cast
        small.invalidate();
        load();
        tick();
        String s = put;
        put = null;
        if (s != null) {
            if (panel.talking()) panel.back();
            panel.put(s);
        }
    }

    @Override
    protected void onPause() {
        here = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        getContentResolver().unregisterContentObserver(changes);
        unregisterReceiver(opened);
        // the clock passes by without a screen when she sets a timer: that isn't leaving
        main.postDelayed(gone, LEFT_MS);
        leftAt = android.os.SystemClock.elapsedRealtime();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        panel.stop();
        if (isFinishing()) History.hide(this, false);          // you closed her
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (panel.talking()) dismiss();
        else super.onBackPressed();
    }

    // ------------------------------------------------------------------ what the cards do

    void ask(String words) {
        panel.given(words);
    }

    /** The lights on the card, and no others. */
    void lightsOff(java.util.List<house.owl.nyx.brain.HouseGate.Thing> on) {
        House.run(this, new house.owl.nyx.brain.HouseWords.Plan("off", null, null, on, on.size() == 1 ? on.get(0).name() : "the lights", java.util.List.of(), null), s -> {
            android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show();
            loadedAt = 0;
            soon();
        }, bad -> android.widget.Toast.makeText(this, House.why(bad), android.widget.Toast.LENGTH_LONG).show());
    }

    void move(Move m, String words) {
        panel.move(m, words);
    }

    /** Opens another app from a card. */
    void leave(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            android.widget.Toast.makeText(this, "I can't find an app for that.", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ what she asks for while you talk

    @Override
    public void open(Intent i) {
        startActivity(i);
    }

    @Override
    public void dismiss() {
        panel.back();
        if (stale()) recreate();               // you asked for her other look
        else tick();
    }

    @Override
    public void unlock(String words) {
        UnlockActivity.start(this, words);
        dismiss();
    }

    /** `words`: what you had asked, to do it after all. */
    @Override
    public void allow(String words, String[] permissions) {
        asking = words;
        requestPermissions(permissions, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] said) {
        boolean all = said.length > 0;
        for (int s : said) all &= s == PackageManager.PERMISSION_GRANTED;
        Journal.put(this, "asked for a permission", "allowed", all);
        String w = asking;
        asking = null;
        if (all && w != null) panel.again(w);
        else if (all && panel.talking()) panel.start(android.os.SystemClock.elapsedRealtime());      // it was the microphone she missed
        else if (!all && said.length > 0 && !shouldShowRequestPermissionRationale(asked[0])) {
            // Android doesn't ask a third time
            new AlertDialog.Builder(this).setTitle("Android won't ask again").setMessage("You can allow it in the phone's own settings for Nyx, under Permissions.")
                    .setPositiveButton("Open them", (d, x) -> leave(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))))
                    .setNegativeButton("Not now", null).show();
        }
        load();
        draw();
    }
}
