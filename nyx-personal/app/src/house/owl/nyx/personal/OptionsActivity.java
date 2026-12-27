package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import house.owl.nyx.brain.Prices;
import house.owl.nyx.brain.Say;
import house.owl.nyx.brain.Style;

/** The pages behind the rows in Settings, one for each group. What is chosen here goes into use at once. */
public final class OptionsActivity extends Page {
    static final String MANNER = "manner", LOOK = "look", DISPLAY = "display", VOICE = "voice", WAKE = "wake", RUNDOWN = "rundown", CARDS = "cards", CAR = "car", SENT = "sent", WRONG = "wrong", PRIVACY = "privacy", MEMORY = "memory", SPEND = "spend";
    private static final int NOTES = 4;
    private String page;

    /** The identifier: to Android two pages would be the same intent, and it would bring back the one that was open. */
    static Intent page(Context c, String page) {
        return new Intent(c, OptionsActivity.class).putExtra("page", page).setIdentifier(page);
    }

    static String name(String page) {
        return switch (page) {
            case MANNER -> "Personality";
            case LOOK -> "Look";
            case DISPLAY -> "Text and display";
            case VOICE -> "Voice";
            case WAKE -> "“Hey Nyx”";
            case RUNDOWN -> "Morning rundown";
            case CARDS -> "Cards on Today";
            case CAR -> "In the car";
            case PRIVACY -> "Privacy and history";
            case MEMORY -> "What I remember";
            case SENT -> "What went to Hermes or the cloud";
            case SPEND -> "Spending limit";
            case WRONG -> "What she got wrong";
            default -> "Settings";
        };
    }

    @Override
    void start() {
        page = getIntent().getStringExtra("page");
        if (page == null) page = LOOK;
    }

    @Override
    String title() {
        return name(page);
    }

    @Override
    void fill() {
        switch (page) {
            case MANNER -> manner();
            case DISPLAY -> display();
            case VOICE -> voice();
            case WAKE -> wake();
            case RUNDOWN -> rundown();
            case CARDS -> cards();
            case CAR -> car();
            case PRIVACY -> privacy();
            case MEMORY -> memory();
            case SENT -> sent();
            case WRONG -> wrong();
            case SPEND -> spend();
            default -> look();
        }
    }

    // ------------------------------------------------------------------ how she talks

    private void manner() {
        Style.Choice is = Manner.now(this);
        String today = Manner.today(this), always = Manner.always(this);
        head("Her style");
        if (today != null) row(R.drawable.ui_face, today.equals(Style.SWEET) ? "Sweet, just for today" : "Flirty, just for today", "You asked for that. It ends at midnight.", "End now", true, () -> manner(() -> Manner.today(this, null)));
        choice("Flirty", "Warm and playful, with a little teasing", always.equals(Style.FLIRTY), () -> manner(() -> Manner.always(this, Style.FLIRTY)));
        choice("Sweet", "Sunny and gentle, like a kind friend", always.equals(Style.SWEET), () -> manner(() -> Manner.always(this, Style.SWEET)));
        String line = Style.sample(is);
        TextView t = k.text(this, "“" + line + "”", 17, k.ink(), false);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(Skin.box(this, k.card(), k.line(), 16));
        t.setContentDescription("An example: " + line);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        list.addView(t, p);
        if (Health.voice(this)) row(R.drawable.ui_wave, "Hear it", null, null, false, () -> Voice.say(this, line, android.os.SystemClock.elapsedRealtime(), () -> {
        }));
        say("When you're hurt or sad, or the news is bad, she drops all of it and is simply kind. Texts and emails she writes for you are never in her style.");
        head("What she calls you");
        row(R.drawable.ui_text, "Your name", "What you'd like to be called", is.name() == null ? "Not set" : is.name(), false, () -> write("What should she call you?", "name", "Your name or a nickname", Style.NAME, false));
        if (always.equals(Style.FLIRTY) || is.flirty()) for (String pet : Style.PETS) {
            boolean on = is.pets().contains(pet);
            flip(Character.toUpperCase(pet.charAt(0)) + pet.substring(1), pet.equals(Style.PETS.get(0)) ? "Pet names, now and then. With all of them off she uses none." : null, on, () -> manner(() -> Manner.pet(this, pet, !on)));
        }
        row(R.drawable.ui_warn, "Words she never uses", is.never() == null ? "None" : is.never(), null, false, () -> write("Words she should never use", "never", "With commas between them", Style.NEVER, false));
        head("How much she says");
        String[] names = {"Short", "Normal", "Longer"}, what = {"One sentence", "One or two sentences", "More, when there is something to explain"};
        for (int n = 0; n < names.length; n++) {
            int length = n - 1;
            choice(names[n], what[n], is.length() == length, () -> manner(() -> Manner.length(this, length)));
        }
        head("In your own words");
        row(R.drawable.ui_text, "Anything else about how she talks", is.own() == null ? "For example: talk like a pirate on Fridays" : is.own(), null, false, () -> write("How should she talk?", "own", "For example: talk like a pirate on Fridays", Style.OWN, true));
        say("This changes her tone, not what she may do. Your choices are kept on this phone and go along with each question to the model you picked, and to Hermes if it goes that way.");
        next("Her look", LOOK);
    }

    /** What she said before would pull her back into the old tone. */
    private void manner(Runnable r) {
        r.run();
        Hermes.forget();
        draw();
    }

    private void write(String title, String key, String hint, int most, boolean many) {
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

    // ------------------------------------------------------------------ how she looks, how it reads

    private void look() {
        head("Her style");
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
        head("Light or dark");
        String light = Comfort.light(this);
        choice("Same as the phone", "Changes when the phone does", light.equals(Comfort.AUTO), () -> put("light", Comfort.AUTO));
        choice("Always light", null, light.equals(Comfort.LIGHT), () -> put("light", Comfort.LIGHT));
        choice("Always dark", null, light.equals(Comfort.DARK), () -> put("light", Comfort.DARK));
        head("How large she is");
        String[] sizes = {"Large", "Medium", "Small", "Hidden"};
        for (int n = 0; n < sizes.length; n++) {
            int size = n;
            choice(sizes[n], n == 3 ? "Only her words, and a microphone button" : null, Comfort.her(this) == n, () -> put("her", size));
        }
        head("Movement");
        flip("Less movement", "She doesn't sway or hop, and nothing floats around her. Her eyes and mouth still move.", Comfort.still(this), () -> put("still", !Comfort.still(this)));
        next("Text size, contrast and vibration", DISPLAY);
    }

    private void display() {
        head("Text size");
        String[] sizes = {"Same as the phone", "Larger", "Largest"};
        for (int n = 0; n < sizes.length; n++) {
            int size = n;
            choice(sizes[n], n == 0 ? "The size you picked in the phone's own settings" : null, Comfort.size(this) == n, () -> put("size", size));
        }
        head("Her answers");
        String[] answers = {"Normal", "Large", "Extra large"};
        for (int n = 0; n < answers.length; n++) {
            int size = n;
            choice(answers[n], null, Comfort.answers(this) == n, () -> put("answers", size));
        }
        TextView t = k.text(this, "It's sunny, and you're free until three.", Comfort.ANSWERS[Comfort.answers(this)], k.ink(), false);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(Skin.box(this, k.card(), k.line(), 16));
        t.setContentDescription("An example of her answers at this size");
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        list.addView(t, p);
        head("Easier to see and feel");
        flip("More contrast", "Plain backgrounds, with stronger words and edges", Comfort.contrast(this), () -> put("contrast", !Comfort.contrast(this)));
        flip("Vibrate when she listens", "A short tick when she starts, and one when she stops", Comfort.buzzes(this), () -> put("buzz", !Comfort.buzzes(this)));
        next("Light or dark, and less movement", LOOK);
    }

    private void put(String key, Object v) {
        android.content.SharedPreferences.Editor e = Comfort.prefs(this).edit();
        if (v instanceof Boolean b) e.putBoolean(key, b);
        else if (v instanceof Integer n) e.putInt(key, n);
        else e.putString(key, (String) v);
        e.apply();
        changed();
    }

    /** Where the rest of it is. */
    private void next(String s, String where) {
        head("See also");
        row(where.equals(LOOK) ? R.drawable.ui_face : R.drawable.ui_display, s, null, null, false, () -> {
            startActivity(page(this, where));
            finish();
        });
    }

    // ------------------------------------------------------------------ her voice, her ears

    private void voice() {
        head("When you talk to her, she answers");
        String now = Voice.when(this);
        choice("Out loud", null, now.equals(Voice.ALOUD), () -> when(Voice.ALOUD));
        choice("Out loud, unless the phone is on silent or vibrate", "With headphones she still speaks", now.equals(Voice.RINGER), () -> when(Voice.RINGER));
        choice("In writing only", null, now.equals(Voice.WRITTEN), () -> when(Voice.WRITTEN));
        say("When you type, she always answers in writing. In the car she always speaks, because there is nothing to read.");
        head("Try it");
        boolean voice = Health.voice(this);
        row(R.drawable.ui_wave, "Hear her voice", voice ? null : "Its files aren't on this phone yet", voice ? null : NOT_YET, !voice, () -> {
            if (voice) Voice.say(this, "Hi. This is me.", android.os.SystemClock.elapsedRealtime(), () -> {
            });
            else startActivity(new Intent(this, ConnectActivity.class));
        });
    }

    private void when(String s) {
        Voice.when(this, s);
        draw();
    }

    private void wake() {
        String mode = WakeService.mode(this), why = WakeService.why(this);
        say(mode.equals(WakeService.OFF) ? "It's off." : WakeService.listening() ? "She is listening now." : "She is waiting: " + (why == null ? "starting" : why) + ".");
        head("Listen for “Hey Nyx”");
        String[] modes = {WakeService.OFF, WakeService.CHARGING, WakeService.OUT};
        String[] names = {"Never", "While charging", "While charging, or with a car or headset"};
        for (int n = 0; n < modes.length; n++) {
            String m = modes[n];
            choice(names[n], null, m.equals(mode), () -> {
                WakeService.set(this, m);
                if (!m.equals(WakeService.OFF) && !Rundown.allowed(this)) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTES);
                draw();
                list.postDelayed(() -> {
                    if (!isDestroyed()) draw();                    // she needs a moment to start or stop
                }, 500);
            });
        }
        head("Good to know");
        say("Say “Hey Nyx” and your request in one go. She uses the phone's own microphone, so a phone in a pocket hears badly.");
        say("While she listens, Android shows its green microphone dot. Sound is checked on the phone and dropped; nothing is saved or sent.");
        say("Off the charger she stops at 20% battery, and when power saving is on.");
        String with = Drain.line(this, true), without = Drain.line(this, false);
        if (with != null || without != null) {
            head("Battery with the screen off");
            if (with != null) say("Listening: " + with);
            if (without != null) say("Not listening: " + without);
        }
    }

    // ------------------------------------------------------------------ every day

    private void rundown() {
        LocalTime t = Rundown.at(this);
        say("At your time you get a quiet notification that says nothing about your day. Tap it and she gives you the weather, your calendar, new texts and the email that matters.");
        flip("Offer it every day", null, t != null, () -> {
            if (t == null) time(LocalTime.of(7, 30));
            else {
                Rundown.set(this, null);
                draw();
            }
        });
        if (t != null) row(R.drawable.ui_alarm, "Time", "Android can be a few minutes late", Say.clock(t), false, () -> time(t));
        if (t != null && !Rundown.allowed(this)) row(R.drawable.ui_warn, "Notifications are off", "Without them she can't offer it", "Allow", true, this::notes);
        say("You can also just say “good morning” or “give me my rundown”, at any time.");
    }

    private void time(LocalTime at) {
        new android.app.TimePickerDialog(this, (v, h, m) -> {
            Rundown.set(this, LocalTime.of(h, m));
            if (!Rundown.allowed(this)) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTES);
            draw();
        }, at.getHour(), at.getMinute(), android.text.format.DateFormat.is24HourFormat(this)).show();
    }

    private void notes() {
        asked = true;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTES);
    }

    /** You tapped "Allow", so an answer that never got to you has to lead somewhere. */
    private boolean asked;

    @Override
    public void onRequestPermissionsResult(int code, String[] what, int[] said) {
        if (code == NOTES && asked && said.length > 0 && !Rundown.allowed(this) && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
            startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
        asked = false;
        draw();
    }

    private void cards() {
        say("Each one shows only when it matters. Hold a card on Today to put it away or move it up.");
        Set<String> hidden = Today.hidden(this);
        for (String kind : Today.order(this)) {
            boolean on = !hidden.contains(kind);
            flip(Today.name(kind), null, on, () -> {
                Today.hide(this, kind, on);
                draw();
            });
        }
    }

    private void car() {
        say("Driving mode starts by itself when the phone is connected to Android Auto, and ends when you leave the car. She answers by voice only.");
        head("Your texts, at the start of a drive");
        boolean alone = !Car.privately(this);
        choice("She can read them to you", null, alone, () -> car(false));
        choice("Private until you say otherwise", "She keeps them to herself", !alone, () -> car(true));
        say("This goes for the next drive. On the way, say “private mode” when somebody gets in, and “private mode off” when you're alone again.");
    }

    private void car(boolean privately) {
        Car.privately(this, privately);
        draw();
    }

    // ------------------------------------------------------------------ for you to read

    private void sent() {
        List<String[]> all = Hermes.sent(this, 100);
        say(all.isEmpty() ? "Nothing yet." : "Your own words, as they went out, newest first. This list is only on this phone, for as long as your history. Codes, phone numbers and street addresses are left out here; a private chat isn't in it.");
        if (!all.isEmpty()) row(R.drawable.ui_warn, "Clear this list", null, null, false, () -> sure("Clear this list?", "What Hermes and the companies have stays there.", "Clear", () -> Hermes.clearSent(this)));
        for (String[] s : all) note(s[0], s[1]);
    }

    private void wrong() {
        JSONArray all = Mistakes.all(this);
        say(all.length() == 0 ? "Nothing noted. When she gets something wrong, say “that was wrong”, and she keeps what she heard, on this phone only."
                : "What she heard, and what she did with it, newest first. This list is only on this phone.");
        if (all.length() > 0) row(R.drawable.ui_warn, "Delete all", null, null, false, () -> sure("Delete all of these?", null, "Delete", () -> Mistakes.forget(this)));
        for (int n = all.length() - 1; n >= 0; n--) {
            JSONObject o = all.optJSONObject(n);
            note(o.optString("at").replace('T', ' '), "“" + o.optString("heard") + "”\n→ " + o.optString("did"));
        }
    }

    private void note(String small, String s) {
        TextView a = k.text(this, small, 13, k.quiet(), false), b = k.text(this, s, 16, k.ink(), false);
        a.setPadding(dp(4), dp(16), dp(4), dp(2));
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setTextIsSelectable(true);
        list.addView(a);
        list.addView(b);
    }

    // ------------------------------------------------------------------ what it costs

    private void spend() {
        head("This month");
        List<Models.Spent> bill = Models.bill(this);
        say(Models.sofar(this) + (Models.over(this) ? ". Cloud models are off until next month, or until you raise it." : "."));
        boolean guess = false;
        for (Models.Spent s : bill) {
            guess |= !s.known();
            note(s.how() + (s.known() ? "" : ", price not known"), s.name() + ", " + Prices.dollars(s.cost()));
        }
        head("At most, each month");
        int now = Models.limit(this);
        for (int l : Models.LIMITS) choice(l == 0 ? "No limit" : "$" + l, l == 0 ? "She keeps count, but never stops" : null, l == now, () -> {
            Models.limit(this, l);
            draw();
        });
        say("She mentions it once at 80%. At the limit, " + (Models.home(this) != null ? Models.home(this).name() + " at home answers instead" : "the phone's own small model answers instead") + ". What runs at home is free and never counts.");
        say("These are estimates, from the price lists of " + Prices.AS_OF.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.US)) + (guess ? ". A model whose price she doesn't know counts as an expensive one" : "") + ". Only what you ask on this phone counts, not what Hermes does for others. The question that reaches the limit is still answered. For a hard stop, set a limit with the company too.");
    }

    // ------------------------------------------------------------------ what is kept

    private void privacy() {
        head("Your history");
        row(R.drawable.ui_history, "See your history", "By day, with search", null, false, () -> startActivity(new Intent(this, HistoryActivity.class)));
        head("Keep conversations for");
        int now = History.days(this);
        for (int n : History.DAYS) choice(n == 0 ? "Off" : n < 0 ? "Until I delete them" : n + " days", n == 0 ? "Nothing is kept, and what is there now goes" : null, n == now, () -> {
            if (n == now) return;
            Runnable set = () -> History.days(this, n);
            if (n == 0 || n > 0 && (now < 0 || n < now)) sure(n == 0 ? "Turn history off?" : "Keep only " + n + " days?", "What is older is deleted now" + (Hermes.ready(this) ? ", here and at home" : "") + ". It can't be brought back.", n == 0 ? "Turn off" : "Keep " + n + " days", set);
            else {
                set.run();
                draw();
            }
        });
        say("Encrypted, and only on this phone. Never the words of texts or emails, login codes, phone numbers or street addresses: for those there is one line, like “Looked at texts from Sam”.");
        if (Hermes.ready(this)) {
            int owed = History.owed(this);
            say(History.agreed(this) ? now < 0 ? "Hermes keeps its copies at home until you delete them here." : "Hermes deletes its copies at home after " + (now == 0 ? "a day." : "the same " + now + " days.")
                    : "Hermes keeps its own copies at home, and hasn't confirmed yet that it will delete them after the same time.");
            if (owed > 0) row(R.drawable.ui_warn, owed == 1 ? "1 conversation is still waiting to be deleted at home" : owed + " conversations are still waiting to be deleted at home", "It happens by itself once Hermes can be reached", "Try now", true, () -> {
                History.pay(this, true);
                list.postDelayed(() -> {
                    if (!isDestroyed()) draw();
                }, 3000);
            });
        }
        head("Private chat");
        boolean hidden = History.hidden();
        flip("Private chat", hidden ? "On now. It ends ten minutes after your last question" : "Nothing is kept on this phone, and Hermes is asked to delete its copy when it ends", hidden, () -> {
            History.hide(this, !hidden);
            draw();
        });
        say("The model still sees what you ask. A text you send, an event or a timer stays where it belongs.");
        head("What else there is");
        row(R.drawable.ui_brain, name(MEMORY), "People, choices and notes", null, false, () -> startActivity(page(this, MEMORY)));
        row(R.drawable.ui_list, name(SENT), "Your words, as they left this phone", null, false, () -> startActivity(page(this, SENT)));
        row(R.drawable.ui_warn, "Delete everything", "The history, what went out, and what she got wrong", null, false, () -> sure("Delete everything?", "Your history, the list of what went out and the list of what she got wrong. Hermes deletes its copies of these conversations too. What I remember stays.", "Delete everything", () -> History.everything(this, () -> {
            if (!isDestroyed()) draw();
        })));
    }

    private void memory() {
        boolean on = Memory.learns(this);
        List<String> notes = Memory.notes(this);
        head("Notes");
        if (notes.isEmpty()) say("Nothing yet. Say “remember that the spare key is with Dana”.");
        for (int n = notes.size() - 1; n >= 0; n--) {
            String s = notes.get(n);
            row(R.drawable.ui_text, s, null, null, false, () -> note(s));
        }
        flip("Save new notes", "Only when you ask her to remember something", on, () -> {
            Memory.learns(this, !on);
            draw();
        });
        head("People");
        java.util.Map<String, String> people = Memory.people(this);
        if (people.isEmpty()) say("Nobody yet. Say “Jessica is my sister”.");
        people.forEach((who, name) -> row(R.drawable.ui_phone, "My " + who, name, null, false, () -> sure("Forget that " + name + " is your " + who + "?", "To change it, just tell her who it is.", "Forget", () -> getSharedPreferences("people", 0).edit().remove(who).apply())));
        head("Your choices");
        android.content.SharedPreferences cal = getSharedPreferences("calendar", 0), apps = getSharedPreferences("apps", 0);
        String book = null, music = apps.getString("music", null);
        if (Cal.allowed(this)) for (Cal.Book b : Cal.books(this)) if (b.id() == cal.getLong("book", -1)) book = b.name();
        if (book == null && music == null) say("When she has to ask which calendar or music app to use, she remembers your answer here.");
        if (book != null) row(R.drawable.ui_calendar, "New events go in", book, null, false, () -> sure("Forget this choice?", "She asks again next time.", "Forget", () -> cal.edit().remove("book").apply()));
        if (music != null) row(R.drawable.ui_wave, "Music plays in", music, null, false, () -> sure("Forget this choice?", "She asks again next time.", "Forget", () -> apps.edit().remove("music").apply()));
        say("All of this is only on this phone. When a question to Hermes or a cloud model is about one of these notes or people, that line goes along with it, and you can see it under What went to Hermes or the cloud. She writes nothing down by herself.");
    }

    private void note(String was) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setText(was);
        e.setSelection(was.length());
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(300)});
        android.widget.FrameLayout in = new android.widget.FrameLayout(this);
        in.setPadding(dp(20), dp(8), dp(20), 0);
        in.addView(e);
        new AlertDialog.Builder(this).setTitle("Change this note").setView(in).setPositiveButton("Save", (d, w) -> {
            String s = e.getText().toString();
            if (house.owl.nyx.brain.Keep.secret(s)) android.widget.Toast.makeText(this, "She doesn't keep codes, numbers or addresses.", android.widget.Toast.LENGTH_LONG).show();
            else Memory.change(this, was, s);
            draw();
        }).setNeutralButton("Delete", (d, w) -> {
            Memory.change(this, was, null);
            draw();
        }).setNegativeButton("Cancel", null).show();
    }

    private void sure(String title, String s, String yes, Runnable r) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(s).setPositiveButton(yes, (d, w) -> {
            r.run();
            draw();
        }).setNegativeButton("Cancel", null).show();
    }
}
