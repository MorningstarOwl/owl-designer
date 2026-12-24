package house.owl.nyx.personal;

import android.content.Intent;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/** An assistant must bring a speech service. This one only says no; the panel uses the phone's on-device one. */
public final class NoRecognition extends RecognitionService {
    @Override
    protected void onStartListening(Intent i, Callback cb) {
        try {
            cb.error(SpeechRecognizer.ERROR_CLIENT);
        } catch (RemoteException ignored) {
            // the caller went away
        }
    }

    @Override
    protected void onCancel(Callback cb) {
    }

    @Override
    protected void onStopListening(Callback cb) {
    }
}
