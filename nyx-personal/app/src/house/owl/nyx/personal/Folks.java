package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import house.owl.nyx.brain.CalWords;
import house.owl.nyx.brain.CarWords;
import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.PeopleWords;
import house.owl.nyx.brain.Say;

/**
 * People: who is meant, their messages and what's on their card. She never settles between two people herself, and a
 * text leaves only from your tap on a card with the name, the number and every word; in the car, only on "send it" after she read it back.
 */
final class Folks {
    private static final long FRESH_MS = 10 * 60_000;
    /** Whose message she last read to you, so "reply" has someone to go to; forgotten after ten minutes. */
    private static Messages.Msg last;
    private static long lastAt;

    private final Context c;
    private final Hands.Ui ui;

    private final boolean car;

    Folks(Context c, Hands.Ui ui, boolean car) {
        this.c = c;
        this.ui = ui;
        this.car = car;
    }

    // ------------------------------------------------------------------ who

    /** Everyone it could be; the first time you say "my sister", she asks who that is and remembers. */
    void who(String who, Consumer<List<People.Person>> then) {
        List<People.Person> all = People.find(c, who);
        String rel = PeopleWords.relation(who);
        if (!all.isEmpty() || rel == null || !People.allowed(c)) then.accept(all);
        else askWho(rel, () -> then.accept(People.find(c, who)));
    }

    /** The first time you say "my landlord": who that is, then on. For things that need no phone number. */
    void whose(String who, Runnable then) {
        String rel = PeopleWords.relation(who);
        if (rel == null || !People.allowed(c) || People.known(c, who) != null || !People.details(c, who, "email").isEmpty()) then.run();
        else askWho(rel, then);
    }

    /** When she last read you a text you could answer, or never. */
    static long lastRead() {
        return last != null && SystemClock.elapsedRealtime() - lastAt < FRESH_MS ? lastAt : Long.MIN_VALUE;
    }

    private void askWho(String rel, Runnable then) {
        ui.listenFor("Who's your " + rel + "? Say the name in your contacts.", name -> learn(rel, name.strip().replaceAll("[.!?]+$", "").replaceFirst("(?i)^(?:it's|that's|her name is|his name is|my " + rel + " is) ", ""), then));
    }

    /** "Jessica is my sister". Without `then` she says so and stops. */
    void learn(String rel, String name, Runnable then) {
        List<String> names = new ArrayList<>();
        for (People.Person p : People.find(c, name)) if (!names.contains(p.name())) names.add(p.name());
        if (names.isEmpty()) {
            ui.say("I can't find " + name + " in your contacts.");
        } else if (names.size() == 1) {
            People.learn(c, rel, names.get(0));
            if (then != null) then.run();
            else ui.say("Got it. " + names.get(0) + " is your " + rel + ".");
        } else {
            List<Hands.Choice> list = new ArrayList<>();
            for (String n : names.subList(0, Math.min(5, names.size()))) {
                list.add(new Hands.Choice(n, () -> {
                    People.learn(c, rel, n);
                    if (then != null) then.run();
                    else ui.say("Got it.");
                }));
            }
            ui.ask("Which one is your " + rel + "?", list);
        }
    }

    // ------------------------------------------------------------------ what's on their card

    void contact(String who, String what) {
        if (!People.allowed(c)) {
            ui.say("Open Nyx and let me see your contacts first.");
            return;
        }
        String rel = PeopleWords.relation(who);
        if (what.equals("name")) {
            String known = People.known(c, who);
            if (known != null) ui.say("That's " + known + ".");
            else if (rel != null) askWho(rel, () -> ui.say("Got it. I'll remember."));
            return;
        }
        if (what.equals("number")) {
            who(who, all -> {
                if (all.isEmpty()) {
                    ui.say("I can't find a number for " + who + ".");
                    return;
                }
                StringBuilder b = new StringBuilder();
                for (People.Person p : all.subList(0, Math.min(3, all.size())))
                    b.append(p.name()).append(p.label().isBlank() ? "" : ", " + p.label().toLowerCase(Locale.US)).append(": ").append(spoken(p.number())).append(". ");
                ui.say(b.toString().trim());
            });
            return;
        }
        List<People.Detail> all = People.details(c, who, what);
        if (all.isEmpty() && rel != null && People.known(c, who) == null) {
            askWho(rel, () -> contact(who, what));
            return;
        }
        StringBuilder b = new StringBuilder();
        for (People.Detail d : all) if (d.value() != null && b.length() < 300) b.append(line(d, what)).append(" ");
        if (all.isEmpty()) ui.say("I can't find " + who + " in your contacts.");
        else ui.say(b.length() > 0 ? b.toString().trim() : "There's no " + what + " on " + all.get(0).name() + "'s card.");
    }

    private static String line(People.Detail d, String what) {
        if (!what.equals("birthday")) return d.name() + (d.label().isEmpty() ? "" : ", " + d.label()) + ": " + d.value().replace("\n", ", ") + ".";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:\\d{4}|-)-(\\d\\d)-(\\d\\d).*").matcher(d.value());
        if (!m.matches()) return d.name() + "'s birthday is " + d.value() + ".";
        LocalDate today = PhoneClock.now().toLocalDate();
        int month = Integer.parseInt(m.group(1)), day = Integer.parseInt(m.group(2));
        LocalDate next = java.time.YearMonth.of(today.getYear(), month).atDay(1).plusDays(day - 1);
        if (next.isBefore(today)) next = next.plusYears(1);
        long left = ChronoUnit.DAYS.between(today, next);
        return d.name() + "'s birthday is " + Month.of(month).getDisplayName(java.time.format.TextStyle.FULL, Locale.US) + " " + day
                + (left == 0 ? ". That's today!" : left == 1 ? ". That's tomorrow!" : left < 60 ? ", " + left + " days from now." : ".");
    }

    private static String spoken(String number) {
        String d = number.replaceAll("[^\\d]", "");
        if (d.length() == 11 && d.startsWith("1")) d = d.substring(1);
        return (d.length() == 10 ? d.substring(0, 3) + ", " + d.substring(3, 6) + ", " + d.substring(6) : d).replaceAll("(\\d)(?=\\d)", "$1 ");
    }

    /** "take me to Sam's house": the address on the card, or the words as they are when nobody has one. */
    void home(String person, Consumer<String> address, Runnable plain) {
        List<People.Detail> all = new ArrayList<>(), known = People.details(c, person, "address");
        for (People.Detail d : known) if (d.value() != null) all.add(d);
        String rel = PeopleWords.relation(person);
        if (all.size() == 1) address.accept(all.get(0).value().replace("\n", ", "));
        else if (all.size() > 1) {
            List<Hands.Choice> list = new ArrayList<>();
            for (People.Detail d : all.subList(0, Math.min(5, all.size())))
                list.add(new Hands.Choice(d.name() + (d.label().isEmpty() ? "" : ", " + d.label()) + "\n" + d.value(), () -> address.accept(d.value().replace("\n", ", "))));
            ui.ask("Which one?", list);
        } else if (!known.isEmpty()) ui.say("There's no address on " + known.get(0).name() + "'s card.");
        else if (rel != null && People.allowed(c) && People.known(c, person) == null) askWho(rel, () -> home(person, address, plain));
        else plain.run();
    }

    // ------------------------------------------------------------------ reading messages

    void read(Move m) {
        if (car && Car.quiet) {
            ui.say("Private mode is on, so your texts can wait.");
            return;
        }
        String who = m.str("who");
        boolean sent = Boolean.TRUE.equals(m.args.get("sent"));
        int many = m.args.get("count") instanceof Integer n ? Math.min(5, n) : 1;
        if (who != null) {
            who(who, all -> {
                if (all.isEmpty()) {
                    ui.say("I can't find " + who + " with a phone number in your contacts.");
                    return;
                }
                // all the numbers of one person; two different people are a question
                Map<String, List<String>> by = new LinkedHashMap<>();
                for (People.Person p : all) by.computeIfAbsent(p.name(), k -> new ArrayList<>()).add(p.number());
                if (by.size() == 1) from(by.keySet().iterator().next(), by.values().iterator().next(), sent, many);
                else {
                    List<Hands.Choice> list = new ArrayList<>();
                    for (Map.Entry<String, List<String>> k : by.entrySet()) if (list.size() < 5) list.add(new Hands.Choice(k.getKey(), () -> from(k.getKey(), k.getValue(), sent, many)));
                    ui.ask("Which one?", list);
                }
            });
        } else if (Boolean.TRUE.equals(m.args.get("unread"))) {
            look(true, null, true, 40, this::unread);
        } else {
            look(true, null, false, 1, all -> maybe(all, "I can't find any messages."));
        }
    }

    private void look(boolean in, List<String> numbers, boolean unread, int most, Consumer<List<Messages.Msg>> then) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            List<Messages.Msg> all = Messages.find(app, in, numbers, unread, most);
            c.getMainExecutor().execute(() -> then.accept(all));
        }, "nyx-messages").start();
    }

    private void from(String name, List<String> numbers, boolean sent, int many) {
        look(!sent, numbers, false, many, all -> {
            if (sent) ui.say(all.isEmpty() ? "I can't find a text from you to " + name + "."
                    : "You wrote " + name + ", " + when(all.get(0).at()) + ": " + body(all.get(0)));
            else aloud(all, "I don't see any messages from " + name + ".");
        });
    }

    /** "mark my texts as read": she stops counting them as new. */
    void seen() {
        look(true, null, true, 40, all -> {
            if (all.isEmpty()) {
                ui.say("Nothing is new here already.");
                return;
            }
            long before = Messages.seen(c);
            Messages.seen(c, all.get(0).at());
            String n = all.size() == 1 ? "that text" : all.size() == 40 ? "those texts" : "those " + all.size() + " texts";
            String line = "Okay, I won't count " + n + " as new anymore. Your messages app may still show " + (all.size() == 1 ? "it" : "them") + " as unread, because only it can change that.";
            if (car) {
                ui.say("Okay, I won't count " + n + " as new anymore.");
                return;
            }
            List<Hands.Choice> list = new ArrayList<>();
            String app = android.provider.Telephony.Sms.getDefaultSmsPackage(c);
            android.content.Intent open = app == null ? null : c.getPackageManager().getLaunchIntentForPackage(app);
            if (open != null) list.add(new Hands.Choice("Open messages app", () -> ui.open(open, "Opening your messages.")));
            list.add(new Hands.Choice("Undo", () -> {
                Messages.seen(c, before);
                ui.say("Okay, they count as new again.");
            }));
            ui.after(line, list);
        });
    }

    private void unread(List<Messages.Msg> all) {
        if (all.isEmpty()) {
            ui.say("Nothing new.");
            return;
        }
        if (all.size() <= 3) {
            maybe(all, null);
            return;
        }
        Map<String, List<Messages.Msg>> by = new LinkedHashMap<>();
        for (Messages.Msg g : all) by.computeIfAbsent(g.from(), k -> new ArrayList<>()).add(g);
        List<Hands.Choice> list = new ArrayList<>();
        StringBuilder b = new StringBuilder("You have " + (all.size() == 40 ? "at least 40" : all.size()) + " new messages. ");
        for (Map.Entry<String, List<Messages.Msg>> k : by.entrySet()) {
            if (list.size() == 4) break;
            b.append(k.getValue().size()).append(" from ").append(k.getKey()).append(". ");
            list.add(new Hands.Choice(k.getKey() + " (" + k.getValue().size() + ")", () -> aloud(k.getValue().subList(0, Math.min(5, k.getValue().size())), null)));
        }
        if (by.size() > 4) b.append("And ").append(by.size() - 4).append(" others.");
        ui.ask(car ? "You have " + (all.size() == 40 ? "at least 40" : all.size()) + " new messages. Whose shall I read?" : b.toString().trim(), list);
    }

    /** In the car she says who it is from before she says what: you may not be alone. */
    private void maybe(List<Messages.Msg> all, String none) {
        if (!car || all.isEmpty()) {
            aloud(all, none);
            return;
        }
        List<String> who = new ArrayList<>();
        for (Messages.Msg g : all) if (!who.contains(g.from())) who.add(g.from());
        String from = String.join(who.size() > 2 ? ", " : " and ", who);
        ui.listenFor((all.size() == 1 ? "A message from " + from + ", " + when(all.get(0).at()) : all.size() + " messages, from " + from) + ". Want to hear " + (all.size() == 1 ? "it?" : "them?"), a -> {
            if (CarWords.yes(a)) aloud(all, none);
            else if (CarWords.no(a)) ui.say("Okay.");
            else ui.say("I'll leave " + (all.size() == 1 ? "it" : "them") + " for later.");
        });
    }

    /** Oldest first, as they were sent. The one you could answer is the newest. */
    private void aloud(List<Messages.Msg> all, String none) {
        if (all.isEmpty()) {
            ui.say(none);
            return;
        }
        if (car && all.size() > 3) all = all.subList(0, 3);
        StringBuilder b = new StringBuilder();
        String before = null;
        for (int i = all.size() - 1; i >= 0; i--) {
            Messages.Msg g = all.get(i);
            String from = g.from() + (g.group() ? ", in a group" : "");
            b.append(from.equals(before) ? "Then: " : "From " + from + ", " + when(g.at()) + ": ").append(body(g)).append(" ");
            before = from;
        }
        Messages.Msg g = all.get(0);
        boolean one = all.stream().allMatch(x -> Messages.key(x.who()).equals(Messages.key(g.who())));
        last = one ? g : null;
        lastAt = SystemClock.elapsedRealtime();
        Journal.put(c, "messages read", "how_many", all.size(), "named", g.name() != null, "group", g.group());
        if (one && !g.group() && can(g)) ui.after(b.toString().trim(), List.of(new Hands.Choice("Reply", () -> reply(null, null))));
        else ui.say(b.toString().trim());
    }

    private static boolean can(Messages.Msg g) {
        return g.who() != null && g.who().matches("[+\\d(][\\d\\s().-]{6,}");
    }

    private String body(Messages.Msg g) {
        if (g.body() == null) return "a picture or an attachment.";
        if (car) return CarWords.aloud(g.body());
        String b = g.body().length() > 400 ? g.body().substring(0, 400) + "… and it goes on." : g.body();
        return b.matches("(?s).*[.!?…]$") ? b : b + ".";
    }

    static String when(long at) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault()), now = LocalDateTime.now();
        long mins = ChronoUnit.MINUTES.between(t, now), days = ChronoUnit.DAYS.between(t.toLocalDate(), now.toLocalDate());
        return mins < 2 ? "just now" : mins < 60 ? mins + " minutes ago" : days == 0 ? "at " + Say.clock(t.toLocalTime()) : days == 1 ? "yesterday"
                : days < 7 ? t.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.US) : Say.date(t.toLocalDate());
    }

    // ------------------------------------------------------------------ sending

    void reply(String who, String body) {
        if (who != null) {
            text(who, body);
            return;
        }
        if (last == null || SystemClock.elapsedRealtime() - lastAt > FRESH_MS) {
            ui.listenFor("Reply to who?", a -> text(a.strip().replaceAll("[.!?]+$", "").replaceFirst("(?i)^to ", ""), body));
        } else if (last.group()) {
            ui.ask("That was a group chat, and I can only text one person at a time.",
                    List.of(new Hands.Choice("Open Messages", () -> ui.open(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING), null), true)));
        } else if (!can(last)) {
            ui.say("That sender doesn't take replies.");
        } else {
            if (car && last.name() == null) ui.say("That number isn't in your contacts, so that one can wait until you're parked.");
            else compose(last.from(), last.who(), body);
        }
    }

    private static final java.util.regex.Pattern NOT_NAME = java.util.regex.Pattern.compile(
            "(?i)(.+?) ((?:this|these|those|it|its|it's|the|a|an|my|your|our|we|we're|you|you're|they|he|she|there|here|dinner|lunch|breakfast|happy|hey|hi|hello|thanks|please|sorry|good|traffic|everything|nobody|everyone)(?: .*)?)");

    void text(String who, String body) {
        List<People.Person> now = People.narrow(People.find(c, who), null);
        if (now.isEmpty() && body == null) {
            // "text Chris cancel my order": the name ends where your contacts do
            String[] w = who.split(" ");
            for (int n = Math.min(w.length - 1, 3); n > 0; n--) {
                String name = String.join(" ", List.of(w).subList(0, n));
                if (name.equalsIgnoreCase("my") || People.find(c, name).isEmpty()) continue;
                text(name, String.join(" ", List.of(w).subList(n, w.length)));
                return;
            }
        }
        if (now.isEmpty() && body != null) {
            // "text Mom this is a test" was split as Mom This: an ordinary word is no part of a name. A surname nobody has stays one, so it can't go to the wrong Sam
            java.util.regex.Matcher m = NOT_NAME.matcher(who);
            if (m.matches() && !People.find(c, m.group(1)).isEmpty()) {
                text(m.group(1), m.group(2) + " " + body);
                return;
            }
        }
        who(who, found -> {
            List<People.Person> all = People.narrow(found, null);
            Journal.put(c, "text", "matches", all.size(), "has_words", body != null);
            if (all.isEmpty()) {
                ui.say("I can't find " + who + " with a phone number in your contacts.");
            } else if (all.size() == 1) {
                compose(all.get(0).name(), all.get(0).number(), body);
            } else {
                List<Hands.Choice> list = new ArrayList<>();
                for (People.Person p : all.subList(0, Math.min(5, all.size())))
                    list.add(new Hands.Choice(p.name() + ", " + p.label().toLowerCase(Locale.US) + ", " + p.number(), () -> compose(p.name(), p.number(), body)));
                ui.ask("Which one?", list);
            }
        });
    }

    private void compose(String name, String number, String body) {
        compose(name, number, body, true);
    }

    private void compose(String name, String number, String body, boolean change) {
        if (car && Car.quiet) {
            ui.say("Private mode is on, so I'm not sending texts.");
            return;
        }
        if (body == null) {
            ui.listenFor("What should it say?", words -> compose(name, number, words, change));
            return;
        }
        String words = body.substring(0, 1).toUpperCase(Locale.US) + body.substring(1);
        Journal.put(c, "text card");
        ui.review("Send this to " + name + "?", name + "\n" + number + "\n\n“" + words + "”", "Send",
                new Hands.Aloud("To " + name + ": " + words + (words.matches("(?s).*[.!?…]$") ? "" : ".") + " Send it?", change ? () -> compose(name, number, null, false) : null,
                        () -> Unsent.keep(c, name, number, words)),
                () -> Messages.send(c.getApplicationContext(), number, words, ui::say));
    }
}
