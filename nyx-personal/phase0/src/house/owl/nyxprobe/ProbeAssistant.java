package house.owl.nyxprobe;

import android.content.Intent;
import android.os.Bundle;
import android.service.voice.VoiceInteractionService;

/** What the phone binds to while this app is the chosen assistant (question 1, and question 8's "still alive?"). */
public final class ProbeAssistant extends VoiceInteractionService {
    private static ProbeAssistant me;

    static void ask(String say) {
        if (me == null) return;
        Bundle b = new Bundle();
        b.putString("say", say);
        me.showSession(b, 0);
    }

    @Override
    public void onReady() {
        super.onReady();
        me = this;
        Log0.put(this, 8, "assistant ready");
        Speech.warm(this);
    }

    @Override
    public void onShutdown() {
        me = null;
        Log0.put(this, 8, "assistant shut down");
        super.onShutdown();
    }

    /** The side button while the phone is locked: an activity has to come up over the lock screen. */
    @Override
    public void onLaunchVoiceAssistFromKeyguard() {
        Log0.put(this, 1, "called from the lock screen");
        startActivity(new Intent(this, LockActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtras(new Bundle()));
    }
}
