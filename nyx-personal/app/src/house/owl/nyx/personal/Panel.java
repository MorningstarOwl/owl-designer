package house.owl.nyx.personal;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import house.owl.nyx.brain.WakeWords;

/**
 * Small Nyx: her face, what she heard, what she says, and a card when something needs your eyes. She listens with the
 * phone's own on-device recognizer (quick, no memory of ours, and it can be told your contacts' names).
 */
@SuppressWarnings("deprecation")
final class Panel extends FrameLayout implements Hands.Ui {
    interface Host {
        void open(Intent i);

        void dismiss();

        void unlock(String heard);

        void allow(String heard, String[] permissions);
    }

    private static final long LINGER_MS = 5000, SOON_MS = 3000, READ_MS = 70;
    private static List<String> names = List.of();

    private final Host host;
    private final Face face;
    private final TextView heard, line;
    private final LinearLayout card, entry;
    private final EditText box;
    private final ImageButton go;
    private final Hands hands;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final Runnable away = this::leave;
    private Runnable pending;
    private SpeechRecognizer ears;
    private Consumer<String> answerTo;
    private long shownAt, doneAt;
    /** Times the recognizer was still busy since she last began to listen. */
    private int busy;
    private static final int BUSY_TRIES = 6, BUSY_MS = 250;
    private final Runnable relisten = this::relisten;
    /** What she had asked when she missed the answer, so a tap goes on from there. */
    private Consumer<String> unanswered;
    /** What she has caught so far: with people talking nearby, the recognizer can give up on words it already had. */
    private String partly = "";
    private final PowerManager.WakeLock awake;

    Panel(Context c, Host h) {
        super(c);
        host = h;
        hands = new Hands(c, this);
        audio = c.getSystemService(AudioManager.class);
        // the lock screen goes dark after five seconds whatever a window asks for; this holds it, two minutes at most
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "nyx:panel");
        awake.setReferenceCounted(false);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFA35284F, 0xFA1F1830});
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), 0x66F39AC7);
        sheet.setBackground(bg);
        sheet.setClipToOutline(true);
        sheet.setPadding(0, 0, dp(16), 0);
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        face = new Face(c);
        face.setOnClickListener(v -> {
            if (Voice.talking()) {
                Voice.stop();
                linger();
            } else {
                Consumer<String> question = unanswered;
                start(SystemClock.elapsedRealtime());
                answerTo = question;                     // still what she had asked
            }
        });
        top.addView(face, new LinearLayout.LayoutParams(dp(132), dp(132)));
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(8), dp(12), 0, dp(12));
        heard = text(14, 0xB3FFFFFF);
        words.addView(heard);
        line = text(18, 0xFFFFFFFF);
        line.setMaxLines(14);
        line.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        words.addView(line);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        sheet.addView(top);
        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), 0, 0, 0);
        sheet.addView(card);
        entry = new LinearLayout(c);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        entry.setPadding(dp(16), 0, 0, dp(14));
        entry.setVisibility(GONE);
        box = new EditText(c);
        box.setHint("Ask me anything");
        box.setTextSize(17);
        box.setTextColor(0xFFFFFFFF);
        box.setHintTextColor(0x99FFFFFF);
        box.setSingleLine();
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        box.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        box.setPadding(dp(18), 0, dp(12), 0);
        box.setBackground(pill(0x33FFFFFF));
        box.setOnEditorActionListener((v, action, e) -> {
            if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) typed();
            return true;
        });
        entry.addView(box, new LinearLayout.LayoutParams(0, dp(48), 1));
        go = new ImageButton(c);
        go.setBackground(pill(0xFFF7A9CF));
        go.setOnClickListener(v -> {
            if (box.getText().toString().isBlank()) face.callOnClick();             // no words yet: say them instead
            else typed();
        });
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                goes();
            }
        });
        goes();
        LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(dp(48), dp(48));
        round.leftMargin = dp(8);
        entry.addView(go, round);
        sheet.addView(entry);
        LayoutParams at = new LayoutParams(-1, -2, Gravity.BOTTOM);
        at.setMargins(dp(10), 0, dp(10), dp(10));
        addView(sheet, at);
        setOnApplyWindowInsetsListener((v, in) -> {
            // clear of the navigation bar, and of the keyboard if one is up
            LayoutParams p = (LayoutParams) sheet.getLayoutParams();
            int below = in.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.ime()).bottom + dp(10);
            if (p.bottomMargin != below) {
                p.bottomMargin = below;
                sheet.setLayoutParams(p);
            }
            return in;
        });
    }

    /** Where the sheet begins: touches above it belong to the app behind. */
    int sheetTop() {
        return getChildAt(0).getTop();
    }

    private TextView text(int sp, int colour) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTextColor(colour);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ listening

    void start(long at) {
        begin(at);
        listen();
    }

    // ------------------------------------------------------------------ typing

    /** You are typing, so she answers in writing too: no voice and no microphone until you tap her. */
    private boolean typing;
    /** What she has written so far of an answer that comes in parts; aloud, one part follows the other. */
    private String written = "";

    /** Brought up with the keyboard. */
    void type(long at) {
        typing(true);
        answerTo = null;
        unanswered = null;
        clear();
        shownAt = at;
        written = "";
        face.set(Face.Mood.REST);
        line.setText("What can I do for you?");
        if (Mind.get(getContext()).there()) Mind.get(getContext()).warm();
        keyboard();
        Journal.put(getContext(), "typing");
    }

    private void typing(boolean on) {
        typing = on;
        written = "";
        entry.setVisibility(on ? VISIBLE : GONE);
        box.setText("");
        if (!on) noKeyboard();
    }

    private void typed() {
        String s = box.getText().toString().strip();
        if (s.isEmpty()) return;
        box.setText("");
        noKeyboard();
        // an answer to her question, or something new, which puts an end to what she was doing
        Consumer<String> answer = answerTo;
        if (answer == null || offering) clear();
        answerTo = answer;
        written = "";
        took(s);
    }

    private void goes() {
        boolean none = box.getText().toString().isBlank();
        go.setImageResource(none ? R.drawable.bar_mic_dark : R.drawable.bar_send);
        go.setContentDescription(none ? "Talk instead" : "Send");
    }

    private void keyboard() {
        box.requestFocus();
        // the window may not have the focus yet; the keyboard only comes to one that has
        post(new Runnable() {
            private int tries;

            @Override
            public void run() {
                if (!typing || !isAttachedToWindow()) return;
                InputMethodManager m = getContext().getSystemService(InputMethodManager.class);
                if (!(hasWindowFocus() && m.showSoftInput(box, 0)) && tries++ < 20) postDelayed(this, 50);
            }
        });
    }

    private void noKeyboard() {
        getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindowToken(), 0);
        box.clearFocus();
    }

    private GradientDrawable pill(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(colour);
        return g;
    }

    /** She has been quiet for a while; not while you're still writing. */
    private void leave() {
        if (typing && box.length() > 0) postDelayed(away, LINGER_MS);
        else quiet();
    }

    /** The map pin on the home screen bar: she listens for what to look for. */
    void find(long at) {
        begin(at);
        answerTo = s -> hands.find(s);
        line.setText("What are you looking for?");
        listen();
    }

    private void begin(long at) {
        typing(false);
        answerTo = null;
        unanswered = null;
        clear();
        shownAt = at;
        audio.requestAudioFocus(focus);
        awake.acquire(120_000);
        Voice.warm(getContext());
        if (Mind.get(getContext()).there()) Mind.get(getContext()).warm();
    }

    // ------------------------------------------------------------------ "Hey Nyx"

    private static final long PAUSE_MS = 1100, NOBODY_MS = 6000;
    /** She was called by name and the sound comes from WakeService: whole sentences so far, or null. */
    private String called;
    private ParcelFileDescriptor sound;
    private final Runnable enough = () -> {
        waited = true;
        WakeService.enough();
        postDelayed(this::settle, 1500);
    };

    /** You said her name, and perhaps the rest with it: the recognizer gets that sound, from just before her name on. */
    void called(long at) {
        ParcelFileDescriptor from = WakeService.take();
        begin(at);
        Trial.count(getContext(), "called");
        sound = from;
        if (sound == null || !SpeechRecognizer.isOnDeviceRecognitionAvailable(getContext())) {
            listen();
            return;
        }
        WakeService.hold();
        called = "";
        partly = "";
        again = 0;
        waited = false;
        follow();
        postDelayed(enough, NOBODY_MS);
    }

    private int again;
    /** It was she who ended it, after the pause or when nobody said anything. */
    private boolean waited;

    private void follow() {
        hear(request(sound));
    }

    /** The recognizer's request for sound that comes through a pipe. */
    static Intent request(ParcelFileDescriptor sound) {
        return request().putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, sound)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)     // or it ends without the words
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000);
    }

    private String request;

    /** More words: a pause after them means you're done. */
    private void more() {
        String s = WakeWords.strip((called + " " + partly).strip());
        if (s.isEmpty() || WakeWords.stray(s)) {
            // only her name so far, or half of it
            if (request == null) return;
            request = null;
            removeCallbacks(enough);
            postDelayed(enough, Math.max(PAUSE_MS, shownAt + NOBODY_MS - SystemClock.elapsedRealtime()));
            return;
        }
        if (s.equals(request)) return;
        request = s;
        show(s);
        removeCallbacks(enough);
        postDelayed(enough, PAUSE_MS);
    }

    private void settle() {
        if (called == null) return;
        String s = WakeWords.strip((called + " " + partly).strip());
        if (!waited && (s.isEmpty() || WakeWords.stray(s)) && again++ < 6) {
            // the recognizer was done after her name, but you may only be taking a breath: on with the same sound
            ParcelFileDescriptor more = WakeService.again();
            Journal.put(getContext(), "called, again", "n", again, "sound", more != null, "stray", !s.isEmpty());
            if (more != null) {
                close(sound);
                sound = more;
                called = "";
                partly = "";
                follow();
                return;
            }
        }
        uncall();
        deafen();
        if (!s.isEmpty() && WakeWords.stray(s)) {
            clear();                                    // her ordinary ears, for whatever comes next
            listen();
            return;
        }
        if (!s.isEmpty()) {
            took(s);
            return;
        }
        // nobody was talking to her: gone again, without a word
        Trial.count(getContext(), "idle");
        Journal.put(getContext(), "called for nothing");
        quiet();
    }

    private void uncall() {
        if (called == null) return;
        called = null;
        request = null;
        removeCallbacks(enough);
        WakeService.enough();
        close(sound);
        sound = null;
    }

    static void close(ParcelFileDescriptor p) {
        if (p == null) return;
        try {
            p.close();
        } catch (java.io.IOException e) {
            // the recognizer has its own copy
        }
    }

    private void segment(Bundle b) {
        if (called == null) {
            partly = first(b);                          // a test's recording
            return;
        }
        called = (called + " " + first(b)).strip();
        partly = "";
        more();
    }

    private void segmentsDone() {
        if (called != null) settle();
        else if (partly.isEmpty()) missed();
        else took(partly);
    }

    /** Words from the connected computer, as if heard. */
    void given(String words) {
        Consumer<String> answer = offering ? answerTo : null;
        WakeService.hold();
        typing(false);
        clear();
        answerTo = answer;
        audio.requestAudioFocus(focus);
        awake.acquire(120_000);
        Voice.warm(getContext());
        took(words);
    }

    /** Something finished while she was away. */
    void told(String s) {
        WakeService.hold();
        typing(false);
        answerTo = null;
        clear();
        heard.setText("");
        audio.requestAudioFocus(focus);
        awake.acquire(120_000);
        say(s);
    }

    private void clear() {
        asked++;
        hands.hangUp();
        offering = false;
        removeCallbacks(away);
        if (pending != null) removeCallbacks(pending);
        pending = null;
        hush();
        card.removeAllViews();
        card.setPadding(dp(16), 0, 0, 0);
        heard.setText("");
        heard.setVisibility(View.GONE);
    }

    private void hush() {
        uncall();
        deafen();
        Voice.stop();
    }

    private void listen() {
        busy = 0;
        open();
    }

    private void relisten() {
        if (!isAttachedToWindow()) return;
        if (called != null) follow();
        else open();
    }

    private void open() {
        WakeService.hold();
        deafen();
        Context c = getContext();
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            line.setText("Open the Nyx app and let me use the microphone first.");
            return;
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
            line.setText("This phone has no on-device speech recognition.");
            return;
        }
        partly = "";
        hear(aloud.isEmpty() ? request() : recorded(aloud.poll()));
    }

    private void hear(Intent what) {
        deafen();
        ears = SpeechRecognizer.createOnDeviceSpeechRecognizer(getContext());
        ears.setRecognitionListener(new Ear(ears));
        ears.startListening(what);
    }

    /** Lets the recognizer go. The phone has room for one at a time, so also as soon as it has the words. */
    private void deafen() {
        removeCallbacks(relisten);
        SpeechRecognizer old = ears;
        ears = null;
        if (old != null) old.destroy();
    }

    /** For tests from the connected computer: recordings she hears in place of the microphone, one each time she listens. */
    static final java.util.Deque<String> aloud = new java.util.concurrent.ConcurrentLinkedDeque<>();

    private Intent recorded(String name) {
        try {
            return request(ShellReceiver.playing(getContext(), name));
        } catch (java.io.IOException e) {
            return request();
        }
    }

    /** What the recognizer is asked for; the spoken exam asks for the same. */
    static Intent request() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        if (!names.isEmpty()) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, new ArrayList<>(names));
        return i;
    }

    /** Your contacts' and apps' names, so the recognizer expects them. Read in the background. */
    static void learnNames(Context c) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            List<String> all = new ArrayList<>(List.of("Nyx"));
            all.addAll(People.names(app, 150));
            for (Apps.App a : Apps.all(app)) if (all.size() < 300) all.add(a.name());
            names = all;
        }, "nyx-names").start();
    }

    /**
     * What one recognizer reports, for as long as it is the one she listens with: a finished one still says "disconnected"
     * on its way out, which is no news about the one that took its place.
     */
    private final class Ear implements RecognitionListener {
        private final SpeechRecognizer of;

        Ear(SpeechRecognizer of) {
            this.of = of;
        }

        @Override
        public void onReadyForSpeech(Bundle b) {
            if (ears == of) ready();
        }

        @Override
        public void onPartialResults(Bundle b) {
            if (ears == of) partial(b);
        }

        @Override
        public void onSegmentResults(Bundle b) {
            if (ears == of) segment(b);
        }

        @Override
        public void onEndOfSegmentedSession() {
            if (ears == of) segmentsDone();
        }

        @Override
        public void onResults(Bundle b) {
            if (ears == of) results(b);
        }

        @Override
        public void onError(int code) {
            if (ears == of) failed(code);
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
        public void onEndOfSpeech() {
        }

        @Override
        public void onEvent(int t, Bundle b) {
        }
    }

    private void ready() {
        Journal.put(getContext(), "listening", "ms_after_panel", SystemClock.elapsedRealtime() - shownAt);
        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        face.set(Face.Mood.LISTEN);
        if (answerTo == null) line.setText("I'm listening…");
    }

    private void partial(Bundle b) {
        String s = first(b);
        if (s.isEmpty()) return;
        partly = s;
        if (called != null) more();
        else show(s);
    }

    private void show(String s) {
        heard.setVisibility(View.VISIBLE);
        heard.setText(s);
    }

    private void results(Bundle b) {
        String s = first(b);
        if (called != null) {
            if (!s.isEmpty()) partly = s;
            settle();
            return;
        }
        if (s.isEmpty()) s = partly;
        if (s.isEmpty()) missed();
        else took(s);
    }

    static String first(Bundle b) {
        List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? "" : r.get(0);
    }

    private void took(String s) {
        deafen();
        offering = false;
        doneAt = SystemClock.elapsedRealtime();
        show(s);
        line.setText("");
        face.set(Face.Mood.THINK);
        Consumer<String> a = answerTo;
        answerTo = null;
        if (a != null && !"stop".equals(house.owl.nyx.brain.PhoneRules.parse(s).tool)) a.accept(s);
        else hands.run(WakeWords.polite(s));
    }

    private void missed() {
        deafen();
        if (!offering) unanswered = answerTo;
        answerTo = null;
        face.set(Face.Mood.REST);
        if (offering) {
            offering = false;
            return;
        }
        Trial.count(getContext(), "missed");
        line.setText("I didn't catch that. Tap me to try again.");
        linger();
    }

    private void failed(int code) {
        Journal.put(getContext(), "recognizer error", "code", code);
        boolean silence = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (called != null && (silence || !WakeWords.strip((called + " " + partly).strip()).isEmpty())) settle();
        else if (silence) {
            if (partly.isEmpty()) missed();
            else took(partly);
        } else if (busy++ < BUSY_TRIES) {
            deafen();                                    // it may still be busy with the last turn
            if (called != null && code != SpeechRecognizer.ERROR_RECOGNIZER_BUSY) uncall();       // then her ordinary ears, from here on
            postDelayed(relisten, BUSY_MS);
        } else {
            uncall();
            missed();
            line.setText("My ears aren't working right now. Tap me to try again.");
        }
    }

    // ------------------------------------------------------------------ what Hands asks for

    @Override
    public void say(String s) {
        card.removeAllViews();
        speak(s, this::linger);
    }

    private void speak(String s, Runnable then) {
        removeCallbacks(away);
        if (typing) {
            line.setText(written.isEmpty() ? s : written + "\n\n" + s);
            line.scrollTo(0, 0);
            face.set(Face.Mood.REST);
            if (then != null) post(then);
            return;
        }
        line.setText(s);
        // her mouth moves with the sound, not while she is still working out how to say it
        Voice.say(getContext(), s, doneAt, () -> face.set(Face.Mood.TALK), () -> {
            face.set(Face.Mood.REST);
            if (then != null) then.run();
        });
    }

    private void linger() {
        audio.abandonAudioFocusRequest(focus);
        face.set(Face.Mood.REST);
        removeCallbacks(away);
        postDelayed(away, typing ? reading() : LINGER_MS);
    }

    /** Long enough to read what she wrote. */
    private long reading() {
        return 2 * LINGER_MS + READ_MS * line.length();
    }

    @Override
    public void ask(String s, List<Hands.Choice> choices) {
        card.removeAllViews();
        for (Hands.Choice ch : choices) button(ch.label(), false, ch.then());
        button("Cancel", false, this::quiet);
        speak(s, null);
    }

    @Override
    public void part(String s, Runnable then) {
        card.removeAllViews();
        int mine = ++asked;
        speak(s, () -> {
            if (typing) written = line.getText().toString();
            if (mine == asked && isAttachedToWindow()) then.run();
        });
    }

    @Override
    public void after(String s, List<Hands.Choice> choices) {
        card.removeAllViews();
        for (Hands.Choice ch : choices) button(ch.label(), false, ch.then());
        button("Done", false, this::quiet);
        speak(s, null);
    }

    /** An offer is on the card: silence, or a word she didn't catch, leaves it there. */
    private boolean offering;

    @Override
    public void offer(String shown, String spoken, String credit, List<Hands.Choice> choices, Consumer<String> answer) {
        card.removeAllViews();
        int mine = ++asked;
        for (Hands.Choice ch : choices) {
            button(ch.label(), false, () -> {
                asked++;
                offering = false;
                answerTo = null;
                hush();
                ch.then().run();
            });
        }
        button("Done", false, this::quiet);
        credit(credit);
        speak(spoken, () -> {
            if (mine != asked || !isAttachedToWindow()) return;
            answerTo = answer;
            offering = true;
            if (typing) return;                          // the box is there for an answer
            shownAt = SystemClock.elapsedRealtime();
            listen();
        });
        line.setText(shown);
        written = "";
    }

    /** Google's terms: its name stays with what came from it, 12 sp or larger, unchanged. For Hermes: which model it was. */
    private void credit(String s) {
        face.got();                                     // every answer from a model has its small print
        TextView t = text(12, 0xFFFFFFFF);
        t.setText(s);
        t.setSingleLine();
        t.setPadding(0, 0, 0, dp(8));
        card.addView(t);
    }

    @Override
    public void tell(String s, String credit) {
        card.removeAllViews();
        credit(credit);
        speak(s, () -> {
            linger();
            removeCallbacks(away);
            postDelayed(away, typing ? reading() : 2 * LINGER_MS);
        });
    }

    @Override
    public void working(String s) {
        line.setText(s);
    }

    @Override
    public int wait(String s) {
        card.removeAllViews();
        removeCallbacks(away);
        line.setText(s);
        face.set(Face.Mood.THINK);
        return ++asked;
    }

    @Override
    public boolean waiting(int ticket) {
        return ticket == asked && isAttachedToWindow();
    }

    @Override
    public void soon(String s, String detail, Runnable then) {
        card.removeAllViews();
        detail(detail);
        pending = () -> {
            pending = null;
            card.removeAllViews();
            then.run();
        };
        Button b = button("Cancel (3)", false, this::cancel);
        for (int k = 1; k < 3; k++) {
            int left = 3 - k;
            b.postDelayed(() -> b.setText("Cancel (" + left + ")"), k * 1000L);
        }
        speak(s, null);
        postDelayed(pending, SOON_MS);
    }

    private void cancel() {
        if (pending != null) removeCallbacks(pending);
        pending = null;
        Journal.put(getContext(), "cancelled");
        say("Okay, I won't.");
    }

    @Override
    public void listenFor(String question, Consumer<String> answer) {
        card.removeAllViews();
        // listen only once she has finished asking, or she would hear herself
        speak(question, () -> {
            answerTo = answer;
            if (typing) {
                keyboard();
                return;
            }
            shownAt = SystemClock.elapsedRealtime();
            audio.requestAudioFocus(focus);
            listen();
        });
    }

    @Override
    public void review(String title, String detail, String yes, Hands.Aloud aloud, Runnable send) {
        card.removeAllViews();
        detail(detail);
        button(yes, true, () -> {
            card.removeAllViews();
            send.run();
        });
        button("Cancel", false, () -> say("Okay, I won't."));
        speak(title, null);
    }

    @Override
    public void open(Intent i, String s) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (s != null && !typing) Voice.say(getContext(), s, doneAt, () -> audio.abandonAudioFocusRequest(focus));
        else audio.abandonAudioFocusRequest(focus);
        leaving = true;
        host.open(i);
    }

    private boolean leaving;
    /** Counts questions to the model, so a late answer to an old one is dropped. */
    private int asked;

    @Override
    public void quiet() {
        host.dismiss();
    }

    @Override
    public void unlock(String words) {
        host.unlock(words);
    }

    @Override
    public void allow(String words, String[] permissions) {
        host.allow(words, permissions);
    }

    @Override
    public void think(String words, boolean hermes) {
        Mind mind = Mind.get(getContext());
        if (!mind.there()) {
            if (hermes) hands.hermes(words);
            else say("I don't know how to do that one yet.");
            return;
        }
        int mine = ++asked;
        removeCallbacks(away);
        line.setText("…");
        mind.ask(words, !hermes, hermes, a -> {
            // put away, or asked something else meanwhile
            if (mine != asked || !isAttachedToWindow()) return;
            if (a.move() != null) hands.run(a.move(), words);
            else if (hermes) hands.hermes(words);
            else say(a.text() != null ? a.text() : "I lost my train of thought. Say that again?");
        });
    }

    private void detail(String s) {
        TextView t = text(16, 0xFFFFFFFF);
        t.setText(s);
        t.setPadding(0, 0, 0, dp(8));
        card.addView(t);
    }

    private Button button(String label, boolean main, Runnable r) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(main ? 0xFF2B1B33 : 0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(22));
        g.setColor(main ? 0xFFF7A9CF : 0x33FFFFFF);
        b.setBackground(g);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, label.contains("\n") || label.length() > 34 ? -2 : dp(46));
        b.setMinimumHeight(dp(46));
        p.bottomMargin = dp(8);
        card.addView(b, p);
        card.setPadding(dp(16), 0, 0, dp(8));
        return b;
    }

    /** The panel is gone: everything stops, except her last line when she opened something. */
    void stop() {
        awake.release();
        hands.hangUp();
        uncall();
        WakeService.letGo();
        boolean finish = leaving;
        typing(false);
        asked++;
        leaving = false;
        answerTo = null;
        removeCallbacks(away);
        if (pending != null) removeCallbacks(pending);
        pending = null;
        deafen();
        if (!finish) {
            Voice.stop();
            audio.abandonAudioFocusRequest(focus);
        }
        face.set(Face.Mood.REST);
    }
}
