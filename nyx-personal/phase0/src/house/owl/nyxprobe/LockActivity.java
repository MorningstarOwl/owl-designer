package house.owl.nyxprobe;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;

/** The same panel over the lock screen. */
public final class LockActivity extends Activity implements Panel.Host {
    private Panel panel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        panel = new Panel(this, this);
        setContentView(panel);
        getWindow().setGravity(Gravity.BOTTOM);
        getWindow().setLayout(-1, -2);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log0.put(this, 1, "panel shown on the lock screen", "locked",
                getSystemService(KeyguardManager.class).isKeyguardLocked());
        panel.start(SystemClock.elapsedRealtime());
    }

    @Override
    protected void onStop() {
        panel.stop();
        super.onStop();
    }

    @Override
    public void open(Intent i) {
        startActivity(i);
        finish();
    }

    @Override
    public void dismiss() {
        finish();
    }
}
