package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** What a tap on a widget opens: nothing to see, it only brings her up. */
public final class TalkActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private int tries;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        go();
    }

    /** Just after an update or a restart Android needs a moment to start her service. */
    private void go() {
        String words = getIntent().getStringExtra("words"), how = getIntent().getStringExtra("how");
        if (words != null ? Assistant.ask(words) : how != null ? Assistant.show(how) : Assistant.listen())
            Journal.put(this, words != null ? "rundown tapped" : how != null ? "bar " + how : "widget");
        else if (tries++ < 15) {
            main.postDelayed(this::go, 100);
            return;
        } else startActivity(new Intent(this, ConnectActivity.class));          // she isn't this phone's assistant
        finish();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
