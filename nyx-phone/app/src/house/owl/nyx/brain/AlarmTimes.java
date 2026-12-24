package house.owl.nyx.brain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.regex.Pattern;

/**
 * An alarm's days and next time, how long it snoozes, and the words that answer one. No Android imports
 * (tests/clock.sh). Days are bits: Monday 1, Tuesday 2 ... Sunday 64; 0 is an alarm that rings once.
 */
public final class AlarmTimes {
    public static final int ONCE = 0, WEEKDAYS = 31, WEEKENDS = 96, EVERY_DAY = 127;
    public static final int SNOOZE_MIN = 9;
    /** Rung out this many times in a row with nobody answering, it gives up. */
    public static final int UNANSWERED_MAX = 3;
    private static final String[] NAMES = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private AlarmTimes() {
    }

    /** The next time `minute` (after midnight) comes round on one of `days`, after nowMs. */
    public static long next(int minute, int days, long nowMs, ZoneId zone) {
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        LocalTime t = LocalTime.of(minute / 60, minute % 60);
        for (int i = 0; ; i++) {
            LocalDate d = today.plusDays(i);
            if ((days & EVERY_DAY) != 0 && (days & bit(d)) == 0) continue;
            long at = ZonedDateTime.of(d, t, zone).toInstant().toEpochMilli();
            if (at > nowMs) return at;
        }
    }

    private static int bit(LocalDate d) {
        return 1 << (d.getDayOfWeek().getValue() - 1);
    }

    public static int minute(long atMs, ZoneId zone) {
        LocalTime t = Instant.ofEpochMilli(atMs).atZone(zone).toLocalTime();
        return t.getHour() * 60 + t.getMinute();
    }

    /** "Once", "Weekdays", "Every day", "Mon, Wed". */
    public static String name(int days) {
        switch (days & EVERY_DAY) {
            case ONCE: return "Once";
            case WEEKDAYS: return "Weekdays";
            case WEEKENDS: return "Weekends";
            case EVERY_DAY: return "Every day";
            default:
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 7; i++) if ((days >> i & 1) != 0) b.append(b.length() > 0 ? ", " : "").append(NAMES[i]);
        return b.toString();
    }

    /** "every weekday", "on weekends", "every Monday and Friday": as she says it after a time. */
    public static String spoken(int days) {
        switch (days & EVERY_DAY) {
            case ONCE: return "";
            case WEEKDAYS: return "every weekday";
            case WEEKENDS: return "on weekends";
            case EVERY_DAY: return "every day";
            default:
        }
        if (Integer.bitCount(days & EVERY_DAY) == 6) {
            int not = Integer.numberOfTrailingZeros(~days & EVERY_DAY);
            return "every day except " + java.time.DayOfWeek.of(not + 1).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US);
        }
        StringBuilder b = new StringBuilder("every ");
        int left = Integer.bitCount(days & EVERY_DAY);
        for (int i = 0; i < 7; i++) {
            if ((days >> i & 1) == 0) continue;
            b.append(java.time.DayOfWeek.of(i + 1).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US));
            left--;
            b.append(left > 1 ? ", " : left == 1 ? " and " : "");
        }
        return b.toString();
    }

    /** next(), passing over the dates in `skip` ("cancel tomorrow's alarm"). */
    public static long next(int minute, int days, long nowMs, ZoneId zone, java.util.Collection<String> skip) {
        long at = next(minute, days, nowMs, zone);
        while (skip.contains(Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString())) at = next(minute, days, at, zone);
        return at;
    }

    /** What's said to an alarm that just rang. STOP only counts while it's being answered; UP and SNOOZE while it snoozes. */
    public enum Word { STOP, UP, SNOOZE }

    private static final String LEAD = "^(?:(?:oh|okay|ok|um|uh|yes|yeah|no|alright|all right|please|hey|good morning|can you|let me|let's)[, ]+)*";
    private static final String TAIL = "(?:[, ]+(?:please|thanks|thank you|nyx|now|already))*$";
    private static final Pattern UP = Pattern.compile(LEAD + "(?:i'?m|i am) (?:up|awake)" + TAIL);
    private static final Pattern SNOOZE = Pattern.compile(LEAD + "(?:snooze(?: it| the alarm| that| my alarm)?(?: for)?(?: another)?(?: (?:\\w+|an|half an) (?:more )?(?:minutes?|hours?))?"
            + "|(?:(?:just|give me|a few|five|ten|nine|\\d+|some)[ ]*)+more (?:minutes|time)|let me sleep(?: in)?|not yet"
            + "|(?:it's |s )?(?:news|snooze|snoozed|snows|sneeze) for (?:another )?\\w+ (?:more )?minutes)" + TAIL);    // as it's sometimes heard
    private static final Pattern STOP = Pattern.compile(LEAD + "(?:(?:stop|cancel|dismiss|end|kill|silence|turn off|shut off)"
            + "(?: (?:it|that|the alarm|my alarm|this alarm|alarm))?|turn (?:it|that|the alarm|my alarm) off|shut up|quiet|be quiet"
            + "|hush|enough|that's enough|alarm off|off)" + TAIL);

    /** `t` as Rules.clean() leaves it; null when it's about something else. */
    public static Word word(String t) {
        if (UP.matcher(t).find()) return Word.UP;
        if (SNOOZE.matcher(t).find()) return Word.SNOOZE;
        if (STOP.matcher(t).find()) return Word.STOP;
        return null;
    }
}
