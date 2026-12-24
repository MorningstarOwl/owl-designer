package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

/** Android's own question, "Allow Nyx to…?", the first time something needs it; then the same request again. */
public final class AllowActivity extends Activity {
    private static String words;
    private static String[] needs;

    static void start(Context c, String w, String[] n) {
        words = w;
        needs = n;
        c.startActivity(new Intent(c, AllowActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (needs == null) finish();
        else requestPermissions(needs, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] said) {
        boolean all = said.length > 0;
        for (int s : said) all &= s == PackageManager.PERMISSION_GRANTED;
        Journal.put(this, "asked for a permission", "allowed", all);
        String w = words;
        words = null;
        finish();
        if (all && w != null) Assistant.ask(w);
    }
}
