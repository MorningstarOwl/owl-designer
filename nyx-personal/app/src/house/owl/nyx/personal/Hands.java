package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.view.KeyEvent;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Consumer;

import house.owl.nyx.brain.AlarmWords;
import house.owl.nyx.brain.CloudWords;
import house.owl.nyx.brain.HermesWords;
import house.owl.nyx.brain.HouseWords;
import house.owl.nyx.brain.Keep;
import house.owl.nyx.brain.MemoryWords;
import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.PhoneRules;
import house.owl.nyx.brain.Prices;
import house.owl.nyx.brain.Say;
import house.owl.nyx.brain.Style;

/**
 * Does what was asked, within the proposal's safety rules: harmless things at once, a call or directions after three
 * seconds with a Cancel button, a text or a change to your calendar only from your tap. With the phone locked: timers, alarms, media, the light,
 * the time and calls to favourites; everything else asks you to unlock first.
 * In the car (Driver) nothing can be tapped: there she goes by the driving list, and a text goes on a spoken "send it".
 */
final class Hands {
    /** `screen`: it only shows something, so there is no use for it in the car. */
    record Choice(String label, Runnable then, boolean screen) {
        Choice(String label, Runnable then) {
            this(label, then, false);
        }
    }

    /** A card said out loud, for the car. `change`: say it again, or null. `later`: keeps it for when you're parked, or null. */
    record Aloud(String line, Runnable change, Runnable later) {
    }

    /** What the panel offers. */
    interface Ui {
        /** Shown and spoken; the panel goes away a little later. */
        void say(String line);

        /** Shown and spoken, with buttons, until one is tapped. */
        void ask(String line, List<Choice> choices);

        /** Shown and spoken, then on to what comes next, unless you asked something else or put her away. */
        void part(String line, Runnable then);

        /** The same once something is done or read: what you could do next, or "Done". */
        void after(String line, List<Choice> choices);

        /** Shows `shown` with buttons, says `spoken`, then listens: the buttons stay if nothing is said. `credit`: where it came from, in small print. */
        void offer(String shown, String spoken, String credit, List<Choice> choices, Consumer<String> answer);

        /** Shown and spoken with its small print; stays a little longer than `say`. */
        void tell(String line, String credit);

        /** The pages the next answer rests on, and what Google wants shown with them (or null). Come before `tell` or `offer`. */
        default void sources(List<house.owl.nyx.brain.CloudWords.Source> pages, String suggestions) {
        }

        /** Changes the line while still waiting. */
        void working(String line);

        /** Working on it. `waiting` with what this returned says whether you still want that answer: not after another request, or when the panel is gone. */
        int wait(String line);

        boolean waiting(int ticket);

        /** Shows what is about to happen for three seconds with a Cancel button, then does it. */
        void soon(String line, String detail, Runnable then);

        /** Asks, then hands over the next thing that is said. */
        void listenFor(String question, Consumer<String> answer);

        /** The whole thing on a card, with a button that says `yes`; `then` runs only from a tap on it, or in the car from a clear yes to `aloud`. */
        void review(String title, String detail, String yes, Aloud aloud, Runnable then);

        /** One that takes your eyes: never in the car. */
        default void review(String title, String detail, String yes, Runnable then) {
            review(title, detail, yes, null, then);
        }

        /** Opens something else and puts the panel away; her voice finishes. */
        void open(Intent i, String line);

        /** Puts the panel away without a word. */
        void quiet();

        /** Asks for your fingerprint or PIN, then does the same request again. */
        void unlock(String heard);

        /** Android's own question for a permission, then the same request again. */
        void allow(String heard, String[] permissions);

        /** She isn't sure what was meant: the on-device model's turn. With `hermes`, it only looks for something to do; plain talk goes to Hermes. */
        void think(String heard, boolean hermes);
    }

    private static final Random random = new Random();

    private final Context c;
    private final Noter ui;
    private final Folks folks;
    private final Around around;
    private final Mail mail;

    /** In the car she goes by a list of its own, whether the phone is locked or not. */
    private final boolean car;

    Hands(Context c, Ui ui) {
        this(c, ui, false);
    }

    Hands(Context c, Ui ui, boolean car) {
        this.c = c;
        this.ui = new Noter(c, ui);
        this.car = car;
        folks = new Folks(c, this.ui, car);
        around = new Around(c, this.ui, this, folks);
        mail = new Mail(c, this.ui, folks);
    }

    void run(String heard) {
        ui.begin("mail", "draft", null, heard);
        if (!car && !locked() && mail.draft(heard)) return;
        ui.begin("hermes", null, null, heard);
        Move mine = PhoneRules.parse(heard).tool.equals("learn") ? null : MemoryWords.parse(heard);
        // in the car "private" is about your texts (CarWords), and there is no page to look at
        if (mine != null && (!car || "add".equals(mine.str("action")))) {
            run(mine, heard);
            return;
        }
        Move model = HermesWords.model(heard);
        if (model != null) {
            run(model, heard);
            return;
        }
        String house = HermesWords.house(heard);
        if (house != null) {
            Journal.put(c, "asked", "tool", house, "by", "rule", "locked", locked());
            Mistakes.last(heard, house);
            if (house.equals("lock")) ui.begin("door", null, null, heard);
            if (car) ui.unlock(heard);
            else if (house.equals("house") && direct(heard)) return;
            else if (!Hermes.ready(c)) no(house.equals("lock") ? "lock" : House.usable(c) ? "thing" : "home");
            else if (house.equals("lock")) door(heard);
            else hermes(heard);                      // which asks for your PIN first when the phone is locked
            return;
        }
        // by a name you gave it: "turn on the coffee maker". The phone's own things come first
        if (!car && House.usable(c) && PhoneRules.parse(heard).tool.matches("chat|not_yet") && direct(heard)) {
            Mistakes.last(heard, "house");
            return;
        }
        if (Models.ready(c) && HermesWords.first(heard)) {
            Journal.put(c, "asked", "tool", "hermes", "by", "rule", "locked", locked());
            Mistakes.last(heard, "hermes");
            hermes(heard);
            return;
        }
        Move place = Around.about(heard, false);
        run(place != null ? place : PhoneRules.parse(heard), heard);
    }

    /** You were asked what to look for, so whatever you say is a place, unless it is directions or one of those she just found. */
    void find(String heard) {
        Move m = Around.about(heard, false);
        if (m == null) m = PhoneRules.parse(heard);
        if (!m.tool.matches("find|place|navigate|stop")) m = PhoneRules.parse("find " + heard);
        if (!m.tool.matches("find|place|navigate|stop")) m = new Move("find").arg("what", heard);
        run(m, heard);
    }

    void run(Move m, String heard) {
        boolean locked = locked();
        Journal.put(c, "asked", "tool", m.tool, "action", m.str("action"), "by", m.by, "locked", locked);
        ui.begin(m.tool, m.str("action"), m.str("who") != null ? m.str("who") : m.str("from"), heard);
        if (car ? !(Car.yours(c) ? driving(m) : fineWhileLocked(m)) : locked && !fineWhileLocked(m)) {
            ui.unlock(heard);                        // and then she is asked again
            return;
        }
        if (!m.tool.equals("wrong") && !m.tool.equals("stop")) {
            Mistakes.last(heard, m.tool);
        }
        try {
            switch (m.tool) {
                case "stop" -> ui.quiet();
                case "time" -> ui.say(time(Boolean.TRUE.equals(m.args.get("date"))));
                case "battery" -> ui.say(battery());
                case "timer" -> timer(m);
                case "alarm" -> alarm(m);
                case "flashlight" -> flashlight(Boolean.TRUE.equals(m.args.get("on")));
                case "volume" -> volume(m);
                case "media" -> media(m.str("action"));
                case "play" -> play(m.str("what"), m.str("app"));
                case "open" -> open(m, heard);
                case "call" -> call(m, locked);
                case "find" -> around.find(m, heard);
                case "place" -> around.run(m);
                case "navigate" -> navigate(m.str("where"), m.str("mode"));
                case "calendar" -> new Day(c, ui).run(m, heard);
                case "read_messages" -> {
                    if (!"seen".equals(m.str("action"))) folks.read(m);
                    // "mark it as read" is about what she read to you last
                    else if (Mail.lastRead() > Folks.lastRead() && !PhoneRules.plain(heard).matches(".*\\b(?:text|message)s?\\b.*")) ui.say(notYet("mail_change"));
                    else folks.seen();
                }
                case "text" -> folks.text(m.str("who"), m.str("body"));
                case "reply" -> {
                    // "reply" is to whatever she read to you last, a text or an email
                    if (m.str("who") == null && Mail.lastRead() > Folks.lastRead()) mail.run(new Move("mail").arg("action", "reply").arg("body", m.str("body")));
                    else folks.reply(m.str("who"), m.str("body"));
                }
                case "mail" -> mail.run(m);
                case "rundown" -> rundown(m, heard);
                case "wrong" -> ui.say(Mistakes.keep(c) ? "Sorry about that. I wrote it down on this phone, in my settings." : "I don't remember what I last did, so I can't note it down.");
                case "look" -> look(m.str("which"));
                case "style" -> style(m);
                case "callme" -> callme(m);
                case "settings" -> ui.open(SettingsActivity.open(c, m.str("page")).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), "Here are " + SettingsActivity.name(m.str("page")).replaceFirst("^(?!my )", "the ") + ".");
                case "kiosk" -> kiosk(Boolean.TRUE.equals(m.args.get("on")), locked, heard);
                case "wake" -> wake(m.str("mode"), heard);
                case "contact" -> folks.contact(m.str("who"), m.str("what"));
                case "learn" -> {
                    // "my sister is wonderful" isn't a name
                    if (People.find(c, m.str("who")).isEmpty()) chat(heard, locked);
                    else folks.learn(m.str("relation"), m.str("who"), null);
                }
                case "private" -> secret(Boolean.TRUE.equals(m.args.get("on")));
                case "history" -> ui.open(new Intent(c, HistoryActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), "Here's what we talked about.");
                case "memory" -> memory(m);
                case "model" -> model(m.str("which"));
                case "not_yet" -> {
                    String what = m.str("what");
                    if ("home".equals(what) ? Hermes.ready(c) : Models.ready(c) && ("web".equals(what) || "weather".equals(what))) {
                        if (car && "home".equals(what)) ui.unlock(heard);
                        else if (locked && !car) ui.unlock(heard);
                        else hermes(heard, "home".equals(what), null);
                    } else no("home".equals(what) && House.usable(c) ? "thing" : what);
                }
                default -> chat(heard, locked);
            }
        } catch (RuntimeException e) {
            Journal.put(c, "failed", "tool", m.tool, "error", e.getClass().getSimpleName());
            ui.say("Hm, the phone wouldn't let me do that.");
        }
    }

    /** The bedside clock. It shows nothing of yours, so a locked phone may have it too. */
    private void kiosk(boolean on, boolean locked, String heard) {
        if (car) ui.say("Not while you're driving. That one is for your nightstand.");
        else if (!on) {
            boolean was = KioskActivity.showing();
            KioskActivity.close();
            ui.say(was ? "Okay, the clock is gone." : "The clock isn't on.");
        } else if (Kiosk.chosen(c)) ui.open(Kiosk.intent(c), "Here's your clock.");
        else if (locked) ui.unlock(heard);
        else ui.open(Kiosk.intent(c).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), "One question first.");
    }

    /** What she does in the car: useful on the road, and nothing that opens the house, your email or your cards. */
    private static boolean driving(Move m) {
        return fineWhileLocked(m) || switch (m.tool) {
            case "find", "place", "navigate", "read_messages", "text", "reply", "play", "memory" -> true;
            default -> false;
        };
    }

    private boolean locked() {
        return c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private static boolean fineWhileLocked(Move m) {
        return switch (m.tool) {
            case "stop", "time", "battery", "timer", "flashlight", "volume", "media", "call", "chat", "not_yet", "wrong", "look", "kiosk" -> true;
            // anyone may make her stop listening; starting is for you
            case "wake" -> WakeService.OFF.equals(m.str("mode"));
            // the list of alarms opens the clock, which the lock screen would hide anyway
            case "alarm" -> !"list".equals(m.str("action"));
            default -> false;
        };
    }

    /** She can't, and says so; when something you could connect would help, there is a button for it. */
    private void no(String what) {
        String line = notYet(what);
        Intent go = car || what == null ? null : switch (what) {
            case "home" -> House.ready(c) || !Hermes.ready(c) ? HouseActivity.page(c, null) : null;
            case "weather", "web" -> StartActivity.page(c, StartActivity.BRAIN);
            default -> null;
        };
        if (go == null) ui.say(line);
        else ui.ask(line, List.of(new Choice(what.equals("home") ? "Connect Home Assistant" : "Choose my brain", () -> ui.open(go, null), true)));
    }

    private static String notYet(String what) {
        return switch (what == null ? "" : what) {
            case "email" -> "I didn't get that. I can check your email, read one, or write one.";
            case "mail_change" -> "I can read and write email, but I can't delete, move or forward it. That one's for you, in Gmail.";
            case "text_change" -> "Only your messages app can change or delete texts. I can read them, or stop counting them as new: say, mark my texts as read.";
            case "messages" -> "I can read your texts, or send one if you say text, and a name.";
            case "home" -> "I can't reach the house until you connect me to it. That's in the Nyx app: Settings, Setup and connections.";
            case "thing" -> "I can't do that one by myself. I can switch, dim or check the things you chose for me, one request at a time.";
            case "lock" -> "Locks go through Hermes, and that isn't connected.";
            case "weather", "web" -> "I can't look things up until you connect me to Hermes, or give me a key for Claude, ChatGPT or Gemini, in the Nyx app.";
            default -> "I can't do that one yet.";
        };
    }

    /** What the small model on the phone answered. */
    void chatted(String heard, String line) {
        ui.begin("chat", null, null, heard);
        ui.say(line);
    }

    /** From here on nothing is kept; the end of it is a tap in the app, or your word. */
    private void secret(boolean on) {
        if (on == History.hidden()) {
            ui.say(on ? "This is already a private chat." : "This isn't a private chat.");
            return;
        }
        History.hide(c, on);
        ui.say(on ? "Private chat is on. I won't keep any of it. Say “end private chat” when you're done." : History.owed(c) > 0 ? "Private chat is over. Your phone kept nothing, and I'm asking Hermes to delete its copy." : "Private chat is over, and nothing was kept.");
    }

    /** Your notes: only what you ask her to keep, and only while the phone is unlocked. */
    private void memory(Move m) {
        String what = m.str("what");
        List<String> all = Memory.notes(c);
        switch (m.str("action")) {
            case "add" -> {
                if (!Memory.learns(c)) ui.say("Saving new notes is off, in my settings, under What I remember.");
                else if (Keep.secret(what)) ui.say("That has a code, a number or an address in it, and I don't keep those. A password app or your contacts is the safer place.");
                else if (Memory.add(c, what)) ui.say("Okay, I'll remember that: " + what + ".");
                else ui.say("I couldn't keep that one. Have a look at What I remember, in my settings.");
            }
            case "forget" -> {
                List<String> fit = MemoryWords.fit(what, all);
                if (fit.isEmpty()) ui.say("I have no note about that.");
                else {
                    List<Choice> which = new java.util.ArrayList<>();
                    for (String s : fit) which.add(new Choice(s, () -> {
                        Memory.change(c, s, null);
                        Hermes.forget();
                        ui.say("Okay, forgotten.");
                    }));
                    ui.ask(fit.size() == 1 ? "Forget this one?" : "Which one should I forget?", which);
                }
            }
            case "recall" -> {
                List<String> fit = MemoryWords.fit(what, all);
                if (!fit.isEmpty()) ui.say("You asked me to remember: " + String.join(". ", fit) + ".");
                else ui.say("I have no note about that.");
            }
            default -> ui.open(OptionsActivity.page(c, OptionsActivity.MEMORY), all.isEmpty() ? "No notes yet. Say “remember that”, and what." : "Here's what I remember.");
        }
    }

    private void look(String which) {
        String now = Face.look(c), next = which != null ? which : now.equals(Face.GOTH) ? Face.NYX : Face.GOTH;
        if (next.equals(now)) {
            ui.say(Style.wearing(Manner.now(c)));
            return;
        }
        Face.look(c, next);
        ui.say(Style.look(Manner.now(c), next.equals(Face.GOTH)));
    }

    /** "Be sweet today" goes until midnight, "always be sweet" is the setting. */
    private void style(Move m) {
        String set = m.str("set");
        if (set == null) Manner.today(c, null);
        else if (Boolean.TRUE.equals(m.args.get("always"))) Manner.always(c, set);
        else Manner.today(c, set.equals(Manner.always(c)) ? null : set);
        Hermes.forget();                    // or she would go on in the tone of what she said before
        boolean flirty = Manner.now(c).flirty(), today = Manner.today(c) != null;
        ui.say(set == null ? flirty ? "Back to my usual self. Missed the teasing?" : "Back to my usual self." : (flirty ? "Mm, I can do that." : "Of course. Sweet it is") + (today ? flirty ? " Until midnight, that is." : ", until midnight." : flirty ? "" : "."));
    }

    private void callme(Move m) {
        String name = m.str("name"), drop = m.str("drop");
        if (name != null) {
            Manner.write(c, "name", name, Style.NAME);
            ui.say("Okay, " + Manner.now(c).name() + " it is.");
        } else if (drop.equals("*")) {
            for (String s : Style.PETS) Manner.pet(c, s, false);
            ui.say("Okay, no more pet names.");
        } else {
            if (drop.equalsIgnoreCase(Manner.now(c).name())) Manner.write(c, "name", null, Style.NAME);
            Manner.pet(c, drop, false);
            Manner.no(c, drop);
            ui.say("Okay, I won't call you that again.");
        }
        Hermes.forget();
    }

    /** "Listen for your name". Only while the battery allows it: that is the deal until its cost is measured. */
    private void wake(String mode, String heard) {
        if (WakeService.OFF.equals(mode)) {
            WakeService.set(c, WakeService.OFF);
            ui.say("Okay, I've stopped listening for my name. The side button still works.");
            return;
        }
        String now = WakeService.mode(c), next = "always".equals(mode) ? WakeService.OUT : mode != null ? mode : now.equals(WakeService.OFF) ? WakeService.CHARGING : now;
        WakeService.set(c, next);
        ui.say(("always".equals(mode) ? "Not all day yet, because of your battery. " : "") + "I'll listen for Hey Nyx while the phone is charging"
                + (next.equals(WakeService.OUT) ? ", or when a car or headset is connected." : "."));
    }

    private void rundown(Move m, String heard) {
        switch (m.str("action")) {
            case "off" -> {
                Rundown.set(c, null);
                ui.say("Okay, no more rundown notifications. You can still ask me for it.");
            }
            case "set" -> {
                if (m.str("time") == null) {
                    ui.listenFor("What time?", a -> run("set my morning rundown for " + a.replaceFirst("(?i)^(?:at|for) ", "")));
                    return;
                }
                if (!Rundown.allowed(c)) {
                    ui.allow(heard, new String[]{Manifest.permission.POST_NOTIFICATIONS});
                    return;
                }
                LocalTime t = LocalTime.parse(m.str("time"));
                Rundown.set(c, t);
                ui.say("Okay. Around " + Say.clock(t) + " every day I'll leave you a quiet notification. Tap it and I'll read you the rundown.");
            }
            default -> {
                // "good morning" at three in the afternoon is just being nice
                if (m.args.get("hello") != null && LocalTime.now().getHour() >= 12) chat(heard, false);
                else Rundown.give(c, ui, mail, m.args.get("hello") != null);
            }
        }
    }

    // ------------------------------------------------------------------ the house, straight from the phone

    /** True when this was for one of the things you chose, and she sees to it. Only ever from your own words, by rule: no model, and nothing Hermes wrote. */
    private boolean direct(String heard) {
        if (!House.usable(c)) return false;
        HouseWords.Plan p = HouseWords.plan(heard, House.things(c));
        if (p == null) return false;
        Journal.put(c, "asked", "tool", "house direct", "by", "rule", "locked", locked());
        ui.begin("house", null, null, heard);
        if (locked()) ui.unlock(heard);
        else if (!House.may(c)) ui.say("Give the phone a PIN or a fingerprint first. Without one I'd do this for anybody.");
        else if (p.rooms().isEmpty()) house(p, heard);
        else {
            List<Choice> which = new java.util.ArrayList<>();
            if (p.rooms().size() <= 5) for (String r : p.rooms()) which.add(new Choice(r, () -> house(p.in(r), null)));
            which.add(new Choice("All of them", () -> house(p.in(null), null)));
            ui.offer("Which room?", "Which room?", null, which, said -> {
                String s = PhoneRules.plain(said);
                for (String r : p.rooms()) if (s.contains(r.toLowerCase(Locale.US))) {
                    house(p.in(r), null);
                    return;
                }
                if (s.matches("(?:all|both|every)\\b.*")) house(p.in(null), null);
                else if (s.matches("(?:no|nope|never ?mind|cancel|none)\\b.*")) ui.quiet();
                else run(said);
            });
        }
        return true;
    }

    /** `heard`: what Hermes may try instead when Home Assistant wasn't reached, or null. */
    private void house(HouseWords.Plan p, String heard) {
        hangUp();
        int ticket = ui.wait(p.looks() ? "Having a look…" : "One moment…");
        House.run(c, p, s -> {
            if (ui.waiting(ticket)) ui.say(s);
        }, bad -> {
            if (!ui.waiting(ticket)) return;
            // nothing was sent, so nothing happens twice
            if (!bad.sent && heard != null && Hermes.ready(c) && !bad.why.equals("locked")) hermes(heard, true, null);
            else ui.say(House.why(bad));
        });
    }

    // ------------------------------------------------------------------ Hermes

    private Hermes.Call call;

    /** Talk, or a question no rule knows. Locked, only the phone's own model answers: nothing goes out without you. */
    private void chat(String heard, boolean locked) {
        if (car) locked = !Car.yours(c);
        if (!Models.ready(c)) ui.think(heard, false);
        else if (locked) {
            if (HermesWords.direct(heard)) ui.unlock(heard);
            else ui.think(heard, false);
        } else if (HermesWords.direct(heard) || Hermes.talking() || Style.grave(heard)) hermes(heard);
        else ui.think(heard, true);
    }

    /** Hangs up on Hermes: the panel is gone, or something else was asked. */
    void hangUp() {
        if (call != null) call.stop();
        call = null;
    }

    /** Only ever from your own words, never from an answer of Hermes. Looking needs the phone unlocked; a change needs your finger too. */
    private void door(String heard) {
        String what = HermesWords.door(heard);
        if (what.equals("other")) {
            ui.say("Only the front door has a lock I can reach.");
            return;
        }
        if (locked()) {
            ui.unlock(heard);
            return;
        }
        if (!what.equals("state")) {
            if (!Door.there()) ui.say("Set that up first, in the Nyx app: Settings, Setup and connections, Front door.");
            else ui.open(DoorActivity.intent(c, what), null);
            return;
        }
        hangUp();
        int ticket = ui.wait("Checking the front door…");
        Door.state(c, s -> {
            if (ui.waiting(ticket)) ui.say(s);
        });
    }

    void hermes(String heard) {
        hermes(heard, HermesWords.house(heard) != null, null);
    }

    /** `house`: something only Hermes can reach. `other`: this model, just this once, because you tapped it; else the one you picked. */
    private void hermes(String heard, boolean house, Models.Model other) {
        if (car ? !Car.yours(c) : locked()) {
            ui.unlock(heard);
            return;
        }
        if (house && !Hermes.ready(c)) {
            no(House.usable(c) ? "thing" : "home");
            return;
        }
        Models.Model m = other != null ? other : house ? Models.hermes(c) : Models.now(c);
        if (m.where().equals("cloud") && Models.over(c)) {
            Models.Model home = Models.home(c);
            if (home != null) m = home;
            else if (!house && Mind.get(c).there()) {
                ui.think(heard, false);
                return;
            } else {
                ui.say("This month's $" + Models.limit(c) + " for cloud models is used up. You can raise it in my settings, under Model.");
                return;
            }
        }
        hangUp();
        int ticket = ui.wait(pick("Let me think…", "Thinking…", "Mm, one moment…"));
        call = Hermes.ask(c, heard, car, m, new Hermes.Listener() {
            @Override
            public void doing(String tool) {
                if (ui.waiting(ticket)) ui.working(switch (tool) {
                    case "searx_search" -> "Looking it up…";
                    case "read_webpage" -> "Reading a page about it…";
                    case "get_weather" -> "Checking the weather…";
                    case "memory" -> "Making a note…";
                    default -> tool.startsWith("ha_") ? "Asking the house…" : "Working on it…";
                });
            }

            @Override
            public void got(Hermes.Answer a) {
                call = null;
                if (!ui.waiting(ticket)) return;
                if (a.error() != null) {
                    String who = a.model().own() == null ? null : CloudWords.name(a.model().own()), line = who != null ? switch (a.error()) {
                        case "key" -> who + " didn't take your key. Have a look in the Nyx app: Settings, Setup and connections.";
                        case "money" -> "Your " + CloudWords.company(a.model().own()) + " account has nothing left to spend, so " + who + " won't answer.";
                        case "busy" -> who + " is too busy right now. Try again in a minute.";
                        case "slow" -> a.model().name() + " is taking too long. Ask me again, or pick a faster model.";
                        case "offline" -> "I can't reach " + who + " right now. Everything on the phone still works.";
                        case "refused" -> who + " didn't want to answer that one.";
                        default -> a.model().name() + " didn't give me an answer. Try again, or pick another model.";
                    } : switch (a.error()) {
                        case "address" -> "Hermes isn't at the address I have. Have a look in the Nyx app: Settings, Setup and connections.";
                        case "key" -> "Hermes wouldn't let me in. Have a look in the Nyx app: Settings, Setup and connections.";
                        case "slow" -> a.model().name() + " is taking too long. Ask me again, or pick a faster model.";
                        case "offline" -> "I can't reach Hermes right now, so that one has to wait. Everything on the phone still works.";
                        default -> a.model().name() + " didn't give me an answer. Try again, or pick another model.";
                    };
                    Models.Model next = house || car ? null : instead(a.model());
                    if (next == null) ui.say(line);
                    else ui.ask(line, List.of(new Choice("Ask " + next.name() + " " + next.place(), () -> hermes(heard, false, next))));
                    return;
                }
                answered(a);
            }
        });
    }

    /** Another way to ask when one is down: only ever offered, for it may lead from your house to the cloud. */
    private Models.Model instead(Models.Model failed) {
        if (failed.own() != null && Models.home(c) != null) return Models.home(c);
        if (Models.over(c)) return null;
        for (Models.Model m : Models.all(c)) if (m.first() && m.own() != null && !m.provider().equals(failed.provider())) return m;
        return null;
    }

    private void answered(Hermes.Answer a) {
        String text = a.reply().text(), credit = a.model().name() + " · " + a.model().place();
        Move next = HermesWords.handed(a.reply().action());
        if (text.isEmpty()) text = "Shall I?";
        ui.from(a);
        ui.sources(a.sources(), a.suggestions());
        if (next == null && !CloudWords.spoken(text).endsWith("?")) {
            String more = a.model().where().equals("cloud") ? Models.remark(c) : null;
            ui.tell(more == null ? text : text + "\n\n" + more, credit);
            return;
        }
        // whatever Hermes hands over happens only from your tap or your yes, and a text still gets its own card
        String action = a.reply().action();
        List<Choice> list = next == null ? List.of() : List.of(new Choice(action.substring(0, 1).toUpperCase(Locale.US) + action.substring(1), () -> handed(next, action)));
        ui.offer(text, text, credit, list, said -> {
            if (next != null && HermesWords.yes(said)) handed(next, action);
            else if (said.strip().matches("(?i)(?:no|nope|nah|not now)[.!]?")) ui.quiet();
            else run(said);
        });
    }

    private void handed(Move m, String action) {
        m.by = "hermes";
        run(m, action);
    }

    private void model(String which) {
        if ("spend".equals(which)) {
            int l = Models.limit(c);
            ui.say(Models.spent(c) == 0 ? "Nothing on cloud models this month." : "About " + Prices.dollars(Models.spent(c)) + " on cloud models this month" + (l > 0 ? ", of the $" + l + " you allow." : "."));
            return;
        }
        if (!Hermes.ready(c) && Models.all(c).isEmpty()) {
            ui.say("Connect me to Hermes in the Nyx app first, or give me a key for Claude, ChatGPT or Gemini. Then you can pick.");
            return;
        }
        Models.Model m = which == null ? null : Models.called(c, which);
        if (m != null) {
            pick(m);
            return;
        }
        List<Choice> list = new ArrayList<>();
        for (Models.Model x : Models.all(c)) if (x.first() && list.size() < 6) list.add(new Choice(x.name() + " · " + x.place(), () -> pick(x)));
        list.add(new Choice("All models", () -> ui.open(new Intent(c, ModelsActivity.class), null)));
        ui.ask(which == null ? "I'm thinking with " + Models.now(c).name() + "." : "I don't have that one. Pick one of these?", list);
    }

    private void pick(Models.Model m) {
        Models.pick(c, m);
        Hermes.forget();
        ui.say("Okay, " + m.name() + (m.home() ? ", on your home computer." : ", " + m.place() + ".") + (m.note() != null ? " Careful: " + m.note() + "." : "")
                + (m.where().equals("cloud") && Models.over(c) ? " But this month's $" + Models.limit(c) + " is used up, so " + (Models.home(c) != null ? Models.home(c).name() + " at home" : "the phone's own small model") + " answers until you raise it." : ""));
    }

    private static String pick(String... lines) {
        return lines[random.nextInt(lines.length)];
    }

    // ------------------------------------------------------------------ the time, the battery

    private String time(boolean date) {
        if (!date) {
            // a pet name only if you like them, and only one you chose
            Style.Choice how = Manner.now(c);
            return (how.flirty() && !how.pets().isEmpty() ? pick("It's %s.", "It's %s, " + pick(how.pets().toArray(String[]::new)) + ".", "Right now? %s.", "It's %s.") : pick("It's %s.", "It's %s right now.")).formatted(Say.clock(LocalTime.now()));
        }
        return "It's " + LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)) + ".";
    }

    private String battery() {
        BatteryManager b = c.getSystemService(BatteryManager.class);
        int pct = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        String s = "You're at " + pct + " percent" + (b.isCharging() ? ", and charging." : ".");
        return pct <= 20 && !b.isCharging() ? s + " Find me a charger, would you?" : s;
    }

    // ------------------------------------------------------------------ the Samsung clock

    private void timer(Move m) {
        switch (m.str("action")) {
            case "set" -> {
                int secs = (Integer) m.args.get("seconds");
                if (secs < 1 || secs > 86_400) {
                    ui.say("The clock takes timers up to a day long.");
                    return;
                }
                String label = m.str("label");
                Intent i = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                if (label != null) i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
                String len = Say.length(secs);
                if (clock(i)) {
                    Today.timer(c, secs, label);
                    ui.say(label != null ? "Okay, " + len + " for " + label + "." : pick("Okay, %s on the clock.", "Timer set for %s.", "%s, starting now.").formatted(len));
                }
            }
            case "need_time" -> ui.listenFor("For how long?", a -> run("set a timer for " + a));
            // Android has no request for changing a timer that is running
            default -> show(AlarmClock.ACTION_SHOW_TIMERS, "Here are your timers.");
        }
    }

    private void alarm(Move m) {
        String action = m.str("action"), time = m.str("time");
        switch (action) {
            case "set" -> setAlarm(m);
            case "need_time" -> ui.listenFor("What time?", a -> run("set an alarm for " + a));
            case "snooze" -> {
                if (clock(new Intent(AlarmClock.ACTION_SNOOZE_ALARM))) ui.say(Style.snooze(Manner.now(c)));
            }
            case "list" -> {
                AlarmManager.AlarmClockInfo next = c.getSystemService(AlarmManager.class).getNextAlarmClock();
                String line = next == null ? "You have no alarms coming up."
                        : "Your next alarm is " + Say.when(LocalDateTime.ofInstant(Instant.ofEpochMilli(next.getTriggerTime()), ZoneId.systemDefault())) + ".";
                ui.ask(line, List.of(new Choice("Show my alarms", () -> show(AlarmClock.ACTION_SHOW_ALARMS, null), true)));
            }
            // dismissing opens the clock anyway (Phase 0, question 4), and there is no request that changes an alarm
            default -> show(AlarmClock.ACTION_SHOW_ALARMS, time == null ? "Here are your alarms. You can switch it off there."
                    : "Here are your alarms. The " + Say.clock(LocalTime.parse(time)) + " one is yours to change.");
        }
    }

    private void setAlarm(Move m) {
        LocalDateTime now = LocalDateTime.now(), at;
        if (m.args.get("seconds") instanceof Integer secs) {
            if (secs >= 86_400) {
                ui.say("I can only set that up to a day ahead.");
                return;
            }
            at = now.plusSeconds(secs + 59).withSecond(0).withNano(0);
        } else {
            LocalTime t = LocalTime.parse(m.str("time"));
            at = LocalDate.now().atTime(t);
            if (!at.isAfter(now)) at = at.plusDays(1);
        }
        int bits = m.args.get("days") instanceof Integer b ? b : 0;
        boolean repeat = Boolean.TRUE.equals(m.args.get("repeat"));
        if (bits != 0 && !repeat && (bits & AlarmWords.bit(at.toLocalDate())) == 0) {
            // the clock rings a one-time alarm at its next such time and takes no date
            ui.ask("The Samsung clock won't take a one-time alarm for that day from me. You can set it there.",
                    List.of(new Choice("Open the clock", () -> show(AlarmClock.ACTION_SHOW_ALARMS, null), true)));
            return;
        }
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, at.getHour())
                .putExtra(AlarmClock.EXTRA_MINUTES, at.getMinute()).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (repeat) i.putExtra(AlarmClock.EXTRA_DAYS, days(bits));
        if (clock(i)) ui.say(repeat ? "Okay, " + Say.clock(at.toLocalTime()) + ", " + dayNames(bits) + "."
                : pick("Okay, alarm set for %s.", "I'll have the clock wake you at %s.", "Alarm's on for %s.").formatted(Say.when(at)));
    }

    private static ArrayList<Integer> days(int bits) {
        int[] order = {Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY};
        ArrayList<Integer> out = new ArrayList<>();
        for (int d = 0; d < 7; d++) if ((bits & 1 << d) != 0) out.add(order[d]);
        return out;
    }

    private static String dayNames(int bits) {
        if (bits == 127) return "every day";
        if (bits == 31) return "every weekday";
        if (bits == 96) return "every weekend";
        String[] names = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
        List<String> out = new ArrayList<>();
        for (int d = 0; d < 7; d++) if ((bits & 1 << d) != 0) out.add(names[d]);
        int n = out.size();
        return "every " + (n < 2 ? String.join("", out) : String.join(", ", out.subList(0, n - 1)) + " and " + out.get(n - 1));
    }

    private boolean clock(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(c.getPackageManager()) == null) {
            ui.say("I can't find a clock app that takes that.");
            return false;
        }
        c.startActivity(i);
        return true;
    }

    private void show(String action, String line) {
        if (car) ui.open(new Intent(action), null);
        else if (locked()) ui.say("Unlock the phone and I'll show you.");
        else ui.open(new Intent(action), line);
    }

    // ------------------------------------------------------------------ the light, the sound

    private void flashlight(boolean on) {
        CameraManager cm = c.getSystemService(CameraManager.class);
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics k = cm.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(k.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))
                        && Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(k.get(CameraCharacteristics.LENS_FACING))) {
                    cm.setTorchMode(id, on);
                    ui.say(on ? pick("Let there be light.", "Light's on.") : "Light's off.");
                    return;
                }
            }
            ui.say("I can't find a flashlight on this phone.");
        } catch (android.hardware.camera2.CameraAccessException e) {
            ui.say("Something else is using the camera, so I can't reach the light.");
        }
    }

    private void volume(Move m) {
        Cast.Room r = Cast.room;
        if (r != null) {                                                         // the phone is muted: you mean what you hear
            Cast.loud(c, m.args.get("level") instanceof Integer level ? level : Cast.level + (Integer) m.args.get("by"));
            ui.say(Cast.level == 0 ? "Muted in " + r.name() + "." : "The cast to " + r.name() + " is at " + Cast.level + " percent.");
            return;
        }
        AudioManager am = c.getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), now = am.getStreamVolume(AudioManager.STREAM_MUSIC), to;
        if (m.args.get("level") instanceof Integer level) to = Math.round(max * level / 100f);
        else {
            int by = (Integer) m.args.get("by");
            int step = Math.max(1, Math.round(max * Math.abs(by) / 100f));
            to = now + (by < 0 ? -step : step);
        }
        to = Math.max(0, Math.min(max, to));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0);
        ui.say(to == 0 ? "Muted." : "Volume's at " + Math.round(to * 100f / max) + " percent.");
    }

    // ------------------------------------------------------------------ media

    private void media(String action) {
        int key = switch (action) {
            case "play" -> KeyEvent.KEYCODE_MEDIA_PLAY;
            case "next" -> KeyEvent.KEYCODE_MEDIA_NEXT;
            case "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            default -> KeyEvent.KEYCODE_MEDIA_PAUSE;
        };
        AudioManager am = c.getSystemService(AudioManager.class);
        ui.quiet();                                      // she gives the sound back first
        Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(() -> {
            long t = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, key, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, key, 0));
            h.postDelayed(() -> Journal.put(c, "media", "action", action, "playing_after", am.isMusicActive()), 2000);
        }, 150);
    }

    private void play(String what, String app) {
        if (car) {
            ui.say("Your music app wants a tap for that one. I can press play, pause or skip.");
            return;
        }
        Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, what);
        PackageManager pm = c.getPackageManager();
        List<Apps.App> can = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(i, 0))
            can.add(new Apps.App(r.loadLabel(pm).toString(), new ComponentName(r.activityInfo.packageName, r.activityInfo.name)));
        String want = app != null ? app : c.getSharedPreferences("apps", 0).getString("music", null);
        if (want != null) {
            for (Apps.App a : can) {
                if (sameApp(a.name(), want)) {
                    start(what, a, new Intent(i).setComponent(a.what()));
                    return;
                }
            }
            if (app != null) {
                ui.say("I can't start music in " + app + " on this phone.");
                return;
            }
        }
        if (can.isEmpty()) {
            ui.say("I can't find a music app that takes requests.");
            return;
        }
        List<Choice> list = new ArrayList<>();
        for (Apps.App a : can.subList(0, Math.min(5, can.size()))) {
            list.add(new Choice(a.name(), () -> {
                c.getSharedPreferences("apps", 0).edit().putString("music", a.name()).apply();
                start(what, a, new Intent(i).setComponent(a.what()));
            }));
        }
        ui.ask("Which app should I play music in? I'll remember.", list);
    }

    /** YouTube Music calls itself "YT Music" under its icon. */
    private static boolean sameApp(String label, String said) {
        return label.toLowerCase(Locale.ROOT).replaceFirst("^yt ", "youtube ").equals(said.toLowerCase(Locale.ROOT).replaceFirst("^yt ", "youtube "));
    }

    /** YouTube Music and Spotify only show what they found: they won't start it for an assistant they don't know. */
    private void start(String what, Apps.App a, Intent search) {
        ui.open(search, "Here's " + what + " in " + a.name().replaceFirst("^YT ", "YouTube ") + ". Tap play on the one you want.");
    }

    // ------------------------------------------------------------------ apps

    private void open(Move m, String heard) {
        String said = m.str("app");
        List<Apps.App> found = Apps.find(c, said);
        if (found.size() == 1) {
            ui.open(found.get(0).open(), "Opening " + found.get(0).name() + ".");
        } else if (found.isEmpty()) {
            if (Boolean.TRUE.equals(m.args.get("maybe_place"))) navigate(said, null);
            else if (heard != null && m.by.equals("rule")) ui.think(heard, Models.ready(c));      // "start counting" isn't an app
            else ui.say("I can't find an app called " + said + ".");
        } else {
            List<Choice> list = new ArrayList<>();
            for (Apps.App a : found.subList(0, Math.min(5, found.size()))) {
                list.add(new Choice(Apps.describe(a), () -> {
                    Apps.remember(c, said, a);
                    ui.open(a.open(), "Opening " + a.name() + ".");
                }));
            }
            ui.ask("Which one?", list);
        }
    }

    // ------------------------------------------------------------------ calls

    private void call(Move m, boolean locked) {
        String number = m.str("number"), who = m.str("who");
        boolean speaker = Boolean.TRUE.equals(m.args.get("speaker"));
        if (car) locked = !Car.yours(c);
        if (car && number != null) {
            if (emergency(number)) ui.say("I can't place that call. Use the car's emergency call, or the phone's, right now.");
            else ui.unlock("call " + number);
            return;
        }
        if (number != null) {
            if (emergency(number) && locked) {
                // an ordinary dialer would open behind the lock screen
                Intent i = new Intent("com.android.phone.EmergencyDialer.DIAL");
                ui.open(i, "Here's the emergency dialer.");
            } else if (emergency(number)) {
                // only the phone app may place that call: it opens with the number filled in
                ui.open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)), "Tap the green button to call " + spelled(number) + ".");
            } else if (locked) {
                ui.unlock("call " + number);
            } else {
                ui.review("Call this number?", number, "Call", () -> dial(number, speaker));
            }
            return;
        }
        if (!People.allowed(c)) {
            ui.say("Open Nyx and let me see your contacts first.");
            return;
        }
        if (!locked && People.find(c, who).isEmpty() && house.owl.nyx.brain.PeopleWords.relation(who) != null && People.known(c, who) == null) {
            folks.who(who, all -> {
                if (!all.isEmpty()) call(m, false);
            });
            return;
        }
        List<People.Person> all = People.narrow(People.find(c, who), m.str("type"));
        Journal.put(c, "call", "matches", all.size());
        if (all.isEmpty()) {
            ui.say("I can't find " + who + " in your contacts.");
        } else if (locked && !(all.size() == 1 && all.get(0).favourite())) {
            ui.unlock("call " + who + (m.str("type") == null ? "" : " " + m.str("type")));
        } else if (all.size() == 1) {
            People.Person p = all.get(0);
            Runnable go = () -> dial(p.number(), speaker);
            String detail = p.name() + ", " + p.label().toLowerCase(Locale.US) + "\n" + p.number();
            // the model's guess at what you meant waits for your tap; your own plain words don't
            if (Boolean.TRUE.equals(m.args.get("ask"))) ui.review("Call " + p.name() + "?", detail, "Call", new Aloud("Call " + p.name() + "?", null, null), go);
            else ui.soon("Calling " + p.name() + ".", detail, go);
        } else {
            List<Choice> list = new ArrayList<>();
            for (People.Person p : all.subList(0, Math.min(5, all.size())))
                list.add(new Choice(p.name() + ", " + p.label().toLowerCase(Locale.US) + ", " + p.number(), () -> {
                    if (car) ui.soon("Calling " + p.name() + ".", p.number(), () -> dial(p.number(), speaker));
                    else dial(p.number(), speaker);
                }));
            ui.ask("Which one?", list);
        }
    }

    private boolean emergency(String number) {
        if (number.matches("911|112|999|988")) return true;
        try {
            return c.getSystemService(TelephonyManager.class).isEmergencyNumber(number);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String spelled(String number) {
        return number.replaceAll("(.)", "$1 ").trim();
    }

    void dial(String number, boolean speaker) {
        if (c.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            ui.open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)), "Tap the green button.");
            return;
        }
        Bundle b = new Bundle();
        b.putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, speaker);
        if (Car.rehearsing()) {
            Journal.put(c, "call rehearsed");
            ui.say("Only a rehearsal. Nobody was called.");
            return;
        }
        ui.quiet();
        c.getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), b);
        Journal.put(c, "call placed", "speaker", speaker);
    }

    // ------------------------------------------------------------------ Google Maps

    private void navigate(String where, String mode) {
        String person = house.owl.nyx.brain.PeopleWords.home(where);
        if (person != null && People.allowed(c)) folks.home(person, a -> go(a, mode), () -> go(where, mode));
        else go(where, mode);
    }

    private void go(String where, String mode) {
        // on the car's screen Maps answers a loose name with a list to tap, so she settles on one place herself
        if (car && !"transit".equals(mode) && !where.matches("(?i)(?:my )?(?:home|work)|\\d+ .*") && Places.ready(c)) {
            around.to(where, mode, () -> straight(where, mode));
            return;
        }
        straight(where, mode);
    }

    private void straight(String where, String mode) {
        String how = mode == null ? "Directions to " : mode.equals("walking") ? "Walking to " : mode.equals("bicycling") ? "Biking to " : "Transit to ";
        ui.soon(how + where + ".", "Google Maps", () -> {
            if (where.matches("(?i)(?:nearest|closest) .*") || "transit".equals(mode)) {
                // Maps picks the place, or the departure
                around.open("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(where) + "&travelmode=" + (mode == null ? "driving" : mode) + (car ? "&dir_action=navigate" : ""), null);
            } else {
                around.open("google.navigation:q=" + Uri.encode(where) + "&mode=" + ("walking".equals(mode) ? "w" : "bicycling".equals(mode) ? "b" : "d"), null);
            }
        });
    }
}
