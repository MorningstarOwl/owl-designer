package house.owl.nyx.personal;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.SystemClock;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.os.Bundle;

/** Asks for your fingerprint or PIN, then hands the same request back to her. */
public final class UnlockActivity extends Activity {
    /** Kept here, not in the intent, so the request doesn't pass through the system. */
    private static final long KEEP_MS = 30_000;
    private static String words;
    private static long until;
    private static BroadcastReceiver present;

    /**
     * Android's own PIN pad, then the same request. Android may cancel our dismiss request the moment her panel closes and
     * leave the pad up, so what counts is the phone really being unlocked, within half a minute.
     */
    static void start(Context c, String w) {
        Context app = c.getApplicationContext();
        words = w;
        until = SystemClock.elapsedRealtime() + KEEP_MS;
        if (present == null) {
            present = new BroadcastReceiver() {
                @Override
                public void onReceive(Context x, Intent i) {
                    go(x);
                }
            };
            app.registerReceiver(present, new IntentFilter(Intent.ACTION_USER_PRESENT), Context.RECEIVER_EXPORTED);
        }
        c.startActivity(new Intent(c, UnlockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    /** Once, whichever of the two hears it first. */
    private static void go(Context c) {
        if (c.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        String w = words;
        words = null;
        if (w == null || SystemClock.elapsedRealtime() > until) return;
        Journal.put(c, "unlocked for a request");
        Assistant.ask(w);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getSystemService(KeyguardManager.class).requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                go(getApplicationContext());
                finish();
            }

            @Override
            public void onDismissCancelled() {
                finish();
            }

            @Override
            public void onDismissError() {
                finish();
            }
        });
    }
}
