package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;

/** The same panel as an activity, for launches Android sends to the lock screen's own way in. */
public final class LockActivity extends Activity implements Panel.Host {
    private Panel panel;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        Comfort.dress(this, base);
    }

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
        if (getIntent().getBooleanExtra("called", false)) panel.called(SystemClock.elapsedRealtime());
        else panel.start(SystemClock.elapsedRealtime());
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

    @Override
    public void unlock(String words) {
        UnlockActivity.start(this, words);
        finish();
    }

    @Override
    public void allow(String words, String[] permissions) {
        AllowActivity.start(this, words, permissions);
        finish();
    }
}
