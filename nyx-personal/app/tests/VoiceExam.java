package house.owl.nyx.brain;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
/** Her other voices against a made-up server (tests/voice-exam.sh), or a real one: HOST:PORT PIN VOICE "TEXT" OUT.f32 */
public final class VoiceExam {
    static int ok, n;
    static void is(boolean b, String what) { n++; if (b) ok++; else System.out.println("X " + what); }
    static final HouseWire.Home HOME = new HouseWire.Home() {
        public InetAddress[] find(String h) throws java.io.IOException { return InetAddress.getAllByName(h); }
        public Socket socket() { return new Socket(); }
    };
    interface Try { void run() throws Exception; }
    static String fails(Try t) { try { t.run(); return "didn't"; } catch (Exception e) { return String.valueOf(e.getMessage()) + " " + e.getCause(); } }
    /** A tone through Even, 50 ms at a time: its level at the end in dB, or the biggest step between two pieces when it gets much louder halfway. */
    static double level(double top, int hz, int pieces, boolean steps) {
        VoiceWire.Even e = new VoiceWire.Even(); double last = -200, step = 0, had = 0; int at = 0;
        for (int k = 0; k < pieces; k++) {
            float[] x = new float[1296]; double t = steps && k >= pieces / 2 ? top * 8 : top; for (int i = 0; i < x.length; i++) x[i] = (float) (t * Math.sin(2 * Math.PI * hz * at++ / 25920));
            x = e.out(x); double sum = 0; for (float v : x) sum += v * v; last = 10 * Math.log10(sum / x.length + 1e-12);
            double add = last - 20 * Math.log10(t / Math.sqrt(2) + 1e-12); if (steps && k > 0) step = Math.max(step, Math.abs(add - had) / 2.6); had = add;
        }
        return steps ? step : last;
    }
    public static void main(String[] a) throws Exception {
        if (a.length > 2) {
            long t0 = System.nanoTime(); long[] first = {0}; int[] got = {0}, parts = {0};
            var o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(a[4])));
            VoiceWire.say(VoiceWire.place(a[0], a[1]), HOME, a[2], a[3], Float.parseFloat(a[5]), x -> { if (first[0] == 0) first[0] = System.nanoTime() - t0; got[0] += x.length; parts[0]++; try { for (float v : x) o.writeInt(Integer.reverseBytes(Float.floatToIntBits(v))); } catch (Exception e) { throw new RuntimeException(e); } }, () -> false);
            o.close(); System.out.printf("first piece after %d ms, all after %d ms, %.2f s of sound, %d pieces%n", first[0] / 1000000, (System.nanoTime() - t0) / 1000000, got[0] / 25920.0, parts[0]); return;
        }
        String pin = a[1]; VoiceWire.Place p = VoiceWire.place("127.0.0.1:" + a[0], pin), none = VoiceWire.place("127.0.0.1:" + a[0], null), other = VoiceWire.place("127.0.0.1:" + a[0], "00".repeat(32));
        for (String s : new String[]{"192.168.1.5", "http://192.168.1.5:80", "a b:1", "x:99999", "x:0", "", "1.2.3.4:5/x"}) is(VoiceWire.place(s, null) == null, "address " + s);
        is(VoiceWire.place(" https://192.168.1.5:10203/ ", null).at().equals("192.168.1.5:10203"), "address with https");
        AtomicReference<String> seen = new AtomicReference<>(); is(VoiceWire.voices(none, HOME, seen::set).contains("nyx-cute") && pin.equals(seen.get()), "sees its certificate the first time");
        is(VoiceWire.voices(p, HOME, null).contains("nyx-cute"), "known certificate");
        is(fails(() -> VoiceWire.voices(other, HOME, null)).contains("another device"), "another certificate"); is(fails(() -> VoiceWire.say(other, HOME, "ok", "secret words", 1, x -> { }, () -> false)).contains("another device"), "another certificate, saying");
        is(fails(() -> VoiceWire.say(none, HOME, "ok", "secret words", 1, x -> { }, () -> false)).contains("not set up"), "never without one");
        is(fails(() -> VoiceWire.voices(VoiceWire.place("8.8.8.8:443", pin), HOME, null)).contains("not an address at home"), "never the internet");
        int[] got = {0}; float[] top = {0}; is(VoiceWire.say(p, HOME, "ok", "It's seven fifty a m. Fine.", 1, x -> { got[0] += x.length; for (float v : x) top[0] = Math.max(top[0], Math.abs(v)); }, () -> false), "says it");
        is(Math.abs(got[0] - 25920) < 60, "a second stays a second: " + got[0]); is(Math.abs(top[0] - 0.305) < 0.02, "a loud one softer: " + top[0]);
        float[] t2 = {0}; VoiceWire.say(p, HOME, "ok", "x", 4, x -> { for (float v : x) t2[0] = Math.max(t2[0], Math.abs(v)); }, () -> false); is(t2[0] > 0.65 && t2[0] <= 1, "never beyond: " + t2[0]);
        is(VoiceWire.say(p, HOME, "busy", "x", 1, x -> { }, () -> false), "waits when it's busy"); is(fails(() -> VoiceWire.say(p, HOME, "always-busy", "x", 1, x -> { }, () -> false)).contains("409"), "but not forever");
        int[] g3 = {0}; is(!fails(() -> VoiceWire.say(p, HOME, "cut", "x", 1, x -> g3[0] += x.length, () -> false)).equals("didn't"), "cut off in the middle"); is(fails(() -> VoiceWire.say(p, HOME, "gone", "x", 1, x -> { }, () -> false)).contains("404"), "no such voice"); is(fails(() -> VoiceWire.say(p, HOME, "empty", "x", 1, x -> { }, () -> false)).contains("no sound"), "nothing in it");
        long t0 = System.nanoTime(); is(!fails(() -> VoiceWire.say(p, HOME, "hang", "x", 1, x -> { }, () -> false)).equals("didn't"), "one that hangs"); is(System.nanoTime() - t0 < 4_000_000_000L, "is given up soon");
        AtomicBoolean stop = new AtomicBoolean(); int[] g4 = {0}; is(!VoiceWire.say(p, HOME, "slow", "x", 1, x -> { g4[0]++; stop.set(true); }, stop::get) && g4[0] == 1, "stops when told: " + g4[0]);
        is(VoiceWire.words("At seven fifty a m, or six p m. I am a man.").equals("At seven fifty a.m., or six p.m. I am a man."), "a m: " + VoiceWire.words("At seven fifty a m, or six p m. I am a man."));
        // a tone keeps its height: 1000 Hz in, 1000 Hz out, and no more than a trace of anything else
        VoiceWire.Stretch s = new VoiceWire.Stretch(1); for (int i = 0; i < 24000; i++) s.add((float) (0.5 * Math.sin(2 * Math.PI * 1000 * i / 24000))); float[] y = s.take(); double re = 0, im = 0, all = 0; for (int i = 0; i < 25920 - 100; i++) { re += y[i] * Math.cos(2 * Math.PI * 1000 * i / 25920); im += y[i] * Math.sin(2 * Math.PI * 1000 * i / 25920); all += y[i] * y[i]; }
        double tone = 2 * (re * re + im * im) / (25920 - 100); is(tone / all > 0.999, "a clean tone: " + tone / all);
        // her level: a sentence 12 dB louder than another ends up 5 dB louder, a short word stays as it is, silence stays silence, no jumps
        double soft = level(0.1, 300, 26, false), loud = level(0.4, 300, 26, false); is(Math.abs(loud - soft - 0.4 * 12.04) < 0.2, "two fifths of the difference stay: " + (loud - soft));
        is(Math.abs(level(0.2, 300, 26, false) + 17) < 1, "a usual one stays: " + level(0.2, 300, 26, false)); is(Math.abs(level(0.05, 300, 1, false) + 29) < 1, "a short sound stays: " + level(0.05, 300, 1, false));
        is(level(0.4, 60, 26, false) > -11.5, "very low tones don't count as loud: " + level(0.4, 60, 26, false)); is(level(0, 300, 26, false) < -90, "silence"); is(level(0.05, 300, 26, true) < 0.25, "slides, never jumps");
        System.out.println(ok + " of " + n); if (ok < n) System.exit(1);
    }
}
