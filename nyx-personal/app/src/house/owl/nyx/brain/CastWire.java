package house.owl.nyx.brain;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The line to an owl node: both prove they hold the same key without sending it, then it goes one way. Either sound to a Phone cast block
 * (owl-node's cast_audio.py has the other half), 16-bit stereo at 48 kHz, or this phone's screen to a TV (owl-node/screen/phone.py), in HEVC.
 * No Android in here, so the computer can test it.
 */
public final class CastWire implements Closeable {
    /** The node was reached and it is no use trying again: "key" (it and this phone don't share one) or "taken" (something else plays there now). */
    public static final class Over extends IOException {
        public final String why;

        Over(String why) {
            super(why);
            this.why = why;
        }
    }

    private final Socket s;
    private final OutputStream out;
    private volatile boolean bye;
    /** A screen's line: the TV wants a picture that stands alone. */
    private volatile boolean fresh;
    private byte[] bytes = new byte[0];

    private CastWire(Socket s) throws IOException {
        this.s = s;
        out = s.getOutputStream();
    }

    public static CastWire open(InetAddress host, int port, byte[] key) throws IOException {
        return open(host, port, key, "OWLCAST1", "CAST ", "", 48_000);
    }

    public static CastWire openScreen(InetAddress host, int port, byte[] key) throws IOException {
        return open(host, port, key, "OWLSCREEN1", "SHOW hevc ", " screen", 400_000);
    }

    /** `room`: bytes on their way, about a quarter of a second of it; what is older is better dropped than played late. */
    private static CastWire open(InetAddress host, int port, byte[] key, String theirs, String ours, String what, int room) throws IOException {
        Socket s = new Socket();
        try {
            s.setSendBufferSize(room);
            s.connect(new InetSocketAddress(host, port), 4000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            String[] hello = line(in).split(" ");
            if (hello.length != 2 || !hello[0].equals(theirs) || !hello[1].matches("[0-9a-f]{32}")) throw new Over("key");
            byte[] n = new byte[16];
            new SecureRandom().nextBytes(n);
            String mine = HexFormat.of().formatHex(n);
            s.getOutputStream().write((ours + mine + " " + proof(key, "phone" + what + hello[1] + mine) + "\n").getBytes(StandardCharsets.US_ASCII));
            byte[] said = line(in).getBytes(StandardCharsets.US_ASCII), want = ("OK " + proof(key, "node" + what + mine + hello[1])).getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(said, want)) throw new Over("key");        // nothing was played to it yet
            s.setSoTimeout(0);
            CastWire w = new CastWire(s);
            Thread t = new Thread(() -> w.watch(in), "nyx-cast-end");
            t.setDaemon(true);
            t.start();
            return w;
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    private void watch(InputStream in) {
        try {
            while (!bye) {
                String said = line(in);
                if (said.equals("KEY")) fresh = true;
                bye = said.equals("BYE");
            }
        } catch (IOException e) {
            // gone without a word
        }
        close();
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0 || b.length() > 200) throw new IOException("closed");
            b.append((char) c);
        }
        return b.toString();
    }

    private static String proof(byte[] key, String text) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(m.doFinal(text.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Left and right in turn, made quieter by `gain` (0 to 1). */
    public void play(short[] pcm, int n, float gain) throws IOException {
        if (bytes.length < n * 2) bytes = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            int v = gain >= 1 ? pcm[i] : Math.round(pcm[i] * gain);
            bytes[2 * i] = (byte) v;
            bytes[2 * i + 1] = (byte) (v >> 8);
        }
        send(n * 2);
    }

    /** Once for every time the TV asked. */
    public boolean wantsFresh() {
        boolean f = fresh;
        fresh = false;
        return f;
    }

    /** One packet of a screen: C, K, P or F, as phone.py says; `us` on this phone's clock. */
    public void show(char kind, long us, ByteBuffer data) throws IOException {
        int n = data.remaining();
        if (bytes.length < 13 + n) bytes = new byte[Math.max(13 + n, 2 * bytes.length)];
        ByteBuffer.wrap(bytes).put((byte) kind).putLong(us).putInt(n).put(data);
        send(13 + n);
    }

    private void send(int n) throws IOException {
        try {
            out.write(bytes, 0, n);
        } catch (IOException e) {
            for (int i = 0; i < 20 && !bye && !s.isClosed(); i++) try {
                Thread.sleep(10);                        // the BYE may be a moment behind
            } catch (InterruptedException x) {
                break;
            }
            throw bye ? new Over("taken") : e;
        }
    }

    @Override
    public void close() {
        try {
            s.close();
        } catch (IOException e) {
            // it was closing anyway
        }
    }
}
