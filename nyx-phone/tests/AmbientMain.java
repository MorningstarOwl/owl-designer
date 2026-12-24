package house.owl.nyx.face;

/**
 * Desk checks for the ambient-dim latch: no Android SDK or phone needed (tests/ambient.sh).
 * It drives Ambient the way the light sensor would: five readings a second, in lux.
 *
 * <p>Every scenario runs twice: once on a well-exposed sensor (a lit room reads 300 lux) and once on this phone's
 * squeezed one (a lit room reads 6 lux, the dark reads 0), because the whole point of the rewrite was that the
 * second one must behave the same.
 */
public final class AmbientMain {
    private static int failed;

    public static void main(String[] a) {
        for (float[] room : new float[][]{{300f, 0f}, {6f, 0f}}) {
            String tag = room[0] == 300f ? "a normal sensor" : "this phone's sensor";
            System.out.println("-- " + tag + " (lit " + room[0] + " lux, dark " + room[1] + " lux)");
            scenario(room[0], room[1]);
        }
        System.out.println("-- the latch itself");
        forceAndEdges();
        System.out.println("-- no light at all (the clock)");
        black();
        System.out.println(failed == 0 ? "ambient: all checks passed" : "ambient: " + failed + " FAILED");
        if (failed != 0) System.exit(1);
    }

    private static void scenario(float litLux, float darkLux) {
        // a lit room: nothing to do
        Ambient x = new Ambient();
        run(x, litLux, 30_000);
        check("a lit room is not dark", !x.dark() && x.dim() == 0f);

        // the light goes out: not before the hold, then the most
        run(x, darkLux, Ambient.DARKEN_HOLD_MS - 800);
        check("the hold keeps her bright a moment longer", !x.dark());
        run(x, darkLux, 1600);
        check("the light went out: she dims", x.dark() && x.dim() == Ambient.MAX_DIM);

        // and a dark room stays dark: it must not become its own reference
        run(x, darkLux, 30 * 60_000);
        check("half an hour of dark is still dark", x.dark() && x.dim() == Ambient.MAX_DIM);

        // the light comes back: later than the darkening, then bright
        run(x, litLux, Ambient.BRIGHTEN_HOLD_MS - 800);
        check("coming back up waits for the longer hold", x.dark());
        run(x, litLux, 1600);
        check("the light is on: she is bright again", !x.dark() && x.dim() == 0f);

        // a shadow across the sensor is not the room
        x = new Ambient();
        run(x, litLux, 20_000);
        run(x, darkLux, 1000);
        run(x, litLux, 8000);
        check("a shadow leaves her alone", !x.dark());

        // a headlight sweeping the wall is not a light switch
        x = new Ambient();
        run(x, litLux, 20_000);
        run(x, darkLux, 8000);
        check("dark first", x.dark());
        run(x, litLux, 2000);
        run(x, darkLux, 8000);
        check("a two-second flash does not wake the room", x.dark());

        // gradual dusk keeps the reference with it: no dimming, that is the clock's job
        x = new Ambient();
        run(x, litLux, 20_000);
        float l = litLux;
        for (int i = 0; i < 6; i++) {                      // a room's daylight halving every ten minutes, an hour of it
            l /= 2;
            run(x, Math.max(l, darkLux + 0.6f), 10 * 60_000);
        }
        check("gradual dusk does not dim her", !x.dark());
    }

    private static void forceAndEdges() {
        // a test's own value wins at once, and giving it back restores the room
        Ambient x = new Ambient();
        run(x, 300f, 20_000);
        x.force = 0f;
        run(x, 300f, 400);
        check("an injected dark value dims her at once", x.dark());
        x.force = 300f;
        run(x, 300f, 400);
        check("an injected bright value undims her at once", !x.dark());
        x.force = null;
        run(x, 300f, 8000);
        check("giving it back leaves her in the lit room", !x.dark());

        // a plainly bright room always undims, whatever the reference was
        x = new Ambient();
        run(x, 6f, 10_000);                                // a dim room becomes the reference
        run(x, 0f, 8000);
        check("the dim room's light went out", x.dark());
        run(x, 500f, Ambient.BRIGHTEN_HOLD_MS + 800);
        check("a plainly bright room undims her", !x.dark());

        // starting up in a dark room: the first reading is the reference, but a light coming on lifts it
        x = new Ambient();
        run(x, 0f, 10_000);
        check("a cold start in a dark room reads lit", !x.dark());
        run(x, 6f, 60_000);                                // the lamp is switched on for a minute
        run(x, 0f, Ambient.DARKEN_HOLD_MS + 1200);         // and off again
        check("a cold start still catches the next light going out", x.dark());

        // one dead sample (Android reports 0 before its first real one) is not the room
        x = new Ambient();
        run(x, 0f, 200);
        run(x, 300f, 20_000);
        check("a 0 before the first real reading is recovered from", !x.dark());

        // the runtime kill switch wins over the latch
        x = new Ambient();
        run(x, 300f, 10_000);
        run(x, 0f, 6000);
        check("dark before the switch", x.dark());
        x.enabled = false;
        check("the switch turns the dim off at once", !x.dark() && x.dim() == 0f);
        x.enabled = true;
        check("and it comes back when switched on", x.dark());

        // NaN changes nothing
        x = new Ambient();
        run(x, 300f, 5000);
        x.sample(Float.NaN, x.lastSample() + 200);
        check("NaN is ignored", !x.dark() && x.present());
    }

    private static void run(Ambient x, float lux, long ms) {
        long t = x.lastSample();
        for (long d = 200; d <= ms; d += 200) x.sample(lux, t + d);
    }

    private static void black() {
        Ambient x = new Ambient();
        check("no reading yet is not black", !x.black(0));
        x.sample(0f, 1000);
        check("a room found black is black at once", x.black(1000));
        x = new Ambient();
        x.sample(6f, 1000);
        check("a lit room is not black", !x.black(100_000));
        x.sample(0f, 100_000);                              // one change, then silence: an on-change sensor
        check("not black before a minute", !x.black(159_000));
        check("black after a minute, with no further reading", x.black(160_000));
        x.sample(1.5f, 200_000);
        check("a glimmer doesn't undo it", x.black(300_000));
        x.sample(6f, 300_000);
        check("still black for a moment when a light comes on", x.black(303_000));
        check("then not", !x.black(304_000));
        x.sample(0f, 400_000);
        x.sample(6f, 410_000);
        check("a hand over the sensor is not a black room", !x.black(900_000));
        // a slow dusk: dark() leaves her bright on purpose, the clock still notices
        x = new Ambient();
        long t = 0;
        for (float l = 6f; l >= 0f; l -= 0.02f) x.sample(l, t += 30_000);
        x.sample(0f, t += 30_000);
        check("after a slow dusk the clock's room is black", x.black(t + 60_000) && !x.dark());
        x.enabled = false;
        check("switched off, it never is", !x.black(t + 90_000));
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) failed++;
    }
}
