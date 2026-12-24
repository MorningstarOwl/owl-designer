package house.owl.nyx.personal;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.CalendarContract.Reminders;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import house.owl.nyx.brain.CalWords;
import house.owl.nyx.brain.CalWords.Event;

/**
 * The phone's shared calendar store: every calendar that is synced to the phone and switched on. She reads what Android
 * lets any calendar app read, and changes only single events of yours, each after a tap on a card (Hands).
 */
final class Cal {
    static final String[] NEEDS = {Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR};
    static final int REMIND_MINUTES = 30;

    private Cal() {
    }

    static boolean allowed(Context c) {
        for (String n : NEEDS) if (c.checkSelfPermission(n) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    record Book(long id, String name, String account, String type, boolean primary) {
        boolean google() {
            return "com.google".equals(type);
        }
    }

    private static LocalDateTime local(long ms, boolean allDay) {
        // an all-day event is kept as midnights in UTC, wherever you are
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), allDay ? ZoneOffset.UTC : ZoneId.systemDefault());
    }

    private static long ms(LocalDateTime t, boolean allDay) {
        return t.atZone(allDay ? ZoneOffset.UTC : ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** What is on, from the first day to the last, both included, in order; the same thing in two calendars once. */
    static List<Event> between(Context c, LocalDate from, LocalDate to) {
        List<Event> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        LocalDateTime a = from.atStartOfDay(), z = to.plusDays(1).atStartOfDay();
        Uri.Builder u = Instances.CONTENT_URI.buildUpon();
        // a day more on both sides, for the all-day ones; the exact cut is below
        ContentUris.appendId(u, ms(a, false) - 86_400_000L);
        ContentUris.appendId(u, ms(z, false) + 86_400_000L);
        try (Cursor q = c.getContentResolver().query(u.build(), new String[]{Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY,
                Instances.EVENT_LOCATION, Instances.RRULE, Instances.SELF_ATTENDEE_STATUS, Instances.STATUS, Instances.RDATE}, Instances.VISIBLE + "=1", null, Instances.BEGIN)) {
            while (q != null && q.moveToNext()) {
                if (q.getInt(7) == Attendees.ATTENDEE_STATUS_DECLINED || !q.isNull(8) && q.getInt(8) == Events.STATUS_CANCELED) continue;
                boolean all = q.getInt(4) != 0;
                LocalDateTime s = local(q.getLong(1), all), e = local(q.getLong(2), all);
                if (!s.isBefore(z) || (e.isEqual(s) ? s.isBefore(a) : !e.isAfter(a))) continue;
                if (!seen.add((q.getString(3) + "|" + s + "|" + e).toLowerCase(Locale.ROOT))) continue;
                out.add(new Event(q.getLong(0), q.getLong(1), q.getString(3), s, e, all, q.getString(5), q.getString(6) != null || q.getString(9) != null, false));
            }
        }
        out.sort((x, y) -> x.start().equals(y.start()) ? Boolean.compare(y.allDay(), x.allDay()) : x.start().compareTo(y.start()));
        return out;
    }

    /** The events that answer to those words, day and time; a repeating one only once, at its next time. */
    static List<Event> find(Context c, String what, LocalDate from, LocalDate to, java.time.LocalTime at, LocalDateTime now) {
        LocalDate a = from == null ? now.toLocalDate() : from, z = to != null ? to : from != null ? from : a.plusYears(1);
        List<Event> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Event e : between(c, a, z)) {
            if (!CalWords.called(e.title(), what)) continue;
            if (at != null && (e.allDay() || !e.start().toLocalTime().equals(at) && !(at.getHour() < 12 && e.start().toLocalTime().equals(at.plusHours(12)))
                    && !(at.getHour() >= 12 && e.start().toLocalTime().equals(at.minusHours(12))))) continue;
            if (from == null && !e.end().isAfter(now)) continue;
            if (seen.add(e.id())) out.add(e);
        }
        return out;
    }

    /** Why she shouldn't change this one herself, or null when she may. */
    static String hands_off(Context c, Event e) {
        if (e.repeats()) return "That one repeats, so it's safer to change it in your calendar.";
        String owner = null;
        try (Cursor q = c.getContentResolver().query(ContentUris.withAppendedId(Events.CONTENT_URI, e.id()),
                new String[]{Events.CALENDAR_ACCESS_LEVEL, Events.OWNER_ACCOUNT, Events.ORIGINAL_ID}, null, null, null)) {
            if (q == null || !q.moveToFirst()) return "I can't get at that one.";
            if (q.getInt(0) < Calendars.CAL_ACCESS_CONTRIBUTOR) return "That's in a calendar I can only read.";
            owner = q.getString(1);
            if (!q.isNull(2)) return "That one is part of a series, so it's safer to change it in your calendar.";
        }
        try (Cursor q = c.getContentResolver().query(Attendees.CONTENT_URI, new String[]{Attendees.ATTENDEE_EMAIL}, Attendees.EVENT_ID + "=?", new String[]{"" + e.id()}, null)) {
            while (q != null && q.moveToNext())
                if (q.getString(0) != null && !q.getString(0).equalsIgnoreCase(owner)) return "Other people are invited to that one, and they'd be told. Change it in your calendar.";
        }
        return null;
    }

    /** The calendars she could add to. */
    static List<Book> books(Context c) {
        List<Book> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(Calendars.CONTENT_URI, new String[]{Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.IS_PRIMARY,
                Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_TYPE}, Calendars.VISIBLE + "=1 AND " + Calendars.CALENDAR_ACCESS_LEVEL + ">=" + Calendars.CAL_ACCESS_CONTRIBUTOR, null, Calendars._ID)) {
            while (q != null && q.moveToNext())
                out.add(new Book(q.getLong(0), q.getString(1), q.getString(2), q.getString(5), q.getInt(3) != 0 || q.getString(2) != null && q.getString(2).equals(q.getString(4))));
        }
        return out;
    }

    /** Is it really there? What the calendar says, not what the insert said. */
    static boolean has(Context c, long id, LocalDate day) {
        Uri.Builder u = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, ms(day.atStartOfDay(), false) - 86_400_000L);
        ContentUris.appendId(u, ms(day.plusDays(1).atStartOfDay(), false) + 86_400_000L);
        try (Cursor q = c.getContentResolver().query(u.build(), new String[]{Instances.EVENT_ID}, Instances.EVENT_ID + "=? AND " + Instances.VISIBLE + "=1", new String[]{"" + id}, null)) {
            return q != null && q.moveToFirst();
        }
    }

    /** Asks Android to send the change to Google now: the Google Calendar app only shows what has been there and back. */
    static void send(Context c, Book b) {
        if (!b.google()) return;
        try {
            android.os.Bundle x = new android.os.Bundle();
            x.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
            x.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true);
            x.putBoolean(ContentResolver.SYNC_EXTRAS_UPLOAD, true);
            ContentResolver.requestSync(new android.accounts.Account(b.account(), b.type()), "com.android.calendar", x);
        } catch (RuntimeException e) {
            Journal.put(c, "calendar sync refused", "error", e.getClass().getSimpleName());
        }
    }

    static long add(Context c, long book, String title, LocalDateTime start, LocalDateTime end, boolean allDay) {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(Events.CALENDAR_ID, book);
        v.put(Events.TITLE, title);
        v.put(Events.DTSTART, ms(start, allDay));
        v.put(Events.DTEND, ms(end, allDay));
        v.put(Events.ALL_DAY, allDay ? 1 : 0);
        v.put(Events.EVENT_TIMEZONE, allDay ? "UTC" : ZoneId.systemDefault().getId());
        Uri u = r.insert(Events.CONTENT_URI, v);
        if (u == null) return -1;
        long id = ContentUris.parseId(u);
        if (!allDay) {
            ContentValues m = new ContentValues();
            m.put(Reminders.EVENT_ID, id);
            m.put(Reminders.MINUTES, REMIND_MINUTES);
            m.put(Reminders.METHOD, Reminders.METHOD_ALERT);
            r.insert(Reminders.CONTENT_URI, m);
        }
        return id;
    }

    static boolean move(Context c, Event e, LocalDateTime start, LocalDateTime end, boolean allDay) {
        ContentValues v = new ContentValues();
        v.put(Events.DTSTART, ms(start, allDay));
        v.put(Events.DTEND, ms(end, allDay));
        v.put(Events.ALL_DAY, allDay ? 1 : 0);
        v.put(Events.EVENT_TIMEZONE, allDay ? "UTC" : ZoneId.systemDefault().getId());
        return c.getContentResolver().update(ContentUris.withAppendedId(Events.CONTENT_URI, e.id()), v, null, null) == 1;
    }

    static boolean remove(Context c, long id) {
        return c.getContentResolver().delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null) == 1;
    }
}
