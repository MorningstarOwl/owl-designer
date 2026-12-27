package house.owl.nyx.personal;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import house.owl.nyx.brain.CloudWords;

/**
 * Setting her up on a new phone, one thing at a time. You can leave at any of them; Today has a card that goes on from there, and
 * everything here is in Settings too. A phone that already had her never sees it.
 */
public final class StartActivity extends Page {
    static final int MEET = 0, FILES = 1, ROLE = 2, ALLOW = 3, BRAIN = 4, HOME = 5, MANNER = 6, TRY = 7, STEPS = 8;
    /** Google wants the assistant role asked for before the permissions that come with it. */
    private static final String[] TITLES = {"Meet Nyx", "Her voice", "Your assistant", "What she may use", "Her brain", "Your home", "How she talks", "Try her"};

    private int step;
    /** Only this one, from Settings: no steps before or after it. */
    private boolean alone;
    private boolean mobile;

    // ------------------------------------------------------------------ how far you are

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("start", 0);
    }

    /** Not finished: true from the first time she is opened until the last step. */
    static boolean unfinished(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("done", false)) return false;
        if (!p.contains("step") && inUse(c)) {
            p.edit().putBoolean("done", true).apply();
            return false;
        }
        return true;
    }

    /** She was here before there were steps: an update, on a phone where she already works. */
    private static boolean inUse(Context c) {
        try {
            android.content.pm.PackageInfo i = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return i.firstInstallTime != i.lastUpdateTime && (Health.assistant(c) || Hermes.ready(c) || Health.hears(c));
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Opens by itself, until you say "later". */
    static boolean now(Context c) {
        return unfinished(c) && !prefs(c).getBoolean("later", false);
    }

    static String far(Context c) {
        return "Step " + (Math.min(STEPS - 1, prefs(c).getInt("step", 0)) + 1) + " of " + STEPS;
    }

    static Intent page(Context c, int only) {
        return new Intent(c, StartActivity.class).putExtra("only", only).setIdentifier("start " + only);
    }

    private void go(int n) {
        step = n;
        prefs(this).edit().putInt("step", n).apply();
        draw();
        top();
        speakTitle();
    }

    private void later() {
        prefs(this).edit().putBoolean("later", true).apply();
        finish();
    }

    /** What you left out was your choice, so Today doesn't keep asking for it. */
    private void done() {
        prefs(this).edit().putBoolean("done", true).putBoolean("no voice", !on(Fetch.VOICE)).putBoolean("no role", !Health.assistant(this)).putBoolean("no ears", !Health.hears(this)).putBoolean("no all", Health.missing(this) > 0).apply();
    }

    /** "voice", "role", "ears" or "all" of the permissions: you went through the steps without it. */
    static boolean without(Context c, String what) {
        return prefs(c).getBoolean("no " + what, false);
    }

    /** From the first step, to see it all again. */
    static void again(Context c) {
        prefs(c).edit().putInt("step", 0).apply();
        c.startActivity(new Intent(c, StartActivity.class));
    }

    // ------------------------------------------------------------------ the page

    @Override
    void start() {
        int only = getIntent().getIntExtra("only", -1);
        alone = only >= 0;
        step = alone ? only : Math.max(0, Math.min(STEPS - 1, prefs(this).getInt("step", 0)));
        if (!alone) prefs(this).edit().putInt("step", step).putBoolean("later", false).apply();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) mobile = b.getBoolean("mobile");
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putBoolean("mobile", mobile);
    }

    @Override
    String title() {
        return alone && step == FILES ? "Voice and small model" : TITLES[step];
    }

    @Override
    void back() {
        if (alone) finish();
        else if (step == 0) later();
        else go(step - 1);
    }

    @Override
    public void onBackPressed() {
        back();
    }

    @Override
    void fill() {
        list.removeCallbacks(tick);
        bars.clear();
        if (!alone) say("Step " + (step + 1) + " of " + STEPS);
        switch (step) {
            case MEET -> meet();
            case FILES -> files();
            case ROLE -> role();
            case ALLOW -> allow();
            case BRAIN -> brain();
            case HOME -> home();
            case MANNER -> manner();
            default -> tryHer();
        }
        foot();
    }

    /** What is under the page: out on the left, on at the right. */
    private void foot() {
        foot.removeAllViews();
        if (alone) return;
        boolean last = step == TRY;
        if (!last) {
            TextView t = k.text(this, "Finish later", 16, k.quiet(), false);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(52));
            t.setPadding(dp(16), 0, dp(16), 0);
            t.setBackground(k.touch(null, 26, this));
            Skin.button(t, "Finish later", this::later);
            foot.addView(t);
        }
        foot.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        String on = last ? "Start using Nyx" : step == MEET ? "Let's start" : ready() ? "Next" : "Skip for now";
        TextView t = k.text(this, on, 17, k.on(), true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(52));
        t.setPadding(dp(28), 0, dp(28), 0);
        t.setBackground(k.touch(Skin.box(this, k.accent(), 0, 26), 26, this));
        Skin.button(t, on, () -> {
            if (!last) {
                go(step + 1);
                return;
            }
            done();
            finish();
        });
        foot.addView(t);
    }

    /** Is there something here already, so that going on isn't skipping? */
    private boolean ready() {
        return switch (step) {
            case FILES -> on(Fetch.VOICE) || on(Fetch.MIND);
            case ROLE -> Health.assistant(this);
            case ALLOW -> {
                for (Group g : GROUPS) if (g.has(this)) yield true;
                yield false;
            }
            case BRAIN -> Models.ready(this) || on(Fetch.MIND);
            case HOME -> House.ready(this);
            default -> true;
        };
    }

    private boolean on(String what) {
        Fetch.State s = Fetch.state(this, what);
        return s.there() || s.going();
    }

    // ------------------------------------------------------------------ 1: hello

    private void meet() {
        words("I'm Nyx, an assistant for your phone. Talk to me or type, whichever you like.");
        point(R.drawable.ui_mic, "Ask me about your day, your texts, places, timers, or anything you're curious about.");
        point(R.drawable.ui_check, "I show you every text and email before it goes out. Nothing is sent until you say so.");
        point(R.drawable.ui_lock, "I do what I can on this phone. You choose what else I'm connected to.");
        head("Which look do you like?");
        looks();
        say("You can change this, and everything on the next pages, in Settings.");
    }

    private void words(String s) {
        TextView t = k.text(this, s, 18, k.ink(), false);
        t.setPadding(dp(4), dp(4), dp(4), dp(10));
        list.addView(t);
    }

    private void point(int icon, String s) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(dp(4), dp(8), dp(4), dp(8));
        r.addView(k.icon(this, icon, k.accent()), new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = k.text(this, s, 16, k.ink(), false);
        t.setPadding(dp(16), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        list.addView(r);
    }

    // ------------------------------------------------------------------ 2: her files

    /** The lines that change while a download runs; the page itself stays as it is under your finger. */
    private final List<TextView> bars = new ArrayList<>();
    private String shown = "";
    private final Runnable tick = this::tick;

    private void files() {
        words("Two parts of her are too big to come with the app. They download by themselves while you go on.");
        part(Fetch.VOICE, "Her voice", "Without it she answers in writing.");
        part(Fetch.MIND, "Her small model", Fetch.roomy(this) ? "For small talk and loosely worded requests without the internet." : "For small talk without the internet. This phone may not have enough memory for it.");
        boolean all = Fetch.there(this, Fetch.VOICE) && Fetch.there(this, Fetch.MIND);
        if (!all) flip("Use mobile data too", "Off: only on Wi-Fi without a data limit", mobile, () -> {
            mobile = !mobile;
            for (String what : new String[]{Fetch.VOICE, Fetch.MIND}) {
                Fetch.State s = Fetch.state(this, what);
                if (mobile && s.going() && "wifi".equals(s.why())) begin(what);           // it was waiting for just this
            }
            draw();
        });
        say("They come from Hugging Face, a public site for AI models. It sees your phone's internet address, as any site does, and nothing you say. Each file is checked before she uses it. Her voice is Kokoro and the model is Qwen3.5, both free under the Apache 2.0 licence.");
        shown = how();
        if (!all) list.postDelayed(tick, 1000);
    }

    private void part(String what, String name, String use) {
        Fetch.State s = Fetch.state(this, what);
        String size = size(Fetch.size(what));
        if (what.equals(Fetch.VOICE) && s.there() && Voice.broken(this)) {
            row(R.drawable.ui_wave, name, "It stopped the app three times, so she answers in writing. This phone may not be able to run it.", "Try again", true, () -> {
                Voice.again(this);
                draw();
            });
            return;
        }
        View r = row(what.equals(Fetch.VOICE) ? R.drawable.ui_wave : R.drawable.ui_brain, name, s.there() ? use(what) : line(s, use, size), s.there() ? "On this phone" : s.going() ? "Stop" : s.why() != null ? "Try again" : "Get it, " + size, !s.there(), () -> {
            if (s.there()) return;
            if (s.going()) Fetch.stop(this, what);
            else begin(what);
            draw();
        });
        if (s.going()) {
            TextView t = (TextView) ((LinearLayout) ((LinearLayout) r).getChildAt(1)).getChildAt(1);
            t.setTag(what);
            bars.add(t);
        }
    }

    private static String use(String what) {
        return what.equals(Fetch.VOICE) ? "She can speak." : "She can chat without the internet.";
    }

    private void begin(String what) {
        String bad = Fetch.start(this, what, mobile);
        if (bad != null) android.widget.Toast.makeText(this, bad.equals("space") ? "There isn't enough room: she needs " + size(Fetch.size(what)) + " and a little more." : "Android wouldn't start the download. Try again in a minute.", android.widget.Toast.LENGTH_LONG).show();
    }

    private static String size(long n) {
        return n >= 1_000_000_000 ? String.format(Locale.US, "%.1f GB", n / 1e9) : Math.round(n / 1e6) + " MB";
    }

    private static String line(Fetch.State s, String use, String size) {
        if (s.checking()) return "Checking it…";
        String far = size(s.have()) + " of " + size;
        if (s.why() == null) return s.going() ? far : use;
        return switch (s.why()) {
            case "wifi" -> far + ". Waiting for Wi-Fi.";
            case "offline" -> far + ". Waiting for the internet.";
            case "space" -> "It stopped: there isn't enough room on the phone.";
            case "broken" -> "What came wasn't the right file, so I didn't keep it.";
            default -> "It stopped.";
        };
    }

    /** All that decides which rows there are, without how far they have come. */
    private String how() {
        StringBuilder b = new StringBuilder();
        for (String what : new String[]{Fetch.VOICE, Fetch.MIND}) {
            Fetch.State s = Fetch.state(this, what);
            b.append(s.there()).append(s.going()).append(!s.going() ? s.why() : "").append(' ');
        }
        return b.toString();
    }

    private void tick() {
        if (step != FILES || !hasWindowFocus() && isFinishing()) return;
        if (!how().equals(shown)) {
            draw();
            return;
        }
        for (TextView t : bars) {
            String what = (String) t.getTag(), s = line(Fetch.state(this, what), "", size(Fetch.size(what)));
            if (!s.contentEquals(t.getText())) t.setText(s);
        }
        list.postDelayed(tick, 1000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        list.removeCallbacks(tick);
    }

    // ------------------------------------------------------------------ 3: the role

    private void role() {
        boolean is = Health.assistant(this);
        words(is ? "She's your phone's assistant now." : "Make Nyx your phone's assistant. Then a button opens her over any app, and Android lets her help with your texts.");
        row(R.drawable.ui_mic, "Digital assistant", is ? "Nyx" : "Tap, choose “Digital assistant app”, then Nyx", is ? WORKING : "Choose", !is, () -> startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        if (is) say(Build.MANUFACTURER.equalsIgnoreCase("samsung") ? "Hold the side button to call her. If something else opens: Settings, Advanced features, Side button, and set a long press to Digital assistant."
                : "Hold the power button to call her, or swipe up from a bottom corner of the screen.");
        else say("Only one app can be the assistant. You can switch back in the same place at any time.");
        restricted();
    }

    /** Android 15 and later hold these back for an app that came as a file, until you say otherwise. */
    private void restricted() {
        if (Build.VERSION.SDK_INT < 35) return;
        try {
            int from = getPackageManager().getInstallSourceInfo(getPackageName()).getPackageSource();
            if (from != android.content.pm.PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE && from != android.content.pm.PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE) return;
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        row(R.drawable.ui_warn, "If Android calls it a restricted setting", "Open Nyx's page in the phone's settings, tap the three dots at the top, and choose “Allow restricted settings”.", null, false, this::phoneSettings);
    }

    // ------------------------------------------------------------------ 4: permissions

    private record Group(int icon, String name, String why, String... needs) {
        boolean has(Context c) {
            for (String s : needs) if (c.checkSelfPermission(s) != PackageManager.PERMISSION_GRANTED) return false;
            return true;
        }
    }

    private static final List<Group> GROUPS = List.of(
            new Group(R.drawable.ui_mic, "Talking", "The microphone, so she can hear you", Manifest.permission.RECORD_AUDIO),
            new Group(R.drawable.ui_text, "People, texts and calls", "Reads and sends texts, and calls people by name", Manifest.permission.READ_CONTACTS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE),
            new Group(R.drawable.ui_calendar, "Calendar", "Tells you what's on, and adds events", Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            new Group(R.drawable.ui_pin, "Places", "Your location, for “near me” and directions", Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            new Group(R.drawable.ui_alarm, "Notifications", "For your morning rundown, if you want one", Manifest.permission.POST_NOTIFICATIONS));

    private void allow() {
        words("Allow what you'd like help with, and leave out the rest. She'll ask again when you need it.");
        for (int n = 0; n < GROUPS.size(); n++) {
            Group g = GROUPS.get(n);
            int code = n;
            boolean has = g.has(this);
            row(g.icon, g.name, g.why, has ? "Allowed" : "Allow", !has, () -> {
                if (has) phoneSettings();
                else {
                    before = asks(g);
                    requestPermissions(g.needs, 100 + code);
                }
            });
        }
        say("On a locked phone she asks you to unlock it before she reads any of this, except while you drive.");
        restricted();
    }

    private boolean before;

    private boolean asks(Group g) {
        for (String s : g.needs) if (shouldShowRequestPermissionRationale(s)) return true;
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] said) {
        if (code < 100 || code >= 100 + GROUPS.size() || said.length == 0) return;
        Group g = GROUPS.get(code - 100);
        // refused without a question: Android doesn't ask a third time, so it is up to its own page
        if (!g.has(this) && !before && !asks(g) && prefs(this).getBoolean("asked " + code, false)) phoneSettings();
        prefs(this).edit().putBoolean("asked " + code, true).apply();
        draw();
    }

    private void phoneSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
    }

    // ------------------------------------------------------------------ 5: her brain

    private void brain() {
        boolean ready = Models.ready(this);
        words(ready ? "She thinks with " + Models.now(this).name() + ", " + Models.now(this).place() + "." : "Timers, texts, your calendar and calls need no brain at all. For questions, for the web and for real conversation she needs a larger model.");
        head("Your own computer");
        boolean hermes = Hermes.ready(this);
        row(R.drawable.ui_home, "Hermes", "Free. For people who already run it on a computer of their own.", hermes ? WORKING : NOT_YET, false, () -> startActivity(ConnectActivity.only(this, "hermes")));
        head("In the cloud, with a key of your own");
        for (String who : CloudWords.ALL) row(R.drawable.ui_key, CloudWords.name(who), "Billed to you by " + CloudWords.company(who) + ", for what you use", Cloud.ready(this, who) ? WORKING : NOT_YET, false, () -> startActivity(ConnectActivity.only(this, who)));
        say((Models.limit(this) == 0 ? "" : "She stops at $" + Models.limit(this) + " a month for cloud models, which you can change later. ") + "A subscription to ChatGPT or Gemini doesn't include a key.");
        head("Neither");
        say(on(Fetch.MIND) ? "Then her small model does the talking. It's private and works without the internet, but it knows little and can't look things up." : "Then she does only what she knows by herself. The small model from step " + (FILES + 1) + " adds some small talk.");
    }

    // ------------------------------------------------------------------ 6: the house

    private void home() {
        int things = House.ready(this) ? House.things(this).size() : 0;
        words("If you use Home Assistant, she can work your lights and heating. You choose which things she may touch. She never touches locks, alarms or garage doors here.");
        row(R.drawable.ui_home, "Home Assistant", !House.ready(this) ? "Sign in on its own page. She never sees your password." : things == 0 ? "Connected. Now choose what she may use" : things == 1 ? "1 thing she may use" : things + " things she may use",
                House.ready(this) && things > 0 ? WORKING : House.ready(this) ? "Choose" : NOT_YET, House.ready(this) && things == 0, () -> startActivity(HouseActivity.page(this, null)));
        say("Your phone has to be on your home Wi-Fi for this. If you don't use Home Assistant, just go on.");
    }

    // ------------------------------------------------------------------ 7: how she talks

    private void manner() {
        yours();
        head("Her style");
        styles();
        say("When you're hurt or sad, or the news is bad, she drops it and is simply kind. Pet names, length and more are in Settings, under Personality.");
    }

    // ------------------------------------------------------------------ 8: off you go

    private void tryHer() {
        words(Health.assistant(this) ? "That's all. Tap one of these to try her, or hold the button and talk." : "That's all. Tap one of these to try her.");
        String[] tries = {"What's on tomorrow?", "Set a timer for 10 minutes", Models.ready(this) ? "Tell me something about owls" : "Find tacos near me"};
        int[] icons = {R.drawable.ui_calendar, R.drawable.ui_timer, Models.ready(this) ? R.drawable.ui_brain : R.drawable.ui_pin};
        for (int n = 0; n < tries.length; n++) {
            String s = tries[n];
            row(icons[n], s, null, null, false, () -> {
                done();
                HomeActivity.put = s;
                finish();
            });
        }
        head("When you're ready for more");
        row(R.drawable.ui_mail, "Gmail, Google Maps and widgets", "Under Setup and connections", null, false, () -> startActivity(new Intent(this, ConnectActivity.class)));
        row(R.drawable.ui_wave, "“Hey Nyx”", "Call her without touching the phone", null, false, () -> startActivity(OptionsActivity.page(this, OptionsActivity.WAKE)));
        row(R.drawable.ui_sun, "Morning rundown", "Your day in half a minute", null, false, () -> startActivity(OptionsActivity.page(this, OptionsActivity.RUNDOWN)));
        row(R.drawable.ui_help, "What she can do", "Things to say", null, false, () -> startActivity(new Intent(this, HelpActivity.class)));
    }
}
