package house.owl.nyx.face;

/**
 * The room's light, turned into "is it dark in here or not". No Android imports, so <code>tests/ambient.sh</code>
 * runs it on the desk.
 *
 * <p><b>Why not absolute lux.</b> On this phone, in this stand, a lit room reads 6 lux and the dark reads 0: the
 * whole usable range is six counts, quantised, with the screen's own light in the reading. Absolute thresholds
 * tuned to what a person would call "a lit room" would leave her dimmed all day. So this asks a question the
 * sensor can actually answer: <em>did the light just go out, and is there a light on now?</em>
 *
 * <p><b>How.</b> It keeps a reference level — what the room was like while she was bright — as a low-pass of the
 * readings (about ten minutes). The light being switched off is a fast, large fall below that reference: she
 * dims, and the reference <em>freezes</em> while she is dim, so a dark room stays dim instead of slowly
 * "becoming" its own reference. A light coming back on is a rise above it, and undims her. Gradual dusk keeps
 * the reference with it and does not dim her at all: the clock's night hours are for that, this is for the
 * moment the room goes dark.
 *
 * <p>Holds and a deadband keep transients out of it: a hand or a shadow on the sensor must hold for
 * {@link #DARKEN_HOLD_MS} of darkness before she dims, and a car's headlights must hold for
 * {@link #BRIGHTEN_HOLD_MS} before she comes back up. A plainly bright room ({@link #ABS_BRIGHT_LUX}) always
 * undims, whatever the reference says.
 *
 * <p>The alarm clock asks a second, simpler question ({@link #black}): is there no light at all? A clock may be dim
 * in a black room however slowly it got there, so a dusk counts for it.
 */
public final class Ambient {
    /** The most the room alone dims her by: past this the clock's night hours take over (1.0 = asleep). */
    static final float MAX_DIM = 0.55f;
    /** Darker than this fraction of the reference: the light went out. */
    static final float DARK_RATIO = 0.25f;
    /** Brighter than this fraction of the reference: a light is on. */
    static final float LIT_RATIO = 0.6f;
    /** A room this bright is lit by any standard; no reference needed. */
    static final float ABS_BRIGHT_LUX = 120f;
    /** Going dark must hold this long: a shadow or a hand crossing the sensor is not the room. */
    static final long DARKEN_HOLD_MS = 3000;
    /** Coming back up holds longer: a headlight sweeping the wall is not a light switch. */
    static final long BRIGHTEN_HOLD_MS = 4000;
    /** The reference's time constant while she is bright: ten minutes of the room as it is. */
    static final double REF_TAU_S = 600;
    /** Rises fast: a room that came up to a lamp is the room now, in about half a minute. */
    static final double RISE_TAU_S = 30;
    private static final float ALPHA = 0.5f;              // the reading's own low-pass, on log10(lux + 1)

    /** A test's own reading (<code>face ambient LUX</code>), whatever the sensor says; null: the sensor. */
    volatile Float force;
    /** Runtime kill switch: <code>face ambient off</code> stops the dim at once; the sensor keeps feeding it. */
    volatile boolean enabled = true;

    private volatile boolean present, dark;
    private volatile float lux = -1f, filtered = -1f, ref = -1f;
    private long lastSample;
    private boolean candidate;
    private long candidateSince;

    /** No light at all, for the clock: below the first within a minute, and back above the second within seconds. */
    static final float BLACK_LUX = 1f, NOT_BLACK_LUX = 2f;
    static final long BLACK_HOLD_MS = 60_000, NOT_BLACK_HOLD_MS = 4000;
    private boolean black, blackReading, blackSeen;
    private long blackChanged;

    /** One light reading in lux, with a monotonic timestamp (SystemClock.elapsedRealtime). */
    public synchronized void sample(float reading, long nowMs) {
        if (Float.isNaN(reading)) return;
        present = true;
        lux = Math.max(0f, reading);
        float l = (float) Math.log10(lux + 1);
        filtered = filtered < 0 ? l : ALPHA * filtered + (1 - ALPHA) * l;

        Float f = force;
        seeBlack(f != null ? f : lux, nowMs, f != null);
        if (f != null) {                                  // a test asks for a value: no filter, no hold
            float fl = (float) Math.log10(Math.max(0f, f) + 1);
            apply(fl, nowMs, true);
            lastSample = nowMs;
            return;
        }
        apply(filtered, nowMs, false);
        lastSample = nowMs;
    }

    private void apply(float l, long nowMs, boolean instant) {
        if (ref < 0) {                                    // the first reading is the room as we found it
            ref = l;
            dark = false;
            return;
        }
        boolean plainlyBright = Math.pow(10, l) - 1 >= ABS_BRIGHT_LUX;
        boolean want = !plainlyBright && l < Math.log10(DARK_RATIO) + ref;    // the light went out
        boolean lit = plainlyBright || l > Math.log10(LIT_RATIO) + ref;       // a light is on

        if (instant) {                                    // a test's value: take it at once
            dark = want;
            if (lit) ref = l;
            candidate = dark;
            candidateSince = 0;
            return;
        }
        if (want == dark) {                               // nothing to decide
            candidate = dark;
            candidateSince = 0;
            ref = nextRef(ref, l, nowMs);                 // the reference follows the room while she is bright
            return;
        }
        if (!want && !lit) {                              // dimmed, and not bright enough to come back up
            candidate = dark;
            candidateSince = 0;
            return;
        }
        long hold = want ? DARKEN_HOLD_MS : BRIGHTEN_HOLD_MS;
        if (candidate != want) {
            candidate = want;
            candidateSince = nowMs;
            return;
        }
        if (nowMs - candidateSince < hold) return;
        dark = want;
        candidate = dark;
        candidateSince = 0;
        if (!dark) ref = nextRef(ref, l, nowMs);
    }

    /** The sensor may only report changes, so a reading counts as holding until the next one (settleBlack by time). */
    private void seeBlack(float v, long nowMs, boolean instant) {
        settleBlack(nowMs);
        boolean b = v < (blackReading ? NOT_BLACK_LUX : BLACK_LUX);
        if (!blackSeen || instant) {                      // the room as we found it, or a test's value: at once
            blackSeen = true;
            black = blackReading = b;
            blackChanged = nowMs;
        } else if (b != blackReading) {
            blackReading = b;
            blackChanged = nowMs;
        }
    }

    private void settleBlack(long nowMs) {
        if (blackReading != black && nowMs - blackChanged >= (blackReading ? BLACK_HOLD_MS : NOT_BLACK_HOLD_MS))
            black = blackReading;
    }

    /** No light at all in the room, for a minute now (the alarm clock's dimming). */
    public synchronized boolean black(long nowMs) {
        settleBlack(nowMs);
        return present && enabled && black;
    }

    /** The reference follows the room only while she is bright: a dark room must not become its own reference. */
    private float nextRef(float current, float l, long nowMs) {
        if (dark) return current;
        long since = lastSample == 0 ? nowMs : lastSample;
        double dt = Math.max(0, Math.min(60, (nowMs - since) / 1000.0));
        // A light switched on is the room now, so it may lift the reference quickly (but not instantly: a flash
        // for a second must not); a fall is what a dusk does, so that is slow and the switch-off is caught by the
        // ratio long before it.
        double tau = l > current ? RISE_TAU_S : REF_TAU_S;
        double k = 1 - Math.exp(-dt / tau);
        return (float) (current + (l - current) * k);
    }

    /** How far the room alone dims her: {@link #MAX_DIM} when it is dark, otherwise nothing. */
    public synchronized float dim() {
        return present && enabled && dark ? MAX_DIM : 0f;
    }

    /** Dark enough that her night room is the right picture. */
    public boolean dark() {
        return present && enabled && dark;
    }

    public boolean present() {
        return present;
    }

    /** The last raw reading in lux, or -1 before the first sample. */
    public float lux() {
        return lux;
    }

    /** The last reading's monotonic timestamp (0: none yet). */
    public long lastSample() {
        return lastSample;
    }

    /** A short JSON body of what it is seeing and asking for, for the admin API's test hook. */
    public synchronized String describe() {
        return String.format(java.util.Locale.US,
                "\"present\":%b,\"enabled\":%b,\"lux\":%s,\"filtered_lux\":%s,\"ref_lux\":%s,\"state\":\"%s\",\"asked\":%.2f,\"dark\":%b,\"force\":%s",
                present, enabled, one(lux), filtered < 0 ? "null" : fromLog(filtered),
                ref < 0 ? "null" : fromLog(ref), dark ? "dark" : "lit",
                dim(), dark(), force == null ? "null" : one(force));
    }

    private static String one(float v) {
        return v < 0 ? "null" : String.format(java.util.Locale.US, "%.1f", v);
    }

    private static String fromLog(float logLux) {
        return one((float) Math.pow(10, logLux) - 1f);
    }
}
