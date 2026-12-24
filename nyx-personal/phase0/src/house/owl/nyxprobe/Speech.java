package house.owl.nyxprobe;

import android.content.Context;
import android.speech.tts.TextToSpeech;

/** The phone's own voice, kept ready: only for timing. Nyx's real voice comes in Phase 1. */
final class Speech {
    private static TextToSpeech tts;
    private static boolean ready;

    private Speech() {
    }

    static synchronized void warm(Context c) {
        if (tts != null) return;
        Context app = c.getApplicationContext();
        tts = new TextToSpeech(app, status -> {
            ready = status == TextToSpeech.SUCCESS;
            Log0.put(app, 6, "phone's voice ready", "ok", ready);
        });
    }

    static synchronized TextToSpeech get() {
        return ready ? tts : null;
    }
}
