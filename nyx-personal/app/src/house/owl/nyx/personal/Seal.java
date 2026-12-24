package house.owl.nyx.personal;

import android.content.Context;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Email on its way to WiseOwl's model and back: AES-256-GCM with a key only this phone and WiseOwl have. The same as phone-mail's seal and unseal. */
final class Seal {
    private Seal() {
    }

    private static Cipher cipher(Context c, int mode, byte[] nonce, String way) throws GeneralSecurityException, IOException {
        String k = Keys.get(c, Gmail.SEAL);
        if (k == null) throw new IOException("no mail key");
        byte[] key = Base64.decode(k, Base64.NO_WRAP);
        if (key.length != 32) throw new IOException("no mail key");
        Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
        x.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        x.updateAAD(("nyx-mail/1 " + way).getBytes(StandardCharsets.UTF_8));
        return x;
    }

    static String up(Context c, String s) throws IOException {
        try {
            byte[] n = new byte[12];
            new java.security.SecureRandom().nextBytes(n);
            byte[] out = cipher(c, Cipher.ENCRYPT_MODE, n, "up").doFinal(s.getBytes(StandardCharsets.UTF_8)), all = new byte[12 + out.length];
            System.arraycopy(n, 0, all, 0, 12);
            System.arraycopy(out, 0, all, 12, out.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (GeneralSecurityException e) {
            throw new IOException("seal", e);
        }
    }

    static String down(Context c, String box) throws IOException {
        try {
            byte[] all = Base64.decode(box, Base64.NO_WRAP);
            if (all.length < 28) throw new IOException("seal");
            return new String(cipher(c, Cipher.DECRYPT_MODE, java.util.Arrays.copyOf(all, 12), "down").doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("seal", e);
        }
    }
}
