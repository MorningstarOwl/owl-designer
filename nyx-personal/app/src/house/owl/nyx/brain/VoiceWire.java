package house.owl.nyx.brain;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509TrustManager;

/**
 * Her other voices, made by a Breeze server (Breeze-TTS-2.cpp) on a computer at home. She reads private things aloud, so nothing is sent
 * before the other side has shown the certificate this phone saw when it was set up: a stranger's device at the same address has another
 * one. Only addresses inside a house. Plain Java: tests/voice-exam.sh.
 */
public final class VoiceWire {
    /** What she plays at (Tts.PLAY_RATE), and what the server makes. */
    public static final int OUT = 25_920, IN = 24_000;
    private static final int CONNECT_MS = 700, FIRST_MS = 3_000, BUSY_MS = 1_500;
    /** This much in hand before the first sound, so that a hiccup of the Wi-Fi isn't heard. */
    private static final int AHEAD = OUT * 45 / 100;

    private VoiceWire() {
    }

    /** `pin`: SHA-256 of its certificate, in hex. */
    public record Place(String host, int port, String pin) {
        public String at() {
            return host + ":" + port;
        }
    }

    /** "192.168.1.5:10203"; null when it isn't an address with a port. */
    public static Place place(String typed, String pin) {
        String s = typed.strip().replaceFirst("(?i)^https://", "").replaceFirst("/+$", "");
        if (!s.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?:\\d{1,5}")) return null;
        int c = s.lastIndexOf(':'), port = Integer.parseInt(s.substring(c + 1));
        return port < 1 || port > 65535 ? null : new Place(s.substring(0, c), port, pin);
    }

    private static String hex(X509Certificate c) throws CertificateException {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(c.getEncoded())) b.append(String.format("%02x", x));
            return b.toString();
        } catch (GeneralSecurityException e) {
            throw new CertificateException(e);
        }
    }

    /** Closed from below: a polite goodbye waits for an answer, and by then she should be quiet, or speaking with the phone's own voice. */
    private record Line(SSLSocket s, Socket raw) implements java.io.Closeable {
        @Override
        public void close() throws IOException {
            raw.close();
        }
    }

    /** `seen`, when there is no pin yet, gets the one it has. */
    private static Line open(Place p, HouseWire.Home home, Consumer<String> seen) throws IOException {
        if (p.pin == null && seen == null) throw new IOException("not set up");
        X509TrustManager t = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException {
                throw new CertificateException();
            }

            @Override
            public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                String is = hex(c[0]);
                if (p.pin == null) seen.accept(is);
                else if (!p.pin.equals(is)) throw new CertificateException("another device");
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        InetAddress at = null;
        for (InetAddress a : home.find(p.host)) if (at == null && (HouseWire.inside(a) || a.isLoopbackAddress())) at = a;
        if (at == null) throw new IOException("not an address at home");
        Socket raw = home.socket();
        try {
            raw.connect(new InetSocketAddress(at, p.port), CONNECT_MS);
            raw.setSoTimeout(FIRST_MS);
            raw.setTcpNoDelay(true);
            SSLContext x = SSLContext.getInstance("TLS");
            x.init(null, new X509TrustManager[]{t}, null);
            SSLSocket s = (SSLSocket) x.getSocketFactory().createSocket(raw, p.host, p.port, true);
            s.startHandshake();
            return new Line(s, raw);
        } catch (IOException | RuntimeException e) {
            raw.close();
            throw e;
        } catch (GeneralSecurityException e) {
            raw.close();
            throw new IOException(e);
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0 || b.size() > 8_000) throw new EOFException();
            if (c != '\r') b.write(c);
        }
        return b.toString(StandardCharsets.UTF_8);
    }

    /** The answer's code; what follows is its body, in chunks or not. */
    private static final class Body {
        final int code;
        private final InputStream in;
        private final boolean chunked;
        private long left;

        Body(InputStream in) throws IOException {
            this.in = in;
            String[] first = line(in).split(" ");
            code = first.length > 1 && first[1].matches("\\d{3}") ? Integer.parseInt(first[1]) : 0;
            boolean parts = false;
            long n = Long.MAX_VALUE;
            for (String h; !(h = line(in)).isEmpty(); ) {
                String l = h.toLowerCase(java.util.Locale.US);
                if (l.startsWith("transfer-encoding:")) parts = l.contains("chunked");
                if (l.matches("content-length:\\s*\\d{1,12}")) n = Long.parseLong(l.replaceAll("\\D", ""));
            }
            chunked = parts;
            left = parts ? 0 : n;
        }

        /** -1 at the end; an end that came too early is an error. */
        int read(byte[] b) throws IOException {
            if (left == 0) {
                if (!chunked) return -1;
                String s = line(in);
                if (s.isEmpty()) s = line(in);                           // the end of the piece before
                left = Long.parseLong(s.replaceFirst(";.*", "").strip(), 16);
                if (left == 0) return -1;
            }
            int n = in.read(b, 0, (int) Math.min(b.length, left));
            if (n < 0) {
                if (chunked || left < Long.MAX_VALUE / 2) throw new EOFException();
                return -1;
            }
            left -= n;
            return n;
        }
    }

    private static void send(SSLSocket s, Place p, String method, String path, String type, byte[] body) throws IOException {
        String h = method + " " + path + " HTTP/1.1\r\nHost: " + p.at() + "\r\nConnection: close\r\n" + (body == null ? "" : "Content-Type: " + type + "\r\nContent-Length: " + body.length + "\r\n") + "\r\n";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(h.getBytes(StandardCharsets.UTF_8));
        if (body != null) b.write(body);
        s.getOutputStream().write(b.toByteArray());
        s.getOutputStream().flush();
    }

    /** What voices it has, as it says it (JSON). `seen` as in open(). */
    public static String voices(Place p, HouseWire.Home home, Consumer<String> seen) throws IOException {
        try (Line at = open(p, home, seen)) {
            SSLSocket s = at.s;
            send(s, p, "GET", "/v1/voices", null, null);
            Body b = new Body(new BufferedInputStream(s.getInputStream()));
            if (b.code != 200) throw new IOException("answered " + b.code);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = b.read(buf)) >= 0 && o.size() < 1 << 20; ) o.write(buf, 0, n);
            return o.toString(StandardCharsets.UTF_8);
        }
    }

    /** "seven fifty a m" is how the phone's own voice wants it. */
    static String words(String s) {
        return s.replaceAll("\\b([ap]) m\\b", "$1.m.").replace("..", ".");
    }

    /**
     * Has `text` said by `voice` and hands it over piece by piece, at OUT and with `gain`. False: stopped. An exception: it failed, perhaps
     * after some of it. While it is busy (she was interrupted a moment ago, or the other phone is talking) it waits a little.
     */
    public static boolean say(Place p, HouseWire.Home home, String voice, String text, float gain, Consumer<float[]> to, BooleanSupplier stop) throws IOException {
        if (p.pin == null) throw new IOException("not set up");
        String edge = "nyx7d1f0b52c9";
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        String[][] fields = {{"text", words(text)}, {"voice_id", voice}, {"seed", "7"}};
        for (String[] x : fields) f.write(("--" + edge + "\r\nContent-Disposition: form-data; name=\"" + x[0] + "\"\r\n\r\n" + x[1] + "\r\n").getBytes(StandardCharsets.UTF_8));
        f.write(("--" + edge + "--\r\n").getBytes(StandardCharsets.UTF_8));
        for (long t0 = System.nanoTime(); ; ) {
            if (stop.getAsBoolean()) return false;
            try (Line at = open(p, home, null)) {
                SSLSocket s = at.s;
                send(s, p, "POST", "/v1/audio/speech", "multipart/form-data; boundary=" + edge, f.toByteArray());
                Body b = new Body(new BufferedInputStream(s.getInputStream(), 1 << 15));
                if (b.code == 200) return pour(b, gain, to, stop);
                if (b.code != 409 || System.nanoTime() - t0 > BUSY_MS * 1_000_000L) throw new IOException("answered " + b.code);
            }
            try {
                Thread.sleep(80);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static boolean pour(Body b, float gain, Consumer<float[]> to, BooleanSupplier stop) throws IOException {
        Stretch s = new Stretch(gain);
        Even even = new Even();
        byte[] buf = new byte[4096];
        int odd = -1;
        boolean flowing = false;
        for (int n; (n = b.read(buf)) >= 0; ) {
            if (stop.getAsBoolean()) return false;
            for (int i = 0; i < n; i++) {
                if (odd < 0) odd = buf[i] & 0xff;
                else {
                    s.add((short) (odd | buf[i] << 8) / 32768f);
                    odd = -1;
                }
            }
            if (s.size() >= (flowing ? OUT / 20 : AHEAD)) {
                flowing = true;
                to.accept(even.out(s.take()));
            }
        }
        if (s.made == 0) throw new IOException("no sound");
        s.end();
        if (s.size() > 0) to.accept(even.out(s.take()));
        return !stop.getAsBoolean();
    }

    /** From IN to OUT as it comes (a curve through four samples), louder by `gain`. */
    static final class Stretch {
        private final float gain;
        private final float[] last = new float[4];
        private double at = 1;
        private float[] out = new float[OUT];
        private int n;
        long made;

        Stretch(float gain) {
            this.gain = gain;
        }

        void add(float x) {
            System.arraycopy(last, 1, last, 0, 3);
            last[3] = x;
            at -= 1;
            while (at < 1) {                                            // between last[1] and last[2]
                float t = (float) at, a = last[0], b = last[1], c = last[2], d = last[3];
                if (at >= 0) put(b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a))));
                at += (double) IN / OUT;
            }
        }

        void end() {
            add(0);
            add(0);
        }

        private void put(float x) {
            if (n == out.length) out = java.util.Arrays.copyOf(out, n * 2);
            out[n++] = x * gain;
            made++;
        }

        int size() {
            return n;
        }

        float[] take() {
            float[] r = java.util.Arrays.copyOf(out, n);
            n = 0;
            return r;
        }
    }

    /**
     * The engine's level wanders by up to 9 dB from sentence to sentence, in every voice. This keeps two fifths of that. It judges by the
     * speech so far, without pauses and without the lowest tones (a deep voice has much of those and isn't louder for it): the first
     * piece as a whole, before any of it is heard, then in slides too slow to notice. Peaks are bent instead of cut.
     */
    static final class Even {
        private static final int STEP = OUT / 50;                       // 20 ms
        private static final double USUAL = -16.5, PART = 0.6, UP = 6, DOWN = 9, SLIDE = 12.0 / OUT, SURE = 20;
        private static final double[] B = new double[3], A = new double[2];

        static {                                                        // a high-pass at 200 Hz
            double w = 2 * Math.PI * 200 / OUT, a = Math.sin(w) / Math.sqrt(2), c = Math.cos(w);
            B[0] = B[2] = (1 + c) / 2 / (1 + a);
            B[1] = -(1 + c) / (1 + a);
            A[0] = -2 * c / (1 + a);
            A[1] = (1 - a) / (1 + a);
        }

        private double x1, x2, y1, y2, sum, top, now = Double.NaN;      // now: how many dB it adds
        private int in, n;
        private double[] steps = new double[512];

        float[] out(float[] x) {
            for (float v : x) {
                double y = B[0] * v + B[1] * x1 + B[2] * x2 - A[0] * y1 - A[1] * y2;
                x2 = x1;
                x1 = v;
                y2 = y1;
                y1 = y;
                sum += y * y;
                if (++in < STEP) continue;
                if (n == steps.length) steps = java.util.Arrays.copyOf(steps, n * 2);
                top = Math.max(top, steps[n++] = sum / STEP);
                sum = in = 0;
            }
            double all = 0;
            int spoken = 0;
            for (int i = 0; i < n; i++) if (steps[i] > top / 100 && steps[i] > 1e-5) {
                all += steps[i];
                spoken++;
            }
            double want = spoken == 0 ? 0 : PART * (USUAL - 10 * Math.log10(all / spoken)) * Math.min(1, spoken / SURE);
            want = Math.max(-DOWN, Math.min(UP, want));
            double from = Double.isNaN(now) ? want : now, most = SLIDE * x.length, to = from + Math.max(-most, Math.min(most, want - from));
            for (int i = 0; i < x.length; i++) x[i] = soft((float) (x[i] * Math.pow(10, (from + (to - from) * i / x.length) / 20)));
            now = to;
            return x;
        }

        /** Straight up to 0.7, then ever flatter towards 1. */
        static float soft(float x) {
            float a = Math.abs(x);
            return a <= 0.7f ? x : Math.copySign(0.7f + 0.3f * (float) Math.tanh((a - 0.7f) / 0.3f), x);
        }
    }
}
