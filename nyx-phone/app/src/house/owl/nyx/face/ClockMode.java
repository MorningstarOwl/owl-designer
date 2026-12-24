package house.owl.nyx.face;

/**
 * Alarm clock mode's state: whether she is a clock, and whether the clock has the whole screen or shares it with the
 * menu. No Android imports, so <code>tests/clock.sh</code> runs it on the desk.
 *
 * <p>The mode is a choice that stays until it is undone (HomeActivity saves it). The clock only shows in landscape:
 * upright she is herself, and turning the phone back brings the clock back. A tap splits the screen; a tap on the
 * clock, or nobody touching it for a while, gives the clock the whole screen again.
 */
public final class ClockMode {
    public enum Show { OFF, FULL, SPLIT }

    /** Left alone this long, the menu goes: longer on a page someone may be reading or setting something on. */
    static final long MENU_IDLE_MS = 30_000, PAGE_IDLE_MS = 45_000, MUSIC_IDLE_MS = 5 * 60_000;
    /** The pixel shift's reach (px) each way, and its two periods in minutes (coprime: about four days to repeat). */
    static final float SHIFT_X = 20, SHIFT_Y = 12;
    static final int PERIOD_X = 97, PERIOD_Y = 61;

    private boolean on, landscape, split;
    private long touched;

    public boolean on() {
        return on;
    }

    public Show show() {
        return !on || !landscape ? Show.OFF : split ? Show.SPLIT : Show.FULL;
    }

    /** Clock mode chosen or undone. It always starts as the full clock. */
    public void turn(boolean on) {
        this.on = on;
        split = false;
    }

    /** The phone was turned. The menu doesn't wait on the other side. */
    public void rotate(boolean landscape) {
        if (landscape != this.landscape) split = false;
        this.landscape = landscape;
    }

    /** A tap on the clock: the menu comes, or goes. */
    public void tap(long now) {
        split(!split, now);
    }

    public void split(boolean open, long now) {
        split = open && on && landscape;
        touched = now;
    }

    /** Any touch anywhere keeps the menu. */
    public void touch(long now) {
        touched = now;
    }

    /**
     * Once a second. `page` is the panel's page; `held` keeps it open (a picker is up, a stopwatch is being watched).
     * True if the menu just went.
     */
    public boolean tick(long now, String page, boolean held) {
        if (show() != Show.SPLIT) return false;
        if (held) {
            touched = now;
            return false;
        }
        if (now - touched < idleMs(page)) return false;
        split = false;
        return true;
    }

    static long idleMs(String page) {
        switch (page == null ? "" : page) {
            case "music":
                return MUSIC_IDLE_MS;
            case "clock":
            case "auto":
            case "transcript":
                return PAGE_IDLE_MS;
            default:
                return MENU_IDLE_MS;
        }
    }

    /** Where the picture sits this minute, so no pixel shows the same thing all night: {dx, dy}. */
    public static float[] shift(long minute) {
        return new float[]{(float) (SHIFT_X * Math.sin(2 * Math.PI * Math.floorMod(minute, (long) PERIOD_X) / PERIOD_X)),
                (float) (SHIFT_Y * Math.sin(2 * Math.PI * Math.floorMod(minute, (long) PERIOD_Y) / PERIOD_Y))};
    }
}
