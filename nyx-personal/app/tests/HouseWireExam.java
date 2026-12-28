import house.owl.nyx.brain.HouseWire;
import java.io.*; import java.net.*; import java.nio.charset.StandardCharsets; import java.security.KeyStore; import java.util.*; import java.util.concurrent.*;
import javax.net.ssl.*;
/** The small HTTP and WebSocket client, against a server in here: where it may go, and answers that are cut short or odd. tests/house-exam.sh */
public final class HouseWireExam {
    static int ok, n;
    static void is(Object got, Object want, String what) { n++; if (Objects.equals(got, want)) ok++; else System.out.println("X " + what + ": got {" + got + "} wanted {" + want + "}"); }
    static final BlockingQueue<String> asked = new LinkedBlockingQueue<>();
    static int serve(ServerSocket s, byte[] answer) { Thread t = new Thread(() -> { while (true) try (Socket c = s.accept()) { InputStream in = c.getInputStream(); byte[] b = new byte[4096]; int k = in.read(b); asked.add(k < 0 ? "" : new String(b, 0, k, StandardCharsets.UTF_8)); c.getOutputStream().write(answer); c.getOutputStream().flush(); Thread.sleep(50); } catch (Exception e) { if (s.isClosed()) return; } }); t.setDaemon(true); t.start(); return s.getLocalPort(); }
    static int serve(String answer) throws IOException { return serve(new ServerSocket(0, 5, InetAddress.getLoopbackAddress()), answer.getBytes(StandardCharsets.UTF_8)); }
    /** As if this computer were an address inside the house. */
    static HouseWire.Home at(byte[] ip) { return new HouseWire.Home() {
        public InetAddress[] find(String h) throws IOException { return new InetAddress[]{InetAddress.getByAddress(h, ip)}; }
        public Socket socket() { return new Socket() { @Override public void connect(SocketAddress a, int ms) throws IOException { super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), ((InetSocketAddress) a).getPort()), ms); } }; } }; }
    static final HouseWire.Home HOME = at(new byte[]{(byte) 192, (byte) 168, 1, 9});
    static String ask(String base, HouseWire.Home h, String body) { try { HouseWire.Reply r = HouseWire.ask(base, h, "/api/x", "secret-pass", body == null ? null : "application/json", body); return r.code() + " " + r.body(); } catch (HouseWire.NotSent e) { return "not sent"; } catch (IOException e) { return "broken"; } }
    public static void main(String[] x) throws Exception {
        String[][] a = {{"homeassistant.local", "http://homeassistant.local:8123"}, {"192.168.1.20:8123", "http://192.168.1.20:8123"}, {"192.168.1.20", "http://192.168.1.20:8123"}, {"http://HA.local:8123/", "http://ha.local:8123"}, {"home.example.com", "https://home.example.com"}, {"https://home.example.com:8443/", "https://home.example.com:8443"}, {"ha", "http://ha:8123"},
                {"https://home.example.com/lovelace", null}, {"https://me:pw@home.example.com", null}, {"ftp://a.example.com", null}, {"", null}, {"http://", null}, {"a b", null}, {"https://a.example.com:99999", null}, {"https://a.example.com:0", null}, {"https://a.example.com?x=1", null}, {"http://evil.example.com#@192.168.1.2", null}, {"home.example.com\r\nX: y", null}};
        for (String[] s : a) is(HouseWire.address(s[0]), s[1], "address " + s[0]);
        for (String s : new String[]{"192.168.1.5", "10.0.0.2", "172.16.4.4", "169.254.1.1", "fd12::1", "fe80::1"}) is(HouseWire.inside(InetAddress.getByName(s)), true, s);
        for (String s : new String[]{"8.8.8.8", "172.32.0.1", "193.168.1.5", "127.0.0.1", "2001:db8::1", "::1", "100.64.0.1", "0.0.0.0"}) is(HouseWire.inside(InetAddress.getByName(s)), false, s);
        int p = serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"); String h = "http://ha.local:" + p;
        is(ask(h, HOME, null), "200 hello", "length"); String q = asked.take(); is(q.startsWith("GET /api/x HTTP/1.1\r\nHost: ha.local:" + p + "\r\n") && q.contains("Bearer secret-pass"), true, "the request");
        is(ask(h, HOME, "{\"a\":\"\u00e9\"}"), "200 hello", "post"); q = asked.take(); is(q.contains("Content-Length: 10\r\n") && q.startsWith("POST"), true, "its length in bytes");
        // without encryption it goes nowhere but to an address in the house, and not a word is sent
        is(ask(h, null, null), "not sent", "not at home"); is(ask(h, at(new byte[]{8, 8, 8, 8}), null), "not sent", "a name that leads out of the house"); is(ask(h, at(new byte[]{127, 0, 0, 1}), null), "not sent", "the phone itself"); is(asked.poll(200, TimeUnit.MILLISECONDS), null, "nothing was asked");
        is(ask("http://ha.local:" + serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nhel\r\n2;x=y\r\nlo\r\n0\r\n\r\n"), HOME, null), "200 hello", "chunks"); is(ask("http://ha.local:" + serve("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n"), HOME, null), "401 ", "401");
        int before = asked.size(); is(ask("http://ha.local:" + serve("HTTP/1.1 302 Found\r\nLocation: http://ha.local:" + p + "/\r\nContent-Length: 0\r\n\r\n"), HOME, null), "302 ", "a redirect isn't followed"); is(asked.size(), before + 1, "asked once");
        is(ask("http://ha.local:" + serve("HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\nhel"), HOME, "{}"), "broken", "cut short"); is(ask("http://ha.local:" + serve("HTTP/1.1 200 OK\r\nContent-Length: 2000000000\r\n\r\n"), HOME, null), "broken", "far too much"); is(ask("http://ha.local:" + serve("HTTP/1.1 200 OK\r\nContent-Length: -5\r\n\r\n"), HOME, null), "broken", "odd length"); is(ask("http://ha.local:" + serve("SSH-2.0-x\r\n"), HOME, null), "broken", "not http");
        try (ServerSocket s = new ServerSocket(0)) { int free = s.getLocalPort(); s.close(); is(ask("http://ha.local:" + free, HOME, "{}"), "not sent", "nobody there"); }
        asked.clear(); is(new String(HouseWire.picture(h, HOME, "/api/media_player_proxy/media_player.bed_2?token=ab&cache=9f")), "hello", "a cover"); q = asked.take(); is(q.startsWith("GET /api/media_player_proxy/media_player.bed_2?token=ab&cache=9f ") && !q.contains("Bearer"), true, "asked without her pass");
        for (String no : new String[]{"https://elsewhere.example/x.jpg", "//elsewhere.example/x.jpg", "/api/states", "/api/media_player_proxy/../states", "/api/media_player_proxy/lock.front?x", "/api/media_player_proxy/media_player.x/../../states", "/api/media_player_proxy/media_player.x?a b", ""}) is(HouseWire.picture(h, HOME, no), null, "no picture: " + no);
        is(asked.isEmpty(), true, "and nothing was asked");
        try { HouseWire.ask(h, HOME, "/x HTTP/1.1\r\nX: y", "t", null, null); is("sent", "refused", "a line break in the path"); } catch (IOException e) { is(1, 1, ""); }
        // a certificate nobody vouches for: not a word is sent
        KeyStore ks = KeyStore.getInstance("PKCS12"); try (InputStream in = new FileInputStream(x[0])) { ks.load(in, "changeit".toCharArray()); } KeyManagerFactory k = KeyManagerFactory.getInstance("PKIX"); k.init(ks, "changeit".toCharArray()); SSLContext c = SSLContext.getInstance("TLS"); c.init(k.getKeyManagers(), null, null);
        asked.clear(); int sp = serve(c.getServerSocketFactory().createServerSocket(0, 5, InetAddress.getLoopbackAddress()), "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi".getBytes()); is(ask("https://localhost:" + sp, null, null), "not sent", "own certificate"); q = asked.poll(300, TimeUnit.MILLISECONDS); is(q == null || q.isEmpty(), true, "nothing was asked");
        // the same one trusted: right for localhost, wrong for another name
        TrustManagerFactory t = TrustManagerFactory.getInstance("PKIX"); t.init(ks); SSLContext mine = SSLContext.getInstance("TLS"); mine.init(null, t.getTrustManagers(), null); SSLContext.setDefault(mine);
        is(ask("https://localhost:" + sp, null, null), "200 hi", "a good certificate"); is(ask("https://127.0.0.1:" + sp, null, null), "not sent", "a certificate for another name");
        System.out.println(ok + " of " + n);
        System.exit(0);
    }
}
