package house.owl.nyx.brain;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Just enough HTTP and WebSocket for Home Assistant, on plain sockets. Most homes have it without encryption, which this app
 * otherwise never uses; here it can be held to an address inside the house, looked at after its name is resolved and before a
 * word is sent. It follows no redirects. Plain Java: tests/HouseWireExam.java.
 */
public final class HouseWire {
    private static final int CONNECT_MS = 4_000, READ_MS = 15_000, MOST = 24 << 20;

    /** The house's own network: how to find an address in it, and a socket on it. Null means there is none to use now. */
    public interface Home {
        InetAddress[] find(String host) throws IOException;

        Socket socket() throws IOException;
    }

    public record Reply(int code, String body) {
    }

    /** It never got as far as asking, so asking again elsewhere does nothing twice. */
    public static final class NotSent extends IOException {
        NotSent(IOException e) {
            super(e.getMessage(), e);
        }
    }

    private HouseWire() {
    }

    /** "homeassistant.local:8123" as you typed it -> "http://homeassistant.local:8123"; null when it isn't an address, or has more in it than one. */
    public static String address(String typed) {
        String s = typed.strip().replaceFirst("/+$", "");
        String low = s.toLowerCase(Locale.US);
        if (!low.matches("https?://.*")) {
            // a name on the internet is https; an address at home is mostly not, and has a port
            boolean home = low.matches("(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?|[a-z0-9-]+(?::\\d+)?|[a-z0-9-]+\\.(?:local|lan|home|internal|home\\.arpa)(?::\\d+)?");
            s = (home ? "http://" : "https://") + s + (home && !low.matches(".*:\\d+") ? ":8123" : "");
        }
        if (!s.matches("(?i)https?://[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?(?::\\d{1,5})?")) return null;
        s = s.toLowerCase(Locale.US);
        String port = s.replaceFirst("^https?://[^:]*:?", "");
        return !port.isEmpty() && (Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65535) ? null : s;
    }

    public static boolean open(String base) {
        return base.startsWith("http://");
    }

    /** An address that only exists inside a house: nobody on the internet has it. */
    public static boolean inside(InetAddress a) {
        byte[] b = a.getAddress();
        return a.isSiteLocalAddress() || a.isLinkLocalAddress() || b.length == 16 && (b[0] & 0xFE) == 0xFC;
    }

    private static Socket connect(String base, Home home) throws NotSent {
        try {
            return reach(base, home);
        } catch (IOException e) {
            throw new NotSent(e);
        }
    }

    private static Socket reach(String base, Home home) throws IOException {
        URI u = URI.create(base);
        String host = u.getHost();
        if (open(base)) {
            if (home == null) throw new IOException("not at home");
            for (InetAddress a : home.find(host)) {
                if (!inside(a)) continue;
                Socket s = home.socket();
                try {
                    s.connect(new InetSocketAddress(a, u.getPort() < 0 ? 80 : u.getPort()), CONNECT_MS);
                    s.setSoTimeout(READ_MS);
                    return s;
                } catch (IOException e) {
                    s.close();
                    throw e;
                }
            }
            throw new IOException("not an address at home");
        }
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(host, u.getPort() < 0 ? 443 : u.getPort()), CONNECT_MS);
            raw.setSoTimeout(READ_MS);
            SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, raw.getPort(), true);
            SSLParameters p = s.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS");           // or any certificate would do
            s.setSSLParameters(p);
            s.startHandshake();
            return s;
        } catch (IOException | RuntimeException e) {
            raw.close();
            throw e;
        }
    }

    private static String clean(String s) throws IOException {
        for (int k = 0; k < s.length(); k++) if (s.charAt(k) < 0x20 || s.charAt(k) > 0x7E) throw new IOException("odd header");
        return s;
    }

    private static String head(String base, String method, String path, String token) throws IOException {
        URI u = URI.create(base);
        return clean(method + " " + path + " HTTP/1.1") + "\r\nHost: " + clean(u.getHost() + (u.getPort() < 0 ? "" : ":" + u.getPort())) + "\r\nUser-Agent: Nyx\r\n" + (token == null ? "" : clean("Authorization: Bearer " + token) + "\r\n");
    }

    /** One request. `type`: of the body, or null for a GET. */
    public static Reply ask(String base, Home home, String path, String token, String type, String body) throws IOException {
        Raw r = get(base, home, path, token, type, body);
        return new Reply(r.code, new String(r.body, StandardCharsets.UTF_8));
    }

    /** A cover, say: only one of the pictures Home Assistant hands out itself, never an address somewhere else. Null when there is none. */
    public static byte[] picture(String base, Home home, String path) throws IOException {
        if (!PICTURE.matcher(path).matches()) return null;
        Raw r = get(base, home, path, null, null, null);
        return r.code == 200 ? r.body : null;
    }

    private static final java.util.regex.Pattern PICTURE = java.util.regex.Pattern.compile("/api/(?:media_player_proxy/media_player\\.[a-z0-9_]+|image_proxy/image\\.[a-z0-9_]+)(?:\\?[!-~]*)?");

    private record Raw(int code, byte[] body) {
    }

    private static Raw get(String base, Home home, String path, String token, String type, String body) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        try (Socket s = connect(base, home)) {
            OutputStream out = s.getOutputStream();
            out.write((head(base, body == null ? "GET" : "POST", path, token) + "Accept: application/json\r\nConnection: close\r\n" + (body == null ? "" : "Content-Type: " + type + "\r\nContent-Length: " + b.length + "\r\n") + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(b);
            out.flush();
            InputStream in = new BufferedInputStream(s.getInputStream(), 1 << 16);
            int code = status(in);
            int length = -1;
            boolean parts = false;
            for (String h; !(h = line(in)).isEmpty(); ) {
                String low = h.toLowerCase(Locale.US);
                if (low.startsWith("content-length:")) length = number(low.substring(15).strip(), 10);
                else if (low.startsWith("transfer-encoding:") && low.contains("chunked")) parts = true;
            }
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            if (parts) {
                for (int n; (n = number(line(in).replaceFirst(";.*", "").strip(), 16)) > 0; line(in)) take(in, all, n);
            } else if (length >= 0) take(in, all, length);
            else {
                byte[] some = new byte[1 << 14];
                for (int n; (n = in.read(some)) > 0; ) {
                    all.write(some, 0, n);
                    if (all.size() > MOST) throw new IOException("too much");
                }
            }
            return new Raw(code, all.toByteArray());
        }
    }

    private static int number(String s, int base) throws IOException {
        try {
            int n = Integer.parseInt(s, base);
            if (n >= 0) return n;
        } catch (NumberFormatException e) {
            // said below
        }
        throw new IOException("odd length");
    }

    private static int status(InputStream in) throws IOException {
        String[] w = line(in).split(" ");
        if (w.length < 2 || !w[0].startsWith("HTTP/1.")) throw new IOException("not http");
        return number(w[1], 10);
    }

    private static void take(InputStream in, ByteArrayOutputStream to, int n) throws IOException {
        if (n > MOST - to.size()) throw new IOException("too much");
        byte[] b = in.readNBytes(n);
        if (b.length < n) throw new EOFException();
        to.write(b, 0, n);
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new EOFException();
            if (b.length() > 16_000) throw new IOException("too much");
            if (c != '\r') b.append((char) c);
        }
        return b.toString();
    }

    /** Home Assistant's WebSocket: text both ways, one message at a time. */
    public static final class Line implements Closeable {
        private final Socket s;
        private final InputStream in;
        private final OutputStream out;
        private final SecureRandom random = new SecureRandom();

        public Line(String base, Home home) throws IOException {
            s = connect(base, home);
            try {
                in = new BufferedInputStream(s.getInputStream(), 1 << 16);
                out = s.getOutputStream();
                byte[] key = new byte[16];
                random.nextBytes(key);
                out.write((head(base, "GET", "/api/websocket", null) + "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + Base64.getEncoder().encodeToString(key) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                if (status(in) != 101) throw new IOException("no websocket");
                while (!line(in).isEmpty()) {
                    // nothing in there she needs
                }
            } catch (IOException e) {
                s.close();
                throw e;
            }
        }

        public void send(String text) throws IOException {
            frame(1, text.getBytes(StandardCharsets.UTF_8));
        }

        private synchronized void frame(int kind, byte[] b) throws IOException {
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            f.write(0x80 | kind);
            if (b.length < 126) f.write(0x80 | b.length);
            else if (b.length < 65536) {
                f.write(0x80 | 126);
                f.write(b.length >> 8);
                f.write(b.length);
            } else {
                f.write(0x80 | 127);
                for (int k = 56; k >= 0; k -= 8) f.write((int) ((long) b.length >> k));
            }
            byte[] mask = new byte[4];
            random.nextBytes(mask);
            f.write(mask);
            for (int k = 0; k < b.length; k++) f.write(b[k] ^ mask[k & 3]);
            out.write(f.toByteArray());
            out.flush();
        }

        /** For one that stays open to listen: Home Assistant says something at least every 55 seconds, if only "still there?". */
        public void patient() throws IOException {
            s.setSoTimeout(75_000);
        }

        /** The next message, however many pieces it comes in. */
        public String next() throws IOException {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            while (true) {
                int a = in.read(), b = in.read();
                if (b < 0) throw new EOFException();
                long n = b & 127;
                if (n >= 126) {
                    int bytes = n == 126 ? 2 : 8;
                    n = 0;
                    for (int k = 0; k < bytes; k++) n = n << 8 | in.read() & 0xFF;
                }
                if ((b & 128) != 0 || n < 0 || n > MOST) throw new IOException("odd frame");
                ByteArrayOutputStream one = (a & 15) >= 8 ? new ByteArrayOutputStream() : all;
                take(in, one, (int) n);
                switch (a & 15) {
                    case 8 -> throw new EOFException();
                    case 9 -> frame(10, one.toByteArray());
                    case 10 -> {
                    }
                    default -> {
                        if ((a & 128) != 0) return all.toString(StandardCharsets.UTF_8);
                    }
                }
            }
        }

        @Override
        public void close() throws IOException {
            s.close();
        }
    }
}
