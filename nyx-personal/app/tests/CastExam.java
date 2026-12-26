import house.owl.nyx.brain.CastWire;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.HexFormat;

/** CastWire against owl-node's own cast_audio.Server and screen/phone.py, started by cast-exam.py: both ports, then the key. */
public class CastExam {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static String refused(int port, byte[] key) {
        try (CastWire w = CastWire.open(InetAddress.getLoopbackAddress(), port, key)) {
            return "let in";
        } catch (CastWire.Over e) {
            return e.why;
        } catch (IOException e) {
            return e.toString();
        }
    }

    public static void main(String[] a) throws Exception {
        int port = Integer.parseInt(a[0]);
        byte[] key = HexFormat.of().parseHex(a[2]);
        short[] pcm = new short[960];
        check("a wrong key is refused", refused(port, new byte[32]).equals("key"));
        CastWire first = CastWire.open(InetAddress.getLoopbackAddress(), port, key);
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (i * 68 - 32768);
        first.play(pcm, pcm.length, 1);
        first.play(pcm, pcm.length, 0.5f);                  // the script checks that both arrived
        Thread.sleep(300);
        CastWire second = CastWire.open(InetAddress.getLoopbackAddress(), port, key);
        String why = "still playing";
        try {
            for (int i = 0; i < 200; i++) {
                first.play(pcm, pcm.length, 1);
                Thread.sleep(5);
            }
        } catch (CastWire.Over e) {
            why = e.why;
        } catch (IOException e) {
            why = e.toString();
        }
        check("the phone that lost its place knows why (" + why + ")", why.equals("taken"));
        second.play(pcm, pcm.length, 1);
        second.close();

        int screen = Integer.parseInt(a[1]);
        check("sound isn't let in as a screen", refused(screen, key).equals("key"));
        CastWire tv = CastWire.openScreen(InetAddress.getLoopbackAddress(), screen, key);
        tv.show('C', 0, ByteBuffer.wrap("setup".getBytes()));
        byte[] big = new byte[500_000];
        java.util.Arrays.fill(big, (byte) 7);
        tv.show('K', 10_000_000, ByteBuffer.wrap(big));
        tv.show('K', 9_000_000, ByteBuffer.wrap("late".getBytes()));
        Thread.sleep(500);
        check("the TV asks for a fresh picture, once", tv.wantsFresh() && !tv.wantsFresh());
        CastWire.openScreen(InetAddress.getLoopbackAddress(), screen, key);
        why = "still shown";
        try {
            for (int i = 0; i < 200; i++, Thread.sleep(5)) tv.show('P', 0, ByteBuffer.wrap(new byte[1000]));
        } catch (CastWire.Over e) {
            why = e.why;
        }
        check("a phone whose picture was replaced knows it (" + why + ")", why.equals("taken"));
        System.exit(bad);
    }
}
