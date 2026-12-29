package house.owl.nyx.personal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.StrongBoxUnavailableException;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.function.Consumer;

/**
 * The front door lock (hermes/phone-door on WiseOwl). A key in the phone's secure chip signs "lock" or "unlock" with a number WiseOwl
 * gave out for this one time, and it signs only after a fingerprint, once per finger. No model sees or sends any of it.
 */
final class Door {
    private static final String ALIAS = "nyx-door", STORE = "AndroidKeyStore";
    private static final Handler main = new Handler(Looper.getMainLooper());

    private Door() {
    }

    private static KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore k = KeyStore.getInstance(STORE);
        k.load(null);
        return k;
    }

    static boolean there() {
        try {
            return store().containsAlias(ALIAS);
        } catch (GeneralSecurityException | IOException e) {
            return false;
        }
    }

    /** A new key; the old one, if any, is gone. A fingerprint added later makes it useless, on purpose. */
    static void make() throws GeneralSecurityException {
        try {
            make(true);
        } catch (StrongBoxUnavailableException e) {
            make(false);
        }
    }

    private static void make(boolean chip) throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG).setInvalidatedByBiometricEnrollment(true)
                .setUnlockedDeviceRequired(true).setIsStrongBoxBacked(chip).build());
        g.generateKeyPair();
    }

    static void forget() {
        try {
            store().deleteEntry(ALIAS);
        } catch (GeneralSecurityException | IOException e) {
            // nothing there
        }
    }

    /** The public half, for WiseOwl. */
    static String key() {
        try {
            Certificate c = store().getCertificate(ALIAS);
            return c == null ? null : Base64.encodeToString(c.getPublicKey().getEncoded(), Base64.NO_WRAP);
        } catch (GeneralSecurityException | IOException e) {
            return null;
        }
    }

    /** "chip" (its own secure chip), "cpu" (the processor's secure part) or "software". */
    static String level() {
        try {
            KeyInfo i = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).getKeySpec((PrivateKey) store().getKey(ALIAS, null), KeyInfo.class);
            return switch (i.getSecurityLevel()) {
                case KeyProperties.SECURITY_LEVEL_STRONGBOX -> "chip";
                case KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "cpu";
                default -> "software";
            } + (i.isUserAuthenticationRequirementEnforcedBySecureHardware() ? ", fingerprint enforced by hardware" : ", fingerprint NOT enforced by hardware");
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            return "unknown";
        }
    }

    /** Ready to sign, but only a fingerprint lets it finish. Throws KeyPermanentlyInvalidatedException when fingerprints changed. */
    static Signature signature() throws GeneralSecurityException, IOException {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign((PrivateKey) store().getKey(ALIAS, null));
        return s;
    }

    /** What the lock says now and the number for one change: {"door":…, "nonce":…}. Not on the main thread. */
    static JSONObject ask(Context c) throws IOException, JSONException {
        return Hermes.door(c, "[[door ask]]", "Front door: what does the lock say? (no model)");
    }

    static void state(Context c, Consumer<String> say) {
        Hermes.background(() -> {
            String line;
            try {
                JSONObject a = ask(c);
                line = a.has("door") ? says(a.getString("door")) : "The house didn't tell me about the front door just now.";
            } catch (IOException | JSONException e) {
                Journal.put(c, "door failed", "error", e.getClass().getSimpleName());
                line = "I can't reach the lock right now.";
            }
            String l = line;
            main.post(() -> say.accept(l));
        });
    }

    static String says(String state) {
        return switch (state) {
            case "locked" -> "The front door is locked.";
            case "unlocked" -> "The front door is unlocked.";
            case "jammed" -> "The front door lock says it's jammed. Please take a look at it.";
            default -> "The lock isn't answering, so I don't know if the front door is locked.";
        };
    }

    /** After the finger: signs, sends, and tells what the lock says then. */
    static void go(Context c, String action, String nonce, Signature s) {
        Hermes.background(() -> {
            String line;
            try {
                s.update(("nyx-door/1\n" + action + "\nlock.front_door_lock\n" + nonce).getBytes(StandardCharsets.UTF_8));
                String sig = Base64.encodeToString(s.sign(), Base64.NO_WRAP);
                long t0 = SystemClock.elapsedRealtime();
                JSONObject a = Hermes.door(c, "[[door " + action + " " + nonce + " " + sig + "]]", "Front door: " + action + ", with your fingerprint (no model)");
                String error = a.optString("error", null), want = action + "ed", state = a.optString("door", "");
                // this lock reports through its maker's cloud, which can take a little longer
                for (int k = 0; k < 3 && error == null && !state.equals(want) && !state.equals("jammed"); k++) {
                    SystemClock.sleep(4000);
                    state = ask(c).optString("door", state);
                }
                if (error == null && state.equals(want)) History.did(c, action.equals("lock") ? "Locked the front door" : "Unlocked the front door");
                Journal.put(c, "door", "action", action, "state", state, "error", error, "ms", SystemClock.elapsedRealtime() - t0);
                line = error == null ? state.equals(want) || state.equals("jammed") ? says(state) : "I sent it, but the lock hasn't confirmed it. Please check the door."
                        : switch (error) {
                    case "no key" -> "Your home computer doesn't know this phone's door key yet, so nothing changed.";
                    case "too late" -> "That took too long, so nothing changed. Ask me again.";
                    case "not signed" -> "Your home computer didn't accept this phone's signature, so nothing changed.";
                    default -> "I couldn't confirm that with the lock. Please check the door.";
                };
            } catch (GeneralSecurityException e) {
                Journal.put(c, "door failed", "error", e.getClass().getSimpleName());
                line = "The phone wouldn't sign that, so nothing changed.";
            } catch (IOException | JSONException e) {
                Journal.put(c, "door failed", "error", e.getClass().getSimpleName());
                line = "I lost the connection, so I can't say if that worked. Please check the door.";
            }
            String l = line;
            main.post(() -> Assistant.tell(l));
        });
    }
}
