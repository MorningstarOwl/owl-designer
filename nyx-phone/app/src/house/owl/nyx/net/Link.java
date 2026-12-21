package house.owl.nyx.net;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * The wire between this phone and the hub's Nyx block (`nyx-phone`, tcp/10710): the handshake, and the raw PCM either way.
 *
 * <p>The hub is the authority on the shape of a turn. A turn is one connection:
 *
 * <pre>
 *   phone -&gt; hub   "NYX1 &lt;key-hex&gt; &lt;rate&gt; &lt;channels&gt;\n"      e.g.  NYX1 9f3a… 16000 1
 *   hub -&gt; phone   "OK\n"  (or "DENY\n", and the hub closes)
 *   phone -&gt; hub   S16LE PCM at that rate, that many channels — the microphone
 *   hub -&gt; phone   S16LE PCM, 48 kHz stereo — her reply
 * </pre>
 *
 * <p>The hub re-blocks what arrives into whole samples, so any chunking is safe on the way up. What comes down is
 * whatever the graph produced, in 20 ms pieces; play it as it lands, never resample it. There is no length field and no
 * end message: the turn ends when either side closes.
 *
 * <p>This class deliberately knows nothing about Android (no AudioRecord, no AudioTrack), so the protocol can be
 * exercised on a desktop against a real hub — see {@code nyx-phone/tests/LinkProbe.java}.
 */
public final class Link implements Closeable {
    /** What the hub sends down: fixed, because the graph is 48 kHz stereo throughout. */
    public static final int DOWN_RATE = 48000, DOWN_CHANNELS = 2, DOWN_FRAME_BYTES = 2;

    /** A rate the hub will accept (8000..96000) and a channel count it will (1 or 2). */
    public static int checkRate(int rate) {
        if (rate < 8000 || rate > 96000) throw new IllegalArgumentException("rate " + rate + " outside 8000..96000");
        return rate;
    }

    public static int checkChannels(int ch) {
        if (ch != 1 && ch != 2) throw new IllegalArgumentException("channels " + ch + " is not 1 or 2");
        return ch;
    }

    /** The first line, exactly as the hub parses it. A key that is not 32 hex characters is refused here, not there. */
    public static byte[] hello(String keyHex, int rate, int channels) {
        String k = keyHex == null ? "" : keyHex.trim().toLowerCase();
        if (!k.matches("[0-9a-f]{32}")) {
            throw new IllegalArgumentException("the key is " + k.length() + " characters; the hub wants 32 hex");
        }
        checkRate(rate);
        checkChannels(channels);
        return ("NYX1 " + k + " " + rate + " " + channels + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    /** The hub's answer to the hello. Anything else is a refusal with its reason in it. */
    public static boolean accepted(String line) {
        String l = line == null ? "" : line.trim();
        if (l.equalsIgnoreCase("OK")) return true;
        if (l.equalsIgnoreCase("DENY")) return false;
        throw new IllegalStateException("the hub answered " + (l.isEmpty() ? "nothing" : "\"" + l + "\""));
    }

    private final Socket sock;
    private final InputStream in;
    private final OutputStream out;
    private final int rate, channels;

    private Link(Socket s, int rate, int channels) throws IOException {
        this.sock = s;
        this.in = s.getInputStream();
        this.out = s.getOutputStream();
        this.rate = rate;
        this.channels = channels;
    }

    /** Connect, say hello, and wait for OK. Throws when the hub refuses (and closes the socket). */
    public static Link open(String host, int port, String keyHex, int rate, int channels, int timeoutMs)
            throws IOException {
        byte[] hello = hello(keyHex, rate, channels);          // validate before touching the network
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setTcpNoDelay(true);                            // the whole point is that a word is not queued behind silence
            s.setSoTimeout(timeoutMs);
            s.getOutputStream().write(hello);
            s.getOutputStream().flush();
            String line = readLine(s.getInputStream());
            s.setSoTimeout(0);                                // a turn may be quiet: no read timeout from here on
            if (!accepted(line)) {
                throw new IOException("the hub refused this phone's key");
            }
            return new Link(s, rate, channels);
        } catch (IOException | RuntimeException e) {
            try { s.close(); } catch (IOException ignored) { }
            throw e;
        }
    }

    /** One line of ASCII from the hub, at most 200 bytes (the hub refuses longer hellos the same way). */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        while (b.length() <= 200) {
            int c = in.read();
            if (c < 0) throw new IOException("the hub closed before answering");
            if (c == '\n') return b.toString();
            b.append((char) c);
        }
        throw new IOException("the hub's answer was longer than a line");
    }

    public int rate() { return rate; }

    public int channels() { return channels; }

    /** Bytes in one whole sample frame at the rate this turn agreed on. */
    public int sampleBytes() { return 2 * channels; }

    /** The microphone, as S16LE at the agreed rate. Send whole frames; the hub tolerates anything, but this keeps it exact. */
    public void write(byte[] pcm, int off, int len) throws IOException {
        if (len <= 0) return;
        out.write(pcm, off, len - len % sampleBytes());
        out.flush();
    }

    /** Her reply, 48 kHz stereo S16LE. Returns the bytes read, or -1 when the turn is over. */
    public int read(byte[] buf) throws IOException { return in.read(buf); }

    public boolean isOpen() { return !sock.isClosed(); }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) { }
    }
}
