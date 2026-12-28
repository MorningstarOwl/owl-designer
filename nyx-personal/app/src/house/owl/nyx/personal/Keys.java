package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Keys you gave her, encrypted with one that never leaves the phone's own Android Keystore. Never logged, never shown again. */
final class Keys {
    private static final String ALIAS = "nyx-keys", KIND = "AES/GCM/NoPadding";

    private Keys() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("keys", 0);
    }

    static boolean has(Context c, String name) {
        return prefs(c).contains(name);
    }

    static java.util.Set<String> names(Context c) {
        return java.util.Set.copyOf(prefs(c).getAll().keySet());
    }

    static void forget(Context c, String name) {
        prefs(c).edit().remove(name).apply();
    }

    static boolean put(Context c, String name, String value) {
        try {
            Cipher k = Cipher.getInstance(KIND);
            k.init(Cipher.ENCRYPT_MODE, secret());
            byte[] iv = k.getIV(), out = k.doFinal(value.getBytes(StandardCharsets.UTF_8));
            return prefs(c).edit().putString(name, Base64.encodeToString(iv, Base64.NO_WRAP) + " " + Base64.encodeToString(out, Base64.NO_WRAP)).commit();
        } catch (GeneralSecurityException | java.io.IOException e) {
            Journal.put(c, "key not kept", "error", e.getClass().getSimpleName());
            return false;
        }
    }

    static String get(Context c, String name) {
        String s = prefs(c).getString(name, null);
        if (s == null) return null;
        try {
            String[] p = s.split(" ");
            Cipher k = Cipher.getInstance(KIND);
            k.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(k.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | java.io.IOException | RuntimeException e) {
            Journal.put(c, "key unreadable", "error", e.getClass().getSimpleName());
            return null;
        }
    }

    private static SecretKey secret() throws GeneralSecurityException, java.io.IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.getKey(ALIAS, null) instanceof SecretKey k) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
}
