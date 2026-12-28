package house.owl.nyx.face;

/**
 * How dim the bedside clock is, from the hour, the room and the alarm. No Android imports, so <code>tests/kiosk-exam.sh</code>
 * runs it on the desk.
 */
public final class NightLight {
    /** Bright, night hours with a light on, dark. */
    public static final int BRIGHT = 0, EVENING = 1, DARK = 2;
    /** From an alarm's time on, the clock is one you can read with your eyes half open. */
    static final long WOKEN_MS = 10 * 60_000;

    private NightLight() {
    }

    /** `from` and `to` in minutes after midnight; the hours may go past midnight. The same twice: no night hours. */
    static boolean night(int minute, int from, int to) {
        return from <= to ? minute >= from && minute < to : minute >= from || minute < to;
    }

    /** `alarm`: when the last one was due (0: none). `sees`: there is a light sensor. `black`: the room is dark. */
    public static int level(long now, int minute, int from, int to, long alarm, boolean sees, boolean black) {
        if (alarm > 0 && now >= alarm && now - alarm < WOKEN_MS) return BRIGHT;
        if (black) return DARK;
        return !night(minute, from, to) ? BRIGHT : sees ? EVENING : DARK;
    }

    /** A made-up room, for tests; null for what the sensor says. */
    public static void pretend(Ambient room, Float lux) {
        room.force = lux;
    }

    /** The screen's brightness, 0 to 1, or -1 for the phone's own. With buttons to find, it is never the darkest. */
    public static float brightness(int level, boolean buttons) {
        float b = level == DARK ? .02f : level == EVENING ? .1f : -1;
        return buttons && b >= 0 ? Math.max(b, .15f) : b;
    }
}
