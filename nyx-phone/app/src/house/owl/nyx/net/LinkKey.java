package house.owl.nyx.net;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The shared key of the phone↔hub audio link, kept the way the app keeps its other secrets: an AES key that never leaves
 * the Android keystore encrypts the 32 hex characters, and only the ciphertext sits in SharedPreferences.
 *
 * <p>It is the same value as the hub's {@code /etc/owl-node/phone.key}. Put it on the phone once — from a prompt, from
 * the admin API, or from {@code nyx-phone/tools/nyx link-key} — and nothing else ever needs to know it.
 */
public final class LinkKey {
    private static final String TAG = "NyxLinkKey";
    private static final String PREFS = "nyx-link", ENTRY = "key", KEYSTORE = "AndroidKeyStore", ALIAS = "nyx-link-key";

    private LinkKey() { }

    private static SecretKey alias() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    /** Store the 32 hex characters. Refuses anything the hub would refuse, so a typo is caught here. */
    public static void put(Context ctx, String hex) throws Exception {
        String k = hex == null ? "" : hex.trim().toLowerCase();
        if (!k.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("a link key is 32 hex characters");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, alias());
        byte[] ct = c.doFinal(k.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        byte[] iv = c.getIV();
        byte[] both = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, both, 0, iv.length);
        System.arraycopy(ct, 0, both, iv.length, ct.length);
        prefs(ctx).edit().putString(ENTRY, Base64.encodeToString(both, Base64.NO_WRAP)).apply();
    }

    /** The key, or null when none has been set (or the keystore entry is gone — a reinstall wipes it). */
    public static String get(Context ctx) {
        String s = prefs(ctx).getString(ENTRY, null);
        if (s == null) return null;
        try {
            byte[] both = Base64.decode(s, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, alias(), new GCMParameterSpec(128, both, 0, 12));
            return new String(c.doFinal(both, 12, both.length - 12), java.nio.charset.StandardCharsets.US_ASCII);
        } catch (Exception e) {
            Log.w(TAG, "the stored link key cannot be read", e);     // never log the value itself
            return null;
        }
    }

    public static boolean has(Context ctx) { return get(ctx) != null; }

    public static void clear(Context ctx) { prefs(ctx).edit().remove(ENTRY).apply(); }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
