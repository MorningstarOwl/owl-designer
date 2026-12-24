package house.owl.nyxprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Lets the connected computer run the same commands as the voice, for tests. Only the shell and the system hold the
 * DUMP permission this receiver asks for, so no other app can reach it. Without `panel` nothing is
 * spoken or shown. No text can be sent this way: that takes a tap on the card.
 */
public final class ShellReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String say = i.getStringExtra("say");
        if (i.getBooleanExtra("sent", false)) {        // how the last hour's texts went, RCS or SMS
            Messages.how(c, System.currentTimeMillis() - 3_600_000);
            return;
        }
        if (say == null) {
            Messages.counts(c);
            return;
        }
        if (i.getBooleanExtra("panel", false)) {       // in the real panel, as if it had been heard
            ProbeAssistant.ask(say);
            return;
        }
        Doer.run(c, say, c::startActivity, answer -> Log0.put(c, 1, "answered the computer", "characters", answer.length()),
                (who, body) -> Log0.put(c, 3, "text asked by the computer", "matches", People.find(c, who).size()));
    }
}
