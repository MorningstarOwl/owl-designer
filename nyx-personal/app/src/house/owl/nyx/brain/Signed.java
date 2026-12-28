package house.owl.nyx.brain;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The kiosk's tools over Wi-Fi: each request is signed with a key only the phone and the computer have, and the key itself never goes
 * over the air. "Authorization: Nyx TIME.ONCE.BODY.SIGN": the second it was made, a random word used once, the SHA-256 of the body and
 * the HMAC-SHA256 of all of it with the method and the address. Good for two minutes, once. What is sent isn't secret, for the home's
 * Wi-Fi is what keeps that. Plain Java: tests/SignedExam.java.
 */
public final class Signed {
    public static final int GOOD_S = 120;
    private static final int MOST = 20_000;
    private final Map<String, Long> used = new HashMap<>();
    /** Nothing signed before this is taken: what was used before a restart isn't remembered. */
    private final long since;

    /** What a good request says its body is. */
    public record Good(String body) {
    }

    public Signed(long nowS) {
        since = nowS;
    }

    public static String words(String method, String target, String time, String once, String body) {
        return method + "\n" + target + "\n" + time + "\n" + once + "\n" + body;
    }

    public static String sign(byte[] key, String words) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return hex(m.doFinal(words.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    /** Null unless it is right, fresh and new. */
    public synchronized Good check(byte[] key, String method, String target, String header, long nowS) {
        if (key == null || key.length < 32 || header == null || !header.matches("Nyx \\d{9,11}\\.[0-9a-zA-Z]{16,64}\\.[0-9a-f]{64}\\.[0-9a-f]{64}")) return null;
        String[] p = header.substring(4).split("\\.");
        if (!MessageDigest.isEqual(sign(key, words(method, target, p[0], p[1], p[2])).getBytes(StandardCharsets.US_ASCII), p[3].getBytes(StandardCharsets.US_ASCII))) return null;
        long t = Long.parseLong(p[0]);
        if (Math.abs(nowS - t) > GOOD_S || t < since) return null;
        for (Iterator<Long> i = used.values().iterator(); i.hasNext(); ) if (i.next() < nowS - GOOD_S) i.remove();
        if (used.size() >= MOST || used.putIfAbsent(p[1], t) != null) return null;
        return new Good(p[2]);
    }
}
