package house.owl.nyx.personal;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Words that stay on this phone, encrypted with a key that never leaves its secure hardware. Not on the main thread. */
final class Vault {
    private static final String ALIAS = "nyx-history";

    private Vault() {
    }

    static byte[] seal(String s) throws GeneralSecurityException, IOException {
        Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
        k.init(Cipher.ENCRYPT_MODE, key());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(k.getIV());
        out.write(k.doFinal(s.getBytes(StandardCharsets.UTF_8)));
        return out.toByteArray();
    }

    static String open(byte[] b) throws GeneralSecurityException, IOException {
        Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
        k.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, b, 0, 12));
        return new String(k.doFinal(Arrays.copyOfRange(b, 12, b.length)), StandardCharsets.UTF_8);
    }

    /** Whole or not at all: a phone that goes off in the middle leaves the old one. */
    static void write(File f, String s) throws GeneralSecurityException, IOException {
        File half = new File(f.getPath() + ".new");
        Files.write(half.toPath(), seal(s));
        Files.move(half.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Null when there is none. */
    static String read(File f) throws GeneralSecurityException, IOException {
        return f.exists() ? open(Files.readAllBytes(f.toPath())) : null;
    }

    private static synchronized SecretKey key() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.getKey(ALIAS, null) instanceof SecretKey k) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
}
