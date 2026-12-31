package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import house.owl.nyx.brain.Say;

/** Everything about her that you may want to change: a row for each page, and a box that finds a setting by its name. */
public final class SettingsActivity extends Page {
    private EditText box;
    private String find = "";

    /** A setting to find: its name, other words for it, and the page it is on. */
    private record Entry(int icon, String name, String words, String on, Intent open) {
    }

    @Override
    String title() {
        return "Settings";
    }

    /** One of the pages, by the name SettingWords gives it; null is this one. */
    static Intent open(Context c, String page) {
        if (page == null) return new Intent(c, SettingsActivity.class);
        return switch (page) {
            case "model" -> new Intent(c, ModelsActivity.class);
            case "connect" -> new Intent(c, ConnectActivity.class);
            case "house" -> HouseActivity.page(c, null);
            default -> OptionsActivity.page(c, page);
        };
    }

    static String name(String page) {
        return page == null ? "my settings" : switch (page) {
            case "model" -> "my models";
            case "connect" -> "my connections";
            case "house" -> "my Home Assistant settings";
            default -> OptionsActivity.name(page).toLowerCase(Locale.US).replace("hey nyx", "Hey Nyx").replaceAll("[“”]", "") + " settings";
        };
    }

    @Override
    void fill() {
        if (box == null) box = search("Find a setting", s -> {
            find = s;
            list.removeViews(1, list.getChildCount() - 1);              // the box keeps its place, and the keyboard
            rest();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(4);
        list.addView(box, p);
        rest();
    }

    private void rest() {
        if (find.isEmpty()) groups();
        else found();
    }

    private void groups() {
        Today.Card trouble = Today.trouble(this);
        if (trouble != null) row(trouble.icon(), trouble.title(), trouble.line(), ATTENTION, true, () -> go(trouble.id().startsWith("notes") ? OptionsActivity.RUNDOWN : "connect"));
        String mode = WakeService.mode(this), why = WakeService.why(this);
        LocalTime t = Rundown.at(this);
        int bad = Health.problems(this), hidden = Today.hidden(this).size(), size = Comfort.size(this);
        head("Nyx");
        String day = Manner.today(this);
        page(R.drawable.ui_text, OptionsActivity.MANNER, house.owl.nyx.brain.Style.title(Manner.now(this).set()) + (day != null ? ", just for today" : ""));
        page(R.drawable.ui_face, OptionsActivity.LOOK, (Face.look(this).equals(Face.GOTH) ? "Gothic" : "Colorful") + switch (Comfort.light(this)) {
            case Comfort.LIGHT -> ", always light";
            case Comfort.DARK -> ", always dark";
            default -> ", light or dark as the phone";
        });
        page(R.drawable.ui_display, OptionsActivity.DISPLAY, (size == 0 ? "Text as the phone" : size == 1 ? "Larger text" : "Largest text") + (Comfort.contrast(this) ? ", more contrast" : ""));
        page(R.drawable.ui_wave, OptionsActivity.VOICE, voice(this) + ". " + switch (Voice.when(this)) {
            case Voice.WRITTEN -> "Answers in writing";
            case Voice.RINGER -> "Answers out loud, unless the phone is silent";
            default -> "Answers out loud";
        });
        page(R.drawable.ui_mic, OptionsActivity.WAKE, mode.equals(WakeService.OFF) ? "Off" : WakeService.listening() ? "Listening now" : "Waiting: " + (why == null ? "starting" : why));
        row(R.drawable.ui_brain, "Model", Models.ready(this) ? Models.now(this).name() + ", " + Models.now(this).place() : "Only the phone's own", null, false, () -> go("model"));
        head("Every day");
        page(R.drawable.ui_sun, OptionsActivity.RUNDOWN, t == null ? "Off" : !Rundown.allowed(this) ? "Notifications are off" : "Around " + Say.clock(t));
        page(R.drawable.ui_cards, OptionsActivity.CARDS, hidden == 0 ? "All of them, when they matter" : hidden + " hidden");
        page(R.drawable.ui_night, OptionsActivity.KIOSK, KioskActivity.showing() ? "On" : "A clock for your nightstand");
        page(R.drawable.ui_car, OptionsActivity.CAR, Car.privately(this) ? "Texts stay private" : "She can read your texts to you");
        row(R.drawable.ui_cast, "Cast this phone to a room", Cast.room == null ? null : "Now in " + Cast.room.name(), null, false, () -> startActivity(new Intent(this, CastActivity.class)));
        head("Connections");
        row(R.drawable.ui_plug, "Setup and connections", bad == 0 ? "All working" : bad == 1 ? "1 thing needs attention" : bad + " things need attention", null, false, () -> go("connect"));
        head("Privacy and help");
        int days = History.days(this), owed = History.owed(this);
        page(R.drawable.ui_private, OptionsActivity.PRIVACY, owed > 0 ? "Something is still waiting to be deleted at home" : days == 0 ? "History is off" : days < 0 ? "Kept until you delete it" : "Kept for " + days + " days");
        int notes = Memory.notes(this).size();
        page(R.drawable.ui_brain, OptionsActivity.MEMORY, notes == 0 ? null : notes == 1 ? "1 note" : notes + " notes");
        page(R.drawable.ui_list, OptionsActivity.SENT, null);
        page(R.drawable.ui_warn, OptionsActivity.WRONG, null);
        row(R.drawable.ui_help, "What she can do", null, null, false, () -> startActivity(new Intent(this, HelpActivity.class)));
        try {
            say("Nyx " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            // she is running, so she is there
        }
    }

    private void page(int icon, String page, String how) {
        row(icon, OptionsActivity.name(page), how, null, false, () -> go(page));
    }

    private void go(String page) {
        startActivity(open(this, page));
    }

    // ------------------------------------------------------------------ finding one

    private void found() {
        List<Entry> hits = new ArrayList<>();
        // every word you typed has to begin a word of it; those with it in the name come first
        for (boolean name : new boolean[]{true, false}) for (Entry e : all()) if (!hits.contains(e) && fits(name ? e.name : e.name + " " + e.on + " " + e.words)) hits.add(e);
        for (Entry e : hits) row(e.icon, e.name, e.on.equals(e.name) ? null : e.on, null, false, () -> startActivity(e.open));
        if (hits.isEmpty()) say("No setting by that name. Wi-Fi, sound and the like are in the phone's own settings.");
    }

    private boolean fits(String s) {
        String in = " " + s.toLowerCase(Locale.US).replaceAll("[^\\p{L}\\p{N}]+", " ");
        for (String w : find.replaceAll("[^\\p{L}\\p{N}]+", " ").strip().split(" ")) if (!in.contains(" " + w)) return false;
        return true;
    }

    private List<Entry> all;

    private List<Entry> all() {
        if (all != null) return all;
        all = new ArrayList<>();
        add(R.drawable.ui_text, OptionsActivity.MANNER, "Personality", "character style tone manner talk", "Flirty, sweet, witty, cozy, executive, mysterious or your own", "style tone teasing serious kind professional dry funny warm prompt waifu", "What she calls you", "name nickname pet names gorgeous", "Words she never uses", "ban avoid swear",
                "How much she says", "short long brief length answers", "In your own words", "custom instructions personality pirate");
        add(R.drawable.ui_face, OptionsActivity.LOOK, "Look", "style avatar appearance", "Colorful or Gothic", "style avatar outfit theme goth pink", "How large she is", "size hide hidden small picture avatar", "Light or dark", "theme night day mode dark light", "Less movement", "animation motion sway still");
        add(R.drawable.ui_display, OptionsActivity.DISPLAY, "Text and display", "accessibility screen", "Text size", "font bigger larger big letters", "Size of her answers", "font bigger larger text extra large", "More contrast", "accessibility colors readable",
                "Vibrate when she listens", "vibration buzz haptic accessibility");
        add(R.drawable.ui_wave, OptionsActivity.VOICE, "Voice", "speech sound", "Answer out loud or in writing", "speak silent quiet mute vibrate aloud text", "Which voice she has", "hear test try sample cute witty cozy executive mysterious dark own");
        add(R.drawable.ui_mic, OptionsActivity.WAKE, "“Hey Nyx”", "wake word listen microphone hands free battery charging headset");
        add(R.drawable.ui_brain, "model", "Model", "brain ai cloud home cost price switch claude chatgpt gemini qwen");
        add(R.drawable.ui_list, OptionsActivity.SPEND, "Spending limit", "money cost dollars budget month cloud price bill");
        add(R.drawable.ui_sun, OptionsActivity.RUNDOWN, "Morning rundown", "notification weather briefing daily", "Time of the rundown", "clock hour schedule when");
        add(R.drawable.ui_cards, OptionsActivity.CARDS, "Cards on Today", "home screen hide show timers alarms event casting texts");
        add(R.drawable.ui_night, OptionsActivity.KIOSK, "Kiosk mode", "bedside clock nightstand night alarm dock stand screen", "Night hours", "dim dark brightness clock bedside schedule");
        add(R.drawable.ui_car, OptionsActivity.CAR, "In the car", "driving android auto", "Private texts in the car", "read messages driving privacy");
        all.add(new Entry(R.drawable.ui_cast, "Cast this phone to a room", "tv speaker screen sound music mirror", "Every day", new Intent(this, CastActivity.class)));
        add(R.drawable.ui_plug, "connect", "Setup and connections", "connect account working", "Digital assistant", "side button default role", "Permissions", "allow contacts calendar sms location microphone", "Hermes", "address key house home computer web agent cloudflare",
                "Home Assistant", "house home lights heating thermostat smart devices rooms token sign in", "Gmail", "email mail google account sign in", "Google Maps", "places key search", "Claude, ChatGPT or Gemini", "own key api openai anthropic google cloud brain", "Front door", "lock fingerprint key", "Widget and home screen bar", "home screen add nyx bar");
        add(R.drawable.ui_private, OptionsActivity.PRIVACY, "Privacy and history", "chat history conversations past log keep days", "Private chat", "incognito secret hidden", "Delete everything", "erase clear wipe history", "Keep conversations for", "days retention history off");
        add(R.drawable.ui_brain, OptionsActivity.MEMORY, "What I remember", "memory notes people learn", "Notes", "remember memory", "People", "sister mom family relation who", "Save new notes", "memory learn off");
        add(R.drawable.ui_list, OptionsActivity.SENT, "What went to Hermes or the cloud", "privacy history log cloud sent clear delete");
        add(R.drawable.ui_warn, OptionsActivity.WRONG, "What she got wrong", "mistakes errors misheard delete");
        all.add(new Entry(R.drawable.ui_help, "What she can do", "help examples commands ideas", "Privacy and help", new Intent(this, HelpActivity.class)));
        return all;
    }

    /** The page itself, then what is on it: a name and other words for it, in turns. */
    private void add(int icon, String page, String name, String... more) {
        all.add(new Entry(icon, name, more[0], name, open(this, page)));
        for (int n = 1; n + 1 < more.length; n += 2) all.add(new Entry(icon, more[n], more[n + 1], name, open(this, more[n].equals("Home Assistant") ? "house" : page)));
    }
}
