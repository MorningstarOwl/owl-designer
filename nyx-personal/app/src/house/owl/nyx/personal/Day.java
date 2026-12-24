package house.owl.nyx.personal;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.provider.CalendarContract;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import house.owl.nyx.brain.CalWords;
import house.owl.nyx.brain.CalWords.Event;
import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Say;

/** Your calendar: reading it out, and adding, moving or removing one thing after your tap on a card. */
final class Day {
    private final Context c;
    private final Hands.Ui ui;

    Day(Context c, Hands.Ui ui) {
        this.c = c;
        this.ui = ui;
    }

    void run(Move m, String heard) {
        if (!Cal.allowed(c)) {
            ui.allow(heard, Cal.NEEDS);
            return;
        }
        LocalDateTime now = PhoneClock.now();
        LocalDate from = date(m, "from"), to = date(m, "to");
        String part = m.str("part");
        switch (m.str("action")) {
            case "read" -> {
                List<Event> all = Cal.between(c, from, to);
                Journal.put(c, "calendar read", "events", all.size());
                ui.say(CalWords.agenda(all, from, to, part, now));
            }
            case "free" -> {
                LocalTime at = m.str("time") == null ? null : LocalTime.parse(m.str("time")), until = m.str("until") == null ? null : LocalTime.parse(m.str("until"));
                ui.say(CalWords.free(Cal.between(c, from, to), from, to, part, at, until, now));
            }
            case "next" -> {
                for (Event e : Cal.between(c, now.toLocalDate(), now.toLocalDate().plusDays(60))) {
                    if (e.allDay() || !e.start().isAfter(now)) continue;
                    ui.say(CalWords.about(e, now));
                    return;
                }
                ui.say("There's nothing coming up in the next two months.");
            }
            case "when" -> {
                List<Event> all = Cal.find(c, m.str("what"), from, to, null, now);
                Journal.put(c, "calendar find", "events", all.size());
                if (all.isEmpty()) ui.say("I don't see " + quoted(m.str("what")) + " on your calendar" + (from != null && from.equals(to) ? " " + CalWords.day(from, now.toLocalDate()) : "") + ".");
                else ui.say(CalWords.about(all.get(0), now) + (all.size() > 1 ? " There's another " + CalWords.day(all.get(1).start().toLocalDate(), now.toLocalDate()) + "." : ""));
            }
            case "add" -> add(m, 0);
            case "choose" -> choose("Which calendar should I add things to?", b -> ui.say("Okay, " + b.name() + " from now on."));
            case "move", "remove" -> pick(m);
            default -> ui.think(heard, Hermes.ready(c));
        }
    }

    private static String quoted(String what) {
        return what == null ? "that" : "“" + what + "”";
    }

    private static LocalDate date(Move m, String k) {
        return m.str(k) == null ? null : LocalDate.parse(m.str(k));
    }

    // ------------------------------------------------------------------ adding

    private void add(Move m, int asked) {
        if (asked > 3) {
            ui.say("I'm not getting it. You can add it in your calendar.");
            return;
        }
        boolean all = Boolean.TRUE.equals(m.args.get("all_day"));
        if (m.str("title") == null) {
            ui.listenFor("What should I call it?", a -> {
                String t = a.strip().replaceAll("[.!?]+$", "");
                if (!t.isEmpty()) m.arg("title", t.substring(0, 1).toUpperCase(Locale.US) + t.substring(1));
                add(m, asked + 1);
            });
        } else if (m.str("from") == null) {
            ui.listenFor("What day, and what time?", a -> {
                CalWords.fill(m, a, PhoneClock.now());
                add(m, asked + 1);
            });
        } else if (m.str("time") == null && !all) {
            ui.listenFor("What time? Or say, all day.", a -> {
                CalWords.fill(m, a, PhoneClock.now());
                add(m, asked + 1);
            });
        } else {
            book(m, all);
        }
    }

    private void book(Move m, boolean all) {
        long kept = c.getSharedPreferences("calendar", 0).getLong("book", -1);
        List<Cal.Book> books = Cal.books(c);
        for (Cal.Book b : books) {
            if (b.id() == kept || books.size() == 1) {
                card(m, all, b);
                return;
            }
        }
        choose("Which calendar should I add things to? I'll remember.", b -> card(m, all, b));
    }

    /** Every calendar you can see and she can add to, each account's own first. */
    void choose(String question, java.util.function.Consumer<Cal.Book> then) {
        List<Cal.Book> books = Cal.books(c);
        if (books.isEmpty()) {
            ui.say("There's no calendar on this phone that I can add to.");
            return;
        }
        books.sort((x, y) -> Boolean.compare(y.primary(), x.primary()));
        List<Hands.Choice> list = new ArrayList<>();
        for (Cal.Book b : books.subList(0, Math.min(6, books.size()))) {
            list.add(new Hands.Choice(b.name() + (b.name().equals(b.account()) ? "" : "\n" + b.account()), () -> {
                c.getSharedPreferences("calendar", 0).edit().putLong("book", b.id()).apply();
                then.accept(b);
            }));
        }
        ui.ask(question, list);
    }

    private void card(Move m, boolean all, Cal.Book b) {
        LocalDate day = date(m, "from");
        int mins = m.args.get("minutes") instanceof Integer n ? n : 60;
        LocalDateTime start = all ? day.atStartOfDay() : day.atTime(LocalTime.parse(m.str("time"))), end = all ? start.plusDays(1) : start.plusMinutes(mins);
        String title = m.str("title"), when = CalWords.day(day, PhoneClock.now().toLocalDate()) + (all ? "" : " at " + Say.clock(start.toLocalTime()));
        ui.review("Add " + title + ", " + when + "?" + clash(start, end, all, -1), title + "\n" + CalWords.card(start, end, all) + "\n\n" + b.name()
                + (all ? "" : ", reminder " + Cal.REMIND_MINUTES + " minutes before"), "Add", () -> put(b, title, start, end, all, when));
    }

    private void put(Cal.Book b, String title, LocalDateTime start, LocalDateTime end, boolean all, String when) {
        long id = Cal.add(c, b.id(), title, start, end, all);
        boolean there = id > 0 && Cal.has(c, id, start.toLocalDate());
        Journal.put(c, "calendar add", "ok", there, "google", b.google());
        if (!there) {
            ui.say("Your calendar wouldn't take it.");
            return;
        }
        Cal.send(c, b);
        String line = title + " is on your calendar " + when + "." + (b.google() ? " Google Calendar can take a minute to show it." : "");
        if (Cal.books(c).size() == 1) ui.say(line);
        else ui.after(line, List.of(new Hands.Choice("Wrong calendar", () -> choose("Which one should it be on?", other -> {
            if (other.id() == b.id()) {
                ui.say("That's where it is.");
                return;
            }
            // the new one first, so a refusal can't lose it
            long to = Cal.add(c, other.id(), title, start, end, all);
            boolean moved = to > 0 && Cal.has(c, to, start.toLocalDate()) && Cal.remove(c, id);
            if (!moved && to > 0) Cal.remove(c, to);                // never two of them
            Journal.put(c, "calendar switched", "ok", moved);
            Cal.send(c, b);
            Cal.send(c, other);
            ui.say(moved ? "Moved to " + other.name() + ". I'll use that one from now on." : "That calendar wouldn't take it.");
        }))));
    }

    private String clash(LocalDateTime start, LocalDateTime end, boolean all, long but) {
        if (all) return "";
        for (Event e : Cal.between(c, start.toLocalDate(), end.toLocalDate()))
            if (!e.allDay() && e.id() != but && e.start().isBefore(end) && e.end().isAfter(start)) return " You also have " + e.name() + " then.";
        return "";
    }

    // ------------------------------------------------------------------ moving and removing

    private void pick(Move m) {
        LocalDateTime now = PhoneClock.now();
        LocalDate on = date(m, "on"), to = date(m, "on_to");
        LocalTime at = m.str("at") == null ? null : LocalTime.parse(m.str("at"));
        // "my 3 o'clock" is today's, or else the next one
        List<Event> all = at != null && on == null && m.str("what") == null ? Cal.find(c, null, now.toLocalDate(), null, at, now) : List.of();
        if (all.isEmpty()) all = Cal.find(c, m.str("what"), on, to, at, now);
        Journal.put(c, "calendar find", "events", all.size(), "for", m.str("action"));
        if (all.isEmpty()) {
            ui.say("I can't find " + (m.str("what") != null ? quoted(m.str("what")) : "anything") + (at != null ? " at " + Say.clock(at) : "") + " on your calendar"
                    + (on != null ? " " + CalWords.day(on, now.toLocalDate()) : "") + ".");
        } else if (all.size() == 1) {
            change(m, all.get(0), 0);
        } else {
            List<Hands.Choice> list = new ArrayList<>();
            for (Event e : all.subList(0, Math.min(5, all.size())))
                list.add(new Hands.Choice(e.name() + "\n" + CalWords.card(e.start(), e.end(), e.allDay()).replace("\n", ", "), () -> change(m, e, 0)));
            ui.ask("Which one?", list);
        }
    }

    private void change(Move m, Event e, int asked) {
        String no = Cal.hands_off(c, e);
        if (no != null) {
            Journal.put(c, "calendar left alone", "repeats", e.repeats());
            ui.ask(no, List.of(new Hands.Choice("Open it", () -> ui.open(new Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id()))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin()), null))));
            return;
        }
        LocalDate today = PhoneClock.now().toLocalDate();
        if (m.str("action").equals("remove")) {
            ui.review("Take " + e.name() + " off your calendar?", e.name() + "\n" + CalWords.card(e.start(), e.end(), e.allDay()), "Remove", () -> {
                boolean ok = Cal.remove(c, e.id());
                Journal.put(c, "calendar remove", "ok", ok);
                ui.say(ok ? "Gone." : "Your calendar wouldn't let me.");
            });
            return;
        }
        LocalDate day = date(m, "to_day");
        LocalTime time = m.str("to_time") == null ? null : LocalTime.parse(m.str("to_time"));
        Integer by = m.args.get("by") instanceof Integer n ? n : null;
        if (day == null && time == null && by == null) {
            if (asked > 1) ui.say("I'm not getting it. You can move it in your calendar.");
            else ui.listenFor("Move it to when?", a -> {
                CalWords.fill(m, a, PhoneClock.now());
                change(m, e, asked + 1);
            });
            return;
        }
        if (time != null && !e.allDay() && !Boolean.TRUE.equals(m.args.get("sure"))) time = CalWords.near(time, e.start().toLocalTime());
        boolean all = e.allDay() && time == null && (by == null || by % 1440 == 0);
        LocalDateTime start = by != null ? e.start().plusMinutes(by) : (day != null ? day : e.start().toLocalDate()).atTime(time != null ? time : e.start().toLocalTime());
        LocalDateTime end = e.allDay() && !all ? start.plusHours(1) : start.plus(java.time.Duration.between(e.start(), e.end()));
        ui.review("Move " + e.name() + " to " + CalWords.day(start.toLocalDate(), today).replaceFirst("^on ", "") + (all ? "" : " at " + Say.clock(start.toLocalTime())) + "?" + clash(start, end, all, e.id()),
                e.name() + "\nWas: " + CalWords.card(e.start(), e.end(), e.allDay()).replace("\n", ", ") + "\nNow: " + CalWords.card(start, end, all).replace("\n", ", "), "Move", () -> {
                    boolean ok = Cal.move(c, e, start, end, all);
                    Journal.put(c, "calendar move", "ok", ok);
                    ui.say(ok ? "Moved." : "Your calendar wouldn't let me.");
                });
    }
}
