package house.owl.nyx.heir;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** The stand-in's kiosk screen. */
public class Home extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView t = new TextView(this);
        t.setText("The heir has the phone");
        t.setTextSize(32);
        setContentView(t);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Admin.owner(this)) startLockTask();
    }
}
