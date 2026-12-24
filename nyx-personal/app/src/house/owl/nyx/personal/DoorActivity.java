package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.security.keystore.KeyPermanentlyInvalidatedException;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Signature;

/** Android's own fingerprint question, naming what will happen to the door. Leaving it cancels. */
public final class DoorActivity extends Activity {
    private final CancellationSignal cancel = new CancellationSignal();
    private boolean done;

    static Intent intent(Context c, String action) {
        return new Intent(c, DoorActivity.class).putExtra("action", action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String action = "lock".equals(getIntent().getStringExtra("action")) ? "lock" : "unlock";
        if (b != null) {                              // Android made it again: the old question is gone, so ask Nyx again
            finish();
            return;
        }
        Context app = getApplicationContext();
        Hermes.background(() -> {
            JSONObject a = null;
            try {
                a = Door.ask(app);
            } catch (IOException | JSONException e) {
                Journal.put(app, "door failed", "error", e.getClass().getSimpleName());
            }
            JSONObject got = a;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String nonce = got == null ? "" : got.optString("nonce");
                if (nonce.isEmpty()) end("I can't reach the lock right now, so nothing changed.");
                else prompt(action, nonce, got.optString("door"));
            });
        });
    }

    private void prompt(String action, String nonce, String state) {
        Signature s;
        try {
            s = Door.signature();
        } catch (KeyPermanentlyInvalidatedException e) {
            Door.forget();
            end("The fingerprints on this phone changed, so its door key no longer works. Set up the front door again in the Nyx app.");
            return;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Journal.put(this, "door failed", "error", e.getClass().getSimpleName());
            end("The phone couldn't use its door key, so nothing changed.");
            return;
        }
        String now = state.equals("locked") || state.equals("unlocked") ? "The lock says it's " + (state.equals(action + "ed") ? "already " : "") + state + "." : "The lock isn't saying whether it's locked.";
        new BiometricPrompt.Builder(this).setTitle(action.equals("lock") ? "Lock the front door?" : "Unlock the front door?").setDescription(now)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setConfirmationRequired(true)
                .setNegativeButton("Cancel", getMainExecutor(), (d, w) -> end("Okay, I left the door alone.")).build()
                .authenticate(new BiometricPrompt.CryptoObject(s), cancel, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        if (done) return;
                        Door.go(getApplicationContext(), action, nonce, r.getCryptoObject().getSignature());
                        end(action.equals("lock") ? "Locking the front door…" : "Unlocking the front door…");
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence why) {
                        end(code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT || code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT
                                ? "Too many tries with the finger, so nothing changed. Unlock the phone with your PIN and try later." : "Okay, I left the door alone.");
                    }
                });
    }

    private void end(String line) {
        if (done) return;
        done = true;
        finish();
        if (line != null) Assistant.tell(line);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!done) {
            done = true;
            cancel.cancel();
            finish();
        }
    }
}
