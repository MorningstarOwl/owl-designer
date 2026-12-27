package house.owl.nyx.personal;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.function.Consumer;

/**
 * Waits on this phone for the browser to come back from Home Assistant's sign-in page. Home Assistant sends it only to an address
 * that belongs to who is asking; one on the phone itself needs no website that names the app. She never sees your password.
 */
final class SignIn implements Closeable {
    private static final int WAIT_MS = 10 * 60_000;
    private final ServerSocket door;
    private final String state;
    final String client;

    /** `code`: gets the one-time code, or null when nobody came; on a thread of its own. */
    SignIn(Consumer<String> code) throws IOException {
        door = new ServerSocket(0, 4, InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1}));
        door.setSoTimeout(WAIT_MS);
        client = "http://127.0.0.1:" + door.getLocalPort() + "/";
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        state = HexFormat.of().formatHex(b);
        new Thread(() -> code.accept(hear()), "sign in").start();
    }

    /** The page to open in the browser. */
    String page(String base) {
        return base + "/auth/authorize?response_type=code&client_id=" + e(client) + "&redirect_uri=" + e(client + "nyx") + "&state=" + state;
    }

    private static String e(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private String hear() {
        try (door) {
            while (true) {
                try (Socket s = door.accept()) {
                    s.setSoTimeout(5_000);
                    String[] w = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII)).readLine().split(" ");
                    String code = null, mine = null;
                    if (w.length > 1 && w[0].equals("GET") && w[1].startsWith("/nyx?")) for (String q : w[1].substring(5).split("&")) {
                        if (q.startsWith("code=")) code = java.net.URLDecoder.decode(q.substring(5), StandardCharsets.UTF_8);
                        if (q.startsWith("state=")) mine = q.substring(6);
                    }
                    boolean ok = code != null && !code.isEmpty() && state.equals(mine);
                    String page = "<!doctype html><meta name=viewport content='width=device-width'><title>Nyx</title><body style='font:20px sans-serif;text-align:center;padding:3em 1em'>"
                            + (ok ? "<h1>Signed in</h1><p>You can close this page and go back to Nyx." : "<p>Nothing here.");
                    s.getOutputStream().write(("HTTP/1.1 " + (ok ? "200 OK" : "404 Not Found") + "\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Length: " + page.length() + "\r\n\r\n" + page).getBytes(StandardCharsets.US_ASCII));
                    s.getOutputStream().flush();
                    // any other app on the phone could knock here; only the page she opened knows the state
                    if (ok) return code;
                } catch (java.net.SocketTimeoutException e) {
                    if (door.isClosed() || System.nanoTime() - begun > WAIT_MS * 1_000_000L) return null;
                } catch (RuntimeException e) {
                    // not a request
                }
            }
        } catch (IOException e) {
            return null;                    // closed, or nobody came
        }
    }

    private final long begun = System.nanoTime();

    @Override
    public void close() throws IOException {
        door.close();
    }
}
