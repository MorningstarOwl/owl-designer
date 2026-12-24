package house.owl.nyx.face;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * When the clock comes on by itself, and when Nyx comes back. No Android imports (tests/clock.sh).
 *
 * <p>It acts on the two moments, not on the hours between them: at the first the clock comes on, at the second she
 * comes back, and whatever anyone chooses in between stands until the next one. Off to begin with.
 */
public final class ClockSchedule {
    public static final int NEVER = -1;

    /** Whether it's used at all; minutes after midnight for each moment (`to` may be NEVER: the clock stays). */
    public boolean on;
    public int from = 22 * 60, to = 7 * 60;
    /** The last moment acted on (epoch ms): an earlier or equal one is done with. */
    public long handled;

    /** Something was changed: only moments still ahead count, so a change never flips the screen under a finger. */
    public void changed(long nowMs) {
        handled = nowMs;
    }

    /** What the latest moment that hasn't been acted on asks for: true the clock, false Nyx, null nothing. */
    public Boolean due(long nowMs, ZoneId zone) {
        long clock = last(from, nowMs, zone), nyx = last(to, nowMs, zone);
        if (!on || from == to || Math.max(clock, nyx) <= handled) return null;
        return clock > nyx;
    }

    /** The next moment ahead (epoch ms): the clock's, or hers (Long.MAX_VALUE: never). */
    public long next(boolean clock, long nowMs, ZoneId zone) {
        int minute = clock ? from : to;
        if (minute == NEVER) return Long.MAX_VALUE;
        LocalDate d = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        for (int i = 0; ; i++) {
            long t = at(d.plusDays(i), minute, zone);
            if (t > nowMs) return t;
        }
    }

    private static long last(int minute, long nowMs, ZoneId zone) {
        if (minute == NEVER) return Long.MIN_VALUE;
        LocalDate d = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        for (int i = 0; ; i++) {
            long t = at(d.minusDays(i), minute, zone);
            if (t <= nowMs) return t;
        }
    }

    private static long at(LocalDate d, int minute, ZoneId zone) {
        return ZonedDateTime.of(d, java.time.LocalTime.of(minute / 60, minute % 60), zone).toInstant().toEpochMilli();
    }
}
