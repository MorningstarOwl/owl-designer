package house.owl.nyxprobe;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The panel: listens at once with the phone's on-device recognizer, does it if it can (Doer), and times it
 * (question 6). What was heard goes no further than the panel.
 */
final class Panel extends LinearLayout implements RecognitionListener {
    interface Host {
        void open(Intent i);

        void dismiss();
    }

    private final TextView line;
    private final Host host;
    private SpeechRecognizer ears;
    private final LinearLayout card;
    private long shownAt, spokeAt;
    /** Whom the next words are for, after "What should it say?" */
    private People.Person writingTo;

    Panel(Context c, Host h) {
        super(c);
        host = h;
        setOrientation(VERTICAL);
        int p = dp(20);
        setPadding(p, p, p, p + dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2B2140);
        bg.setCornerRadii(new float[]{dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        setBackground(bg);
        line = new TextView(c);
        line.setTextColor(0xFFFFFFFF);
        line.setTextSize(18);
        addView(line);
        card = new LinearLayout(c);
        card.setOrientation(VERTICAL);
        addView(card);
        LinearLayout row = new LinearLayout(c);
        addView(row);
        button(row, "Find tacos", () -> Maps.search(c, "tacos", host::open, line::setText));
        button(row, "Navigate", () -> Maps.navigate(c, "airport", host::open, line::setText));
        button(row, "Listen", () -> start(SystemClock.elapsedRealtime()));
        button(row, "Close", host::dismiss);
    }

    private void button(LinearLayout row, String text, Runnable r) {
        Button b = new Button(getContext());
        b.setText(text);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        row.addView(b, new LayoutParams(0, -2, 1));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    void start(long at) {
        writingTo = null;
        listen(at);
    }

    private void listen(long at) {
        stop();
        card.removeAllViews();
        shownAt = at;
        spokeAt = 0;
        Speech.warm(getContext());
        if (getContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            line.setText("Open Nyx Phase 0 and allow the microphone first.");
            return;
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(getContext())) {
            line.setText("This phone offers no on-device speech recognition.");
            Log0.put(getContext(), 6, "no on-device recognition");
            return;
        }
        if (writingTo == null) line.setText("…");
        ears = SpeechRecognizer.createOnDeviceSpeechRecognizer(getContext());
        ears.setRecognitionListener(this);
        ears.startListening(request());
    }

    private static Intent request() {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
    }

    void stop() {
        if (ears != null) ears.destroy();
        ears = null;
        TextToSpeech t = Speech.get();
        if (t != null) t.stop();
    }

    @Override
    public void onReadyForSpeech(Bundle b) {
        Log0.put(getContext(), 6, "listening", "ms_after_panel", SystemClock.elapsedRealtime() - shownAt);
        if (writingTo == null) line.setText("Listening. Try “set a timer for five minutes”.");
    }

    @Override
    public void onEndOfSpeech() {
        spokeAt = SystemClock.elapsedRealtime();
    }

    @Override
    public void onResults(Bundle b) {
        List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String heard = r == null || r.isEmpty() ? "" : r.get(0);
        long textAt = SystemClock.elapsedRealtime(), end = spokeAt == 0 ? textAt : spokeAt;
        Consumer<String> say = answer -> {
            line.setText(answer);
            speak(answer, textAt - end, end);
        };
        if (writingTo != null) {
            People.Person p = writingTo;
            writingTo = null;
            review(p, heard);
        } else {
            Doer.run(getContext(), heard, host::open, say, this::write);
        }
    }

    /** From the connected computer: act on these words instead of listening. */
    void heard(String words) {
        stop();
        card.removeAllViews();
        writingTo = null;
        Speech.warm(getContext());
        Doer.run(getContext(), words, host::open, this::tell, this::write);
    }

    private void tell(String s) {
        line.setText(s);
        speak(s, 0, SystemClock.elapsedRealtime());
    }

    /** A spoken name to one person: she asks when it could be several. */
    private void write(String who, String body) {
        List<People.Person> all = People.find(getContext(), who);
        Log0.put(getContext(), 3, "text by voice", "matches", all.size(), "has_words", body != null);
        if (all.isEmpty()) {
            tell("I can't find " + who + " with a phone number in your contacts. If that's you, say: text myself.");
        } else if (all.size() == 1) {
            compose(all.get(0), body);
        } else {
            tell("Which one?");
            for (People.Person p : all.subList(0, Math.min(5, all.size()))) {
                choice(p.name() + ", " + p.label() + ", " + p.number(), () -> compose(p, body));
            }
        }
    }

    private void compose(People.Person p, String body) {
        card.removeAllViews();
        if (body != null) {
            review(p, body);
            return;
        }
        writingTo = p;
        line.setText("What should it say to " + p.name() + "?");
        TextToSpeech t = Speech.get();
        if (t == null) {
            listen(SystemClock.elapsedRealtime());
            return;
        }
        // listen only once she has finished asking, or she would hear herself
        t.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
            }

            @Override
            public void onDone(String id) {
                post(() -> {
                    if (writingTo == p && isAttachedToWindow()) listen(SystemClock.elapsedRealtime());
                });
            }

            @Override
            public void onError(String id) {
                onDone(id);
            }
        });
        t.speak("What should it say?", TextToSpeech.QUEUE_FLUSH, null, "ask");
    }

    /** The card: the full name, number and words. Only a tap on Send sends. */
    private void review(People.Person p, String body) {
        String words = body.substring(0, 1).toUpperCase(Locale.US) + body.substring(1);
        card.removeAllViews();
        tell("Send this to " + p.name() + "?");
        TextView t = new TextView(getContext());
        t.setText(p.name() + "\n" + p.number() + "\n\n“" + words + "”");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(16);
        t.setPadding(0, dp(12), 0, dp(12));
        card.addView(t);
        choice("Send", () -> {
            card.removeAllViews();
            Messages.send(getContext().getApplicationContext(), p.number(), words, this::tell);
        });
        choice("Don't send", () -> {
            card.removeAllViews();
            tell("Okay, not sent.");
        });
        Log0.put(getContext(), 3, "card shown");
    }

    private void choice(String text, Runnable r) {
        Button b = new Button(getContext());
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        card.addView(b);
    }

    private void speak(String answer, long toText, long end) {
        TextToSpeech t = Speech.get();
        if (t == null) {
            Log0.put(getContext(), 6, "heard, no voice", "ms_to_text", toText);
            return;
        }
        Context app = getContext().getApplicationContext();
        t.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                Log0.put(app, 6, "answered", "ms_to_text", toText, "ms_to_voice", SystemClock.elapsedRealtime() - end);
            }

            @Override
            public void onDone(String id) {
            }

            @Override
            public void onError(String id) {
                Log0.put(app, 6, "voice failed");
            }
        });
        t.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "probe");
    }

    @Override
    public void onError(int code) {
        Log0.put(getContext(), 6, "recognizer error", "code", code);
        if (code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE && ears != null) {
            ears.triggerModelDownload(request());
            line.setText("The phone needs its English speech pack. Allow the download, then tap Listen.");
            return;
        }
        line.setText(code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ? "I didn't hear anything. Tap Listen to try again." : "Speech recognition failed, code " + code + ".");
    }

    @Override
    public void onBeginningOfSpeech() {
    }

    @Override
    public void onRmsChanged(float v) {
    }

    @Override
    public void onBufferReceived(byte[] b) {
    }

    @Override
    public void onPartialResults(Bundle b) {
    }

    @Override
    public void onEvent(int t, Bundle b) {
    }
}
