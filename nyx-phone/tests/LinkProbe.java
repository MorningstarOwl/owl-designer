package house.owl.nyx.test;

import house.owl.nyx.net.Link;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Exercises {@link Link} against a real hub — no Android, no phone. Not part of the APK: compile it directly.
 *
 * <pre>
 *   javac -d /tmp/nyxprobe nyx-phone/app/src/house/owl/nyx/net/Link.java nyx-phone/tests/LinkProbe.java
 *   java -cp /tmp/nyxprobe house.owl.nyx.test.LinkProbe 192.168.1.241 10710 ~/hub-phone.key 16000 1 5
 *                                                                  host          port  key file          rate ch s
 * </pre>
 *
 * It says hello, sends a 440 Hz tone up for as long as it runs, and reports what comes back — bytes, chunks and peak.
 * A hub with no room wired to the phone's speaker sends nothing, which is a pass for the upload and a "nothing to hear"
 * for the download.
 */
public final class LinkProbe {
    public static void main(String[] args) throws Exception {
        if (args.length < 5) {
            System.err.println("usage: LinkProbe <host> <port> <key-file> <rate> <channels> [seconds]");
            System.exit(2);
        }
        String host = args[0];
        int port = Integer.parseInt(args[1]);
        String key = new String(Files.readAllBytes(new File(args[2]).toPath())).trim();
        int rate = Integer.parseInt(args[3]), ch = Integer.parseInt(args[4]);
        double secs = args.length > 5 ? Double.parseDouble(args[5]) : 5;

        long t0 = System.nanoTime();
        Link link = Link.open(host, port, key, rate, ch, 4000);
        System.out.printf("hello accepted in %d ms: %d Hz %d ch%n", (System.nanoTime() - t0) / 1_000_000, link.rate(), link.channels());

        final long[] down = {0, 0, 0};                 // bytes, chunks, peak
        final boolean[] done = {false};
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[8192];
            try {
                int n;
                while ((n = link.read(buf)) > 0) {
                    down[0] += n;
                    down[1]++;
                    for (int i = 0; i + 1 < n; i += 2) {
                        int s = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
                        if (Math.abs(s) > down[2]) down[2] = Math.abs(s);
                    }
                }
            } catch (Exception ignored) { }
            done[0] = true;
        }, "probe-reader");
        reader.setDaemon(true);
        reader.start();

        // a 440 Hz tone at about a quarter of full scale, in 20 ms frames, so the hub sees a steady stream
        int frameSamples = Math.max(1, rate / 50);
        byte[] frame = new byte[frameSamples * 2 * ch];
        long sent = 0, start = System.nanoTime();
        double phase = 0;
        while ((System.nanoTime() - start) / 1e9 < secs) {
            double step = 2 * Math.PI * 440 / rate;
            for (int i = 0; i < frameSamples; i++) {
                short v = (short) (8000 * Math.sin(phase));
                phase += step;
                for (int c = 0; c < ch; c++) {
                    int o = (i * ch + c) * 2;
                    frame[o] = (byte) (v & 0xff);
                    frame[o + 1] = (byte) ((v >> 8) & 0xff);
                }
            }
            link.write(frame, 0, frame.length);
            sent += frame.length;
            long due = start + (long) (sent / (double) (rate * 2 * ch) * 1e9);
            long wait = (due - System.nanoTime()) / 1_000_000;
            if (wait > 0) Thread.sleep(wait);
        }
        System.out.printf("sent %d bytes (%.2f s of %d Hz %d ch) in %.2f s%n", sent, secs, rate, ch, (System.nanoTime() - start) / 1e9);

        Thread.sleep(300);
        link.close();
        reader.join(2000);
        List<String> parts = new ArrayList<>();
        parts.add("down " + down[0] + " bytes in " + down[1] + " chunks");
        parts.add("peak " + down[2]);
        parts.add(done[0] ? "the hub closed the turn" : "the turn was still open when we closed it");
        System.out.println(String.join(", ", parts));
    }
}
