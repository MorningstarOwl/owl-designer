package house.owl.nyx.brain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.Locale;

/** Times, dates and lengths the way she says them (TextNorm turns "6:30 AM" and "11th" into words). */
public final class Say {
    private Say() {
    }

    /** 8 minutes, 1 hour and 30 minutes, 45 seconds, 2 minutes and 5 seconds. */
    public static String length(long seconds) {
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(unit(h, "hour"));
        if (m > 0) b.append(b.length() > 0 ? " and " : "").append(unit(m, "minute"));
        if (s > 0 && h == 0) b.append(b.length() > 0 ? " and " : "").append(unit(s, "second"));
        if (b.length() == 0) b.append("no time at all");
        return b.toString();
    }

    private static String unit(long n, String u) {
        return n + " " + u + (n == 1 ? "" : "s");
    }

    /** About how long is left, rounded the way people say it: "3 minutes and 10 seconds", "about 2 hours". */
    public static String left(long ms) {
        long s = Math.max(0, (ms + 999) / 1000);
        if (s >= 3600) return length((s + 30) / 60 * 60);          // to the minute
        if (s >= 600) return length((s + 30) / 60 * 60);
        return length(s);
    }

    /** 6:30 AM, 7 PM, 12 PM → "noon", 12 AM → "midnight". */
    public static String clock(LocalTime t) {
        int h = t.getHour(), m = t.getMinute();
        if (m == 0 && h == 12) return "noon";
        if (m == 0 && h == 0) return "midnight";
        int h12 = h % 12 == 0 ? 12 : h % 12;
        String ap = h < 12 ? "AM" : "PM";
        return m == 0 ? h12 + " " + ap : String.format(Locale.US, "%d:%02d %s", h12, m, ap);
    }

    /** "6:30 AM", "6:30 AM tomorrow", "7 PM on Friday". */
    public static String when(LocalDateTime at) {
        LocalDate today = LocalDate.now();
        String c = clock(at.toLocalTime());
        if (at.toLocalDate().equals(today)) return c;
        if (at.toLocalDate().equals(today.plusDays(1))) return c + " tomorrow";
        if (!at.toLocalDate().isBefore(today.plusDays(7))) return c + " next " + at.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US);
        return c + " on " + at.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US);
    }

    /** "today", "tomorrow", "on Friday", "next Friday". */
    public static String day(LocalDate d) {
        LocalDate today = LocalDate.now();
        if (d.equals(today)) return "today";
        if (d.equals(today.plusDays(1))) return "tomorrow";
        return (d.isBefore(today.plusDays(7)) ? "on " : "next ") + d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US);
    }

    /** Friday, December 11th. */
    public static String date(LocalDate d) {
        int n = d.getDayOfMonth();
        String suf = n % 100 >= 11 && n % 100 <= 13 ? "th" : n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th";
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US) + ", "
                + d.getMonth().getDisplayName(TextStyle.FULL, Locale.US) + " " + n + suf;
    }
}
