package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import house.owl.nyx.brain.MailText;
import house.owl.nyx.brain.MailWords;
import house.owl.nyx.brain.Move;

/**
 * Your email: she reads it, sums it up and writes drafts. What someone wrote to you is only ever text here: the summary comes back as words
 * to say, never as something to do. A draft leaves only from your tap on Send, on a screen that shows all of it (DraftActivity).
 */
final class Mail {
    private static final long FRESH_MS = 10 * 60_000;
    private static final int SHORT = 350;
    static final String NEW = "is:unread in:inbox -category:promotions -category:social newer_than:7d";
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** The email she last read to you, so "reply" has somewhere to go; in memory only, and forgotten after ten minutes. */
    private static Gmail.Letter last;
    private static long lastAt = -FRESH_MS;

    private final Context c;
    private final Hands.Ui ui;
    private final Folks folks;

    Mail(Context c, Hands.Ui ui, Folks folks) {
        this.c = c;
        this.ui = ui;
        this.folks = folks;
    }

    /** When she last read you an email, or never. */
    static long lastRead() {
        return last != null && SystemClock.elapsedRealtime() - lastAt < FRESH_MS ? lastAt : Long.MIN_VALUE;
    }

    void run(Move m) {
        if (!Gmail.ready(c)) {
            String line = "Connect your Gmail first, in the Nyx app: Settings, Setup and connections.";
            if (Car.on()) ui.say(line);
            else ui.ask(line, List.of(new Hands.Choice("Connect Gmail", () -> ui.open(ConnectActivity.only(c, "gmail"), null), true)));
            return;
        }
        String who = m.str("who"), body = m.str("body");
        switch (m.str("action")) {
            case "latest" -> {
                if (m.str("that") != null && lastRead() != Long.MIN_VALUE) one(last);
                else look("in:inbox", 1, "Getting your last email…", all -> one(all.get(0)), "Your inbox is empty.");
            }
            case "from" -> from(who, this::some, "I don't see any email from " + who + ".");
            case "about" -> look(MailText.term(m.str("what")) + " -in:sent -in:chats", 5, "Looking for it…", this::some, "I can't find an email about that.");
            case "reply" -> {
                if (who != null) from(who, all -> answer(all.get(0), body), "I don't see any email from " + who + " to answer.");
                else if (lastRead() != Long.MIN_VALUE) answer(last, body);
                else ui.listenFor("Whose email should I answer?", a -> from(name(a), all -> answer(all.get(0), body), "I don't see any email from " + name(a) + "."));
            }
            case "write" -> write(who, m.str("about"), body);
            default -> unread();
        }
    }

    private static String name(String said) {
        return said.strip().replaceAll("[.!?]+$", "").replaceFirst("(?i)^(?:to |from |the one from )", "");
    }

    // ------------------------------------------------------------------ finding

    static String trouble(String why) {
        return switch (why) {
            case "none" -> "Connect your Gmail first, in the Nyx app.";
            case "offline" -> "I can't get online, so I can't reach your email.";
            case "signin" -> "Google wants you to sign in again before I can see your email.";
            case "busy" -> "Google says I'm asking too fast. Give it a minute.";
            default -> "Gmail isn't answering me right now.";
        };
    }

    interface Got {
        void got(List<Gmail.Letter> all, String trouble);
    }

    static void fetch(Context c, String search, int most, Got then) {
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            List<Gmail.Letter> all = List.of();
            String why = null;
            try {
                all = Gmail.find(app, search, most);
            } catch (Gmail.Trouble e) {
                why = e.why;
            } catch (RuntimeException e) {
                Journal.put(app, "mail failed", "error", e.getClass().getSimpleName());
                why = "google";
            }
            List<Gmail.Letter> got = all;
            String bad = why;
            main.post(() -> then.got(got, bad));
        });
    }

    private void look(String search, int most, String line, Consumer<List<Gmail.Letter>> then, String none) {
        int ticket = ui.wait(line);
        fetch(c, search, most, (all, bad) -> {
            if (!ui.waiting(ticket)) return;
            if (bad != null) ui.say(trouble(bad));
            else if (all.isEmpty()) ui.say(none + half());
            else then.accept(all);
        });
    }

    /** One of two accounts didn't answer: say so, or "no new email" would be a lie. */
    static String half() {
        String m = Gmail.missing, older = Gmail.more ? " There are older ones I haven't looked at." : "";
        return m == null ? older : older + " But I couldn't check all your accounts" + (m.equals("signin") ? ": one of them needs you to sign in again." : ".");
    }

    /** By their addresses when they're in your contacts, and by the name too: people write from more than one. */
    private void from(String who, Consumer<List<Gmail.Letter>> then, String none) {
        Set<String> any = new LinkedHashSet<>();
        for (People.Detail d : People.details(c, who, "email")) if (MailText.valid(d.value())) any.add("from:" + MailText.term(d.value()));
        String known = People.known(c, who), words = MailText.term(known != null ? known : who.replaceFirst("(?i)^(?:my|the) ", ""));
        if (words.isEmpty()) {
            ui.say(none);
            return;
        }
        any.add("from:(" + words + ")");
        look("{" + String.join(" ", any) + "} -in:sent", 3, "Looking for " + who + "…", then, none);
    }

    // ------------------------------------------------------------------ reading

    private void unread() {
        look(NEW, 12, "Checking your email…", all -> {
            if (all.size() == 1) {
                one(all.get(0));
                return;
            }
            // WiseOwl needs a few seconds for each, so she says what she's doing meanwhile
            Object[] got = {null, false, null};                       // the lines, there yet, what to do then
            sum(c, all, lines -> {
                got[0] = lines;
                got[1] = true;
                if (got[2] != null) ((Runnable) got[2]).run();
            });
            ui.part("You have " + (all.size() == 12 ? "at least 12" : all.size()) + " new emails. Give me a moment to read them.", () -> {
                int ticket = ui.wait("Reading " + all.size() + " emails…");
                @SuppressWarnings("unchecked") Runnable tell = () -> {
                    Map<Integer, Line> lines = (Map<Integer, Line>) got[0];
                    if (ui.waiting(ticket)) ui.after(said(all, lines, false) + half(), choices(all, lines));
                };
                got[2] = tell;
                if ((Boolean) got[1]) tell.run();
            });
        }, "No new email.");
    }

    /** What the model made of each: index -> its line; null when WiseOwl can't be reached. */
    record Line(boolean yes, String text) {
    }

    static void sum(Context c, List<Gmail.Letter> all, Consumer<Map<Integer, Line>> then) {
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            Map<Integer, Line> out = null;
            try {
                JSONArray mails = new JSONArray();
                for (Gmail.Letter x : all) mails.put(json(x));
                JSONArray lines = Hermes.mail(app, new JSONObject().put("do", "sum").put("mails", mails), all.size() + " emails to sum up").getJSONArray("lines");
                out = new LinkedHashMap<>();
                for (int i = 0; i < lines.length(); i++) {
                    JSONObject o = lines.getJSONObject(i);
                    int n = o.getInt("n") - 1;
                    if (n >= 0 && n < all.size()) out.put(n, new Line(o.getBoolean("yes"), MailText.veil(o.getString("line"))));
                }
            } catch (IOException | JSONException | RuntimeException e) {
                Journal.put(app, "mail not summed up", "error", e.getClass().getSimpleName(), "why", e instanceof IOException ? e.getMessage() : null);
            }
            Map<Integer, Line> got = out;
            main.post(() -> then.accept(got));
        });
    }

    private static JSONObject json(Gmail.Letter x) throws JSONException {
        return new JSONObject().put("from", x.from() + (x.address() == null ? "" : " <" + x.address() + ">")).put("subject", x.subject()).put("body", x.body().length() > 6000 ? x.body().substring(0, 6000) : x.body());
    }

    /** The ones that need you, then the rest by name only. */
    static String said(List<Gmail.Letter> all, Map<Integer, Line> lines, boolean count) {
        StringBuilder b = new StringBuilder(count ? "You have " + (all.size() == 12 ? "at least 12" : all.size()) + " new emails. " : "");
        if (lines == null) {
            b.append("I can't reach your home computer to sum them up, so here's who wrote. ");
            for (Gmail.Letter x : all.subList(0, Math.min(5, all.size()))) b.append(x.from()).append(sentence(x.subject().isEmpty() ? "" : ", about " + x.subject())).append(" ");
            if (all.size() > 5) b.append("And ").append(all.size() - 5).append(" more.");
            return b.toString().trim();
        }
        List<Integer> yes = new ArrayList<>(), no = new ArrayList<>();
        Set<String> skipped = new LinkedHashSet<>();               // the model said nothing about these, so neither "urgent" nor "can wait" is known
        for (int i = 0; i < all.size(); i++) if (!lines.containsKey(i)) skipped.add(all.get(i).from()); else (lines.get(i).yes() ? yes : no).add(i);
        if (yes.isEmpty()) b.append(no.isEmpty() ? "" : "None of them look urgent. ");
        else b.append(yes.size() == all.size() ? "" : yes.size() == 1 ? "One needs you. " : yes.size() + " need you. ");
        for (int i : yes) b.append(sentence(lines.get(i).text())).append(' ');
        if (yes.isEmpty()) for (int i : no.subList(0, Math.min(3, no.size()))) b.append(sentence(lines.get(i).text())).append(' ');
        else if (!no.isEmpty()) {
            Set<String> names = new LinkedHashSet<>();
            for (int i : no) names.add(all.get(i).from());
            List<String> some = new ArrayList<>(names).subList(0, Math.min(3, names.size()));
            b.append("The rest can wait: ").append(String.join(", ", some)).append(names.size() > 3 ? " and others. " : ". ");
        }
        if (!skipped.isEmpty()) b.append("I couldn't sum up what came from ").append(String.join(", ", skipped)).append(", so look at that yourself.");
        return b.toString().trim();
    }

    private static String sentence(String s) {
        return s.matches("(?s).*[.!?…]$") ? s : s + ".";
    }

    /** Buttons for up to four, those that need you first. */
    List<Hands.Choice> choices(List<Gmail.Letter> all, Map<Integer, Line> lines) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) if (lines != null && lines.containsKey(i) && lines.get(i).yes()) order.add(i);
        for (int i = 0; i < all.size(); i++) if (!order.contains(i)) order.add(i);
        List<Hands.Choice> out = new ArrayList<>();
        for (int i : order.subList(0, Math.min(4, order.size()))) out.add(choice(all.get(i)));
        return out;
    }

    private Hands.Choice choice(Gmail.Letter x) {
        return new Hands.Choice(x.from() + "\n" + (x.subject().isEmpty() ? "no subject" : x.subject().length() > 60 ? x.subject().substring(0, 60) + "…" : x.subject()), () -> one(x));
    }

    private void some(List<Gmail.Letter> all) {
        if (all.size() == 1 || all.get(0).at() - all.get(1).at() > 0 && all.stream().allMatch(x -> x.from().equals(all.get(0).from()))) {
            one(all.get(0));
            return;
        }
        List<Hands.Choice> list = new ArrayList<>();
        for (Gmail.Letter x : all) list.add(choice(x));
        ui.ask("I found " + all.size() + ". Which one?", list);
    }

    /** A short one in its own words, a long one summed up. */
    private void one(Gmail.Letter x) {
        last = x;
        lastAt = SystemClock.elapsedRealtime();
        String head = "From " + x.from() + ", " + Folks.when(x.at()) + (x.subject().isEmpty() ? "" : ", about " + x.subject().replaceFirst("(?i)^(?:(?:re|fwd?|aw): ?)+", "")) + ". ";
        String tail = x.attached() ? " There's an attachment." : "";
        if (x.body().length() <= SHORT) {
            ui.after(head + (x.body().isBlank() ? "There's no text in it." : sentence(x.body()).replace("[code]", "hidden, look in Gmail for it")) + tail, can(x, false));
            return;
        }
        int ticket = ui.wait("Reading it…");
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            String s = null;
            try {
                s = MailText.veil(Hermes.mail(app, new JSONObject().put("do", "one").put("mails", new JSONArray().put(json(x))), "1 email to sum up").getString("line"));
            } catch (IOException | JSONException | RuntimeException e) {
                Journal.put(app, "mail not summed up", "error", e.getClass().getSimpleName(), "why", e instanceof IOException ? e.getMessage() : null);
            }
            String got = s;
            main.post(() -> {
                if (!ui.waiting(ticket)) return;
                if (got == null || got.isBlank()) ui.after(head + "I can't reach your home computer to sum it up. It starts: " + cut(x.body(), SHORT) + tail, can(x, true));
                else ui.after(head + got + tail, can(x, true));
            });
        });
    }

    private static String cut(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n).replaceFirst("\\s+\\S*$", "") + "…";
    }

    private List<Hands.Choice> can(Gmail.Letter x, boolean more) {
        List<Hands.Choice> out = new ArrayList<>();
        if (takes(x)) out.add(new Hands.Choice("Reply", () -> answer(x, null)));
        if (more) out.add(new Hands.Choice("Read it to me", () -> ui.after(cut(x.body(), 2500), can(x, false))));
        out.add(new Hands.Choice("Open Gmail", () -> ui.open(gmail(), null)));
        return out;
    }

    private static boolean takes(Gmail.Letter x) {
        return x.answerTo() != null && !x.answerTo().matches("(?i).*(?:no-?_?reply|do-?not-?reply|donotreply|mailer-daemon|notifications?@).*");
    }

    /** Gmail has no way for another app to open one conversation. */
    private Intent gmail() {
        Intent app = c.getPackageManager().getLaunchIntentForPackage("com.google.android.gm");
        return app != null ? app : new Intent(Intent.ACTION_VIEW, Uri.parse("https://mail.google.com/"));
    }

    // ------------------------------------------------------------------ writing

    void answer(Gmail.Letter x, String body) {
        if (!takes(x)) {
            ui.say("That sender doesn't take replies.");
            return;
        }
        if (body == null) {
            ui.listenFor("What should it say?", a -> answer(x, a));
            return;
        }
        Draft d = new Draft();
        d.account = x.account();
        d.name = x.from();
        d.to = x.answerTo();
        // an answer that would go somewhere else than it came from is worth a look
        d.note = x.answerTo().equalsIgnoreCase(x.address()) ? null : "Careful: " + x.from() + " wrote from " + x.address() + ", but answers go to another address.";
        d.subject = x.subject().matches("(?i)re:.*") ? x.subject() : "Re: " + x.subject();
        d.answers = x;
        make(d, body);
    }

    private void write(String who, String about, String body) {
        if (who == null) {
            ui.listenFor("Who should it go to?", a -> write(name(a), about, body));
            return;
        }
        if (who.matches("(?i)me|myself")) {
            String own = sender();
            to("yourself", own == null ? Gmail.accounts(c).get(0).address() : own, about, body);
            return;
        }
        folks.whose(who, () -> {
            Map<String, String> all = new LinkedHashMap<>();               // address -> name
            for (People.Detail d : People.details(c, who, "email")) if (MailText.valid(d.value())) all.putIfAbsent(d.value().toLowerCase(Locale.ROOT), d.name());
            if (all.isEmpty()) from(who, found -> {
                // nobody in your contacts: whoever of that name has written to you, and you pick
                Map<String, String> past = new LinkedHashMap<>();
                for (Gmail.Letter x : found) if (x.address() != null && takes(x)) past.putIfAbsent(x.address().toLowerCase(Locale.ROOT), x.from());
                if (past.isEmpty()) ui.say("I don't have an email address for " + who + ".");
                else pick("There's no email address for " + who + " in your contacts, but this one wrote to you. Use it?", past, about, body);
            }, "I don't have an email address for " + who + ".");
            else if (all.size() == 1) to(all.values().iterator().next(), all.keySet().iterator().next(), about, body);
            else pick("Which one?", all, about, body);
        });
    }

    private void pick(String question, Map<String, String> all, String about, String body) {
        List<Hands.Choice> list = new ArrayList<>();
        for (Map.Entry<String, String> k : all.entrySet()) if (list.size() < 5) list.add(new Hands.Choice(k.getValue() + "\n" + k.getKey(), () -> to(k.getValue(), k.getKey(), about, body)));
        ui.ask(question, list);
    }

    private String sender() {
        String kept = c.getSharedPreferences("mail", 0).getString("from", null);
        List<Gmail.Account> all = Gmail.accounts(c);
        for (Gmail.Account a : all) if (a.address().equals(kept) || all.size() == 1) return a.address();
        return null;
    }

    private void to(String name, String address, String about, String body) {
        String from = sender();
        if (from == null) {
            List<Hands.Choice> list = new ArrayList<>();
            for (Gmail.Account a : Gmail.accounts(c)) {
                list.add(new Hands.Choice(a.address(), () -> {
                    c.getSharedPreferences("mail", 0).edit().putString("from", a.address()).apply();
                    to(name, address, about, body);
                }));
            }
            if (list.isEmpty()) ui.say(trouble("none"));
            else ui.ask("Which address should I send new emails from? I'll remember.", list);
            return;
        }
        if (body == null) {
            ui.listenFor(about == null ? "What should it say?" : "What should it say about " + about + "?", a -> to(name, address, about, a));
            return;
        }
        Draft d = new Draft();
        d.account = from;
        d.name = name;
        d.to = address;
        make(d, about == null ? body : "About " + about + ": " + body);
    }

    // ------------------------------------------------------------------ the draft

    /** What is on the draft's screen. */
    static final class Draft {
        String account, name, to, note, subject = "", body = "";
        Gmail.Letter answers;
    }

    private void make(Draft d, String say) {
        int ticket = ui.wait("Writing it…");
        ask(c, d, say, null, ok -> {
            if (!ui.waiting(ticket)) return;
            String who = d.name.equals("yourself") ? "yourself" : d.name;
            ui.open(DraftActivity.intent(c, d), ok ? "Here's your email to " + who + ". Look it over, and tap Send if you like it." : "Your home computer can't help me write right now, so these are just your own words. Look them over.");
        });
    }

    /** Writes or changes `d`. False when WiseOwl couldn't: then your own words are in it, or it is as it was. */
    static void ask(Context c, Draft d, String say, String now, Consumer<Boolean> then) {
        Context app = c.getApplicationContext();
        String me = app.getSharedPreferences("mail", 0).getString("me", "");
        Hermes.background(() -> {
            JSONObject got = null;
            try {
                JSONObject q = new JSONObject().put("do", "draft").put("say", say).put("me", me).put("to", d.name.equals("yourself") ? me : d.name);
                if (d.answers != null) q.put("original", json(d.answers));
                if (now != null) q.put("draft", now);
                got = Hermes.mail(app, q, now == null ? "a draft to write" : "a draft to change");
                if (got.optString("body").isBlank()) got = null;
            } catch (IOException | JSONException | RuntimeException e) {
                Journal.put(app, "draft not written", "error", e.getClass().getSimpleName(), "why", e instanceof IOException ? e.getMessage() : null);
            }
            JSONObject o = got;
            main.post(() -> {
                if (o != null) {
                    d.body = o.optString("body");
                    // Gmail keeps an answer in its conversation only under the same subject
                    if (d.answers == null && !o.optString("subject").isBlank()) d.subject = o.optString("subject");
                } else if (now == null) {
                    d.body = say.substring(0, 1).toUpperCase(Locale.US) + say.substring(1) + (me.isEmpty() ? "" : "\n\n" + me);
                    if (d.subject.isEmpty()) d.subject = cut(say, 40);
                }
                then.accept(o != null);
            });
        });
    }

    /** Words while a draft is open; false when they are about something else. */
    boolean draft(String heard) {
        if (!DraftActivity.open()) return false;
        String what = MailWords.change(heard);
        if (what == null) return false;
        Journal.put(c, "draft", "said", what.equals("send") || what.equals("drop") ? what : "change");
        if (what.equals("send")) ui.say("That one's yours: tap Send on the screen when you've read it.");
        else if (what.equals("drop")) {
            DraftActivity.drop();
            ui.say("Okay, I threw it away.");
        } else {
            int ticket = ui.wait("Changing it…");
            DraftActivity.change(what, ok -> {
                if (ui.waiting(ticket)) ui.say(ok ? "How's that?" : "I couldn't change it just now. You can type in it yourself.");
            });
        }
        return true;
    }
}
