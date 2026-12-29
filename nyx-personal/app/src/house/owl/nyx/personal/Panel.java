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
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import house.owl.nyx.brain.CloudWords;
import house.owl.nyx.brain.WakeWords;

/**
 * Small Nyx: her face, what she heard, what she says, and a card when something needs your eyes. She listens with the
 * phone's own on-device recognizer (quick, no memory of ours, and it can be told your contacts' names).
 *
 * The same panel is the talking half of the app itself (`today`): there it fills the screen, she is large while you talk, what
 * was said stays above, and nothing goes away by itself.
 */
@SuppressWarnings("deprecation")
final class Panel extends FrameLayout implements Hands.Ui {
    interface Host {
        void open(Intent i);

        void dismiss();

        void unlock(String heard);

        void allow(String heard, String[] permissions);

        /** Whether the app itself can be opened from here, to go on there. */
        default boolean app() {
            return false;
        }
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
    private final Skin k;

    // in the app itself: what is there when nobody talks, the talk, what was said before, and how she is
    private final View today;
    private LinearLayout talk, past;
    private ScrollView scroll;
    private TextView state;
    /** Small, under her answer in the panel over another app: "Open in app". */
    private TextView more;
    private String asked1, said1;
    private boolean talking, keys;

    Panel(Context c, Host h) {
        this(c, h, Skin.panel(c), null);
    }

    Panel(Context c, Host h, Skin skin, View today) {
        super(c);
        host = h;
        k = skin;
        this.today = today;
        hands = new Hands(c, this);
        audio = c.getSystemService(AudioManager.class);
        // the lock screen goes dark after five seconds whatever a window asks for; this holds it, two minutes at most
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "nyx:panel");
        awake.setReferenceCounted(false);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();

        face = new Face(c);
        face.setOnClickListener(v -> {
            if (Voice.talking()) {
                Voice.stop();
                linger();
            } else {
                // still what she had asked; in the app also what she asked in writing
                Consumer<String> question = unanswered == null && today != null && typing ? answerTo : unanswered;
                start(SystemClock.elapsedRealtime());
                answerTo = question;
            }
        });
        heard = text(14, k.quiet());
        line = text(today == null && Comfort.answers(c) == 0 ? 18 : Comfort.ANSWERS[Comfort.answers(c)], k.ink());
        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        entry = new LinearLayout(c);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        box = new EditText(c);
        box.setHint(today == null ? "Ask me anything" : "Ask or type");
        box.setTextSize(17);
        box.setTextColor(k.ink());
        box.setHintTextColor(k.quiet());
        box.setSingleLine();
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        box.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        box.setPadding(dp(18), 0, dp(12), 0);
        box.setBackground(today == null ? pill(k.card()) : Skin.box(c, k.card(), k.line(), 28));
        box.setOnEditorActionListener((v, action, e) -> {
            if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) typed();
            return true;
        });
        go = new ImageButton(c);
        go.setBackground(today == null ? pill(k.accent()) : Skin.box(c, k.accent(), 0, 30));
        go.setOnClickListener(v -> {
            if (!box.getText().toString().isBlank()) typed();
            else if (today != null && (ears != null || called != null)) host.dismiss();      // you'd rather not, after all
            else if (today != null && thinking) halt();
            else face.callOnClick();                                                        // no words yet: say them instead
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
        if (today == null) over(c);
        else inside(c);
        goes();
    }

    /** Over another app, or the lock screen. */
    private void over(Context c) {
        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{k.top(), k.bottom()});
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), k.line());
        sheet.setBackground(bg);
        sheet.setClipToOutline(true);
        sheet.setPadding(0, 0, dp(16), 0);
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        float her = Comfort.HER[Comfort.her(c)];
        top.addView(face, new LinearLayout.LayoutParams((int) (dp(132) * her), (int) (dp(132) * her)));
        if (her == 0) {
            face.setVisibility(GONE);
            LinearLayout.LayoutParams mic = new LinearLayout.LayoutParams(dp(48), dp(48));
            mic.leftMargin = dp(12);
            top.addView(k.round(c, R.drawable.ui_mic, "Talk to Nyx", face::callOnClick), mic);
        }
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(8), dp(12), 0, dp(12));
        shade = text(13, k.accent());
        shade.setText("Private chat");
        words.addView(shade);
        secrecy();
        words.addView(heard);
        line.setMaxLines(Math.max(3, Math.min(14, (int) (getResources().getDisplayMetrics().heightPixels * .4f / (line.getTextSize() * 1.2f)))));
        line.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        words.addView(line);
        more = text(14, k.accent());
        more.setGravity(Gravity.BOTTOM);
        more.setMinHeight(dp(40));
        more.setVisibility(GONE);
        words.addView(more);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        sheet.addView(top);
        card.setPadding(dp(16), 0, 0, 0);
        // a long card, or a card in large letters, scrolls: her words and the microphone stay where they are
        ScrollView all = new ScrollView(c) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(getResources().getDisplayMetrics().heightPixels * .42f), MeasureSpec.AT_MOST));
            }
        };
        all.addView(card);
        sheet.addView(all);
        entry.setPadding(dp(16), 0, 0, dp(14));
        entry.setVisibility(GONE);
        entry.addView(box, new LinearLayout.LayoutParams(0, dp(48), 1));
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

    // ------------------------------------------------------------------ in the app itself

    private void inside(Context c) {
        LinearLayout all = new LinearLayout(c);
        all.setOrientation(LinearLayout.VERTICAL);
        FrameLayout stage = new FrameLayout(c);
        stage.addView(today, new LayoutParams(-1, -1));
        talk = new LinearLayout(c);
        talk.setOrientation(LinearLayout.VERTICAL);
        talk.setGravity(Gravity.CENTER_HORIZONTAL);
        talk.setPadding(dp(16), dp(8), dp(16), 0);
        talk.setVisibility(GONE);
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(k.round(c, R.drawable.ui_back, "Back to Today", host::dismiss), new LinearLayout.LayoutParams(dp(48), dp(48)));
        shade = text(15, k.quiet());
        shade.setText("Private chat");
        shade.setPadding(dp(12), 0, 0, 0);
        top.addView(shade, new LinearLayout.LayoutParams(0, -2, 1));
        secrecy();
        state = text(15, k.accent());
        state.setPadding(dp(14), dp(7), dp(14), dp(7));
        state.setBackground(Skin.box(c, 0, k.accent(), 20));
        state.setVisibility(INVISIBLE);
        top.addView(state);
        talk.addView(top, new LinearLayout.LayoutParams(-1, -2));
        talk.addView(face, new LinearLayout.LayoutParams((int) (dp(260) * Comfort.HER[Comfort.her(c)]), (int) (dp(260) * Comfort.HER[Comfort.her(c)])));
        if (Comfort.her(c) == 3) face.setVisibility(GONE);
        scroll = new ScrollView(c);
        scroll.setVerticalFadingEdgeEnabled(true);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(0, dp(8), 0, dp(12));
        past = new LinearLayout(c);
        past.setOrientation(LinearLayout.VERTICAL);
        words.addView(past, new LinearLayout.LayoutParams(-1, -2));
        yours(heard);
        words.addView(heard, bubble());
        line.setLineSpacing(0, 1.12f);
        line.setPadding(dp(4), dp(10), dp(4), dp(10));
        line.setTextIsSelectable(true);
        line.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        words.addView(line, new LinearLayout.LayoutParams(-1, -2));
        words.addView(card, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(words);
        talk.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        stage.addView(talk, new LayoutParams(-1, -1));
        all.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        entry.setPadding(dp(16), dp(8), dp(16), dp(12));
        entry.addView(box, new LinearLayout.LayoutParams(0, dp(56), 1));
        LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(dp(60), dp(60));
        round.leftMargin = dp(10);
        entry.addView(go, round);
        all.addView(entry, new LinearLayout.LayoutParams(-1, -2));
        addView(all, new LayoutParams(-1, -1));
        setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            setPadding(i.left, i.top, i.right, i.bottom);
            keys = in.isVisible(WindowInsets.Type.ime());
            size();
            return in;
        });
    }

    private void yours(TextView t) {
        t.setTextSize(17);
        t.setTextColor(k.ink());
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        t.setBackground(Skin.box(getContext(), k.card(), k.line(), 20));
        t.setTextIsSelectable(true);
    }

    private LinearLayout.LayoutParams bubble() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.gravity = Gravity.END;
        p.leftMargin = dp(48);
        p.topMargin = dp(6);
        return p;
    }

    /** Large while you talk to her, smaller once there is something to read, smallest above the keyboard. */
    private void size() {
        if (today == null) return;
        int small = getHeight() > 0 && getHeight() < dp(560) ? 96 : 0;
        if (Comfort.her(getContext()) == 3) return;
        int want = (int) (Comfort.HER[Comfort.her(getContext())] * dp(small > 0 ? small : keys ? 96 : past.getChildCount() == 0 && line.length() + card.getChildCount() * 60 < 90 ? 260 : 150));
        ViewGroup.LayoutParams p = face.getLayoutParams();
        if (p.height == want) return;
        p.width = p.height = want;
        face.setLayoutParams(p);
    }

    boolean talking() {
        return talking;
    }

    /** From Today to the talk, where she grows, and back. */
    private void talk(boolean on) {
        if (today == null || talking == on) return;
        talking = on;
        today.setVisibility(on ? GONE : VISIBLE);
        talk.setVisibility(on ? VISIBLE : GONE);
        box.setHint(on ? "Type instead" : "Ask or type");
        size();
        if (!on) return;
        face.setPivotX(0);
        face.setPivotY(0);
        face.setScaleX(.35f);
        face.setScaleY(.35f);
        face.animate().scaleX(1).scaleY(1).setDuration(240);
    }

    /** Back to Today. What was said stays for the next question, until she has forgotten it too. */
    void back() {
        stop();
        clear();
        talk(false);
        if (!Hermes.talking()) past.removeAllViews();
        line.setText("");
    }

    /** What was asked and answered moves up, to make room. */
    private void keep() {
        if (today == null) return;
        if (asked1 != null && said1 != null) {
            TextView a = text(17, k.ink()), b = text(17 * Comfort.ANSWERS[Comfort.answers(getContext())] / Comfort.ANSWERS[0], k.quiet());
            a.setText(asked1);
            yours(a);
            b.setText(said1);
            b.setPadding(dp(4), dp(8), dp(4), dp(8));
            b.setTextIsSelectable(true);
            past.addView(a, bubble());
            past.addView(b, new LinearLayout.LayoutParams(-1, -2));
            while (past.getChildCount() > 40) past.removeViewAt(0);
        }
        asked1 = said1 = null;
    }

    /** What she says now, so that it can be read: from your words on. */
    private void shown(String s) {
        if (today == null) return;
        said1 = s;
        size();
        post(() -> scroll.smoothScrollTo(0, Math.max(0, (heard.getVisibility() == VISIBLE ? heard : line).getTop() - dp(6))));
    }

    /** She is done, but you haven't gone anywhere: she gives back the sound and the microphone. */
    private void rest() {
        audio.abandonAudioFocusRequest(focus);
        awake.release();
        Cast.aside(getContext(), false);
        WakeService.letGo();
        mood(Face.Mood.REST);
    }

    private void mood(Face.Mood m) {
        face.set(m);
        if ((m == Face.Mood.LISTEN) != (how == Face.Mood.LISTEN)) Comfort.buzz(this, m == Face.Mood.LISTEN);
        how = m;
        if (state == null) {
            // quick answers come without it
            removeCallbacks(stoppable);
            if (stops) foot(null, null);
            if (m == Face.Mood.THINK || m == Face.Mood.TALK) postDelayed(stoppable, STOP_MS);
            return;
        }
        // a screen reader says that she is thinking; it stays quiet when she listens, for she would hear it, and when she talks
        state.setAccessibilityLiveRegion(m == Face.Mood.THINK ? ACCESSIBILITY_LIVE_REGION_POLITE : ACCESSIBILITY_LIVE_REGION_NONE);
        String s = switch (m) {
            case LISTEN -> "Listening";
            case THINK -> "Thinking";
            case TALK -> "Talking";
            default -> "";
        };
        state.setText(s);
        state.setVisibility(s.isEmpty() ? INVISIBLE : VISIBLE);
        thinking = m == Face.Mood.THINK;
        goes();
    }

    private boolean thinking;

    /** Words from one of the cards, or the same ones again after Android's question; in writing if that is how you asked. */
    void again(String words) {
        boolean was = typing;
        if (!was) {
            given(words);
            return;
        }
        clear();
        talk(true);
        typing = true;
        took(words);
    }

    /** One of the cards, by the move it stands for. */
    void move(house.owl.nyx.brain.Move m, String words) {
        begin(SystemClock.elapsedRealtime());
        doneAt = SystemClock.elapsedRealtime();
        asked1 = words;
        show(words);
        line.setText("");
        hands.run(m, words);
    }

    /** Words to finish yourself. */
    void put(String words) {
        box.setText(words);
        box.setSelection(box.length());
        box.requestFocus();
        post(() -> getContext().getSystemService(InputMethodManager.class).showSoftInput(box, 0));
    }

    /** What you asked over another app and what she said, on its way into the app. In memory only. */
    private static String[] carried;

    private void onward() {
        carried = new String[]{heard.getText().toString(), line.getText().toString()};
        removeCallbacks(away);
        leaving = true;
        host.open(new Intent(getContext(), HomeActivity.class).putExtra("carry", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** Goes on with a conversation from the history: its last questions are above the new one. */
    void onward(List<History.Entry> old) {
        stop();
        clear();
        past.removeAllViews();
        asked1 = said1 = null;
        StringBuilder words = new StringBuilder();
        String response = null;
        for (History.Entry e : old.subList(Math.max(0, old.size() - 8), old.size())) {
            keep();
            asked1 = e.asked();
            said1 = e.said() == null ? "" : e.said();
            response = e.response() != null ? e.response() : response;
            words.append("User: ").append(e.asked()).append(e.said() == null ? "\n" : "\nNyx: " + (e.said().length() > 600 ? e.said().substring(0, 600) + "…" : e.said()) + "\n");
        }
        History.resume(old.get(0).talk());
        Hermes.resume(response, words.substring(Math.max(0, words.length() - 4000)));
        talk(true);
        String a = asked1, s = said1;
        show(a);
        line.setText(s);
        shown(s);
        size();
    }

    /** A private chat begins or ends: what was on the screen isn't part of the new one. */
    void wipe() {
        if (past != null) past.removeAllViews();
        asked1 = said1 = null;
        secrecy();
    }

    private TextView shade;

    private void secrecy() {
        if (shade != null) shade.setVisibility(History.hidden() ? VISIBLE : today == null ? GONE : INVISIBLE);
    }

    void carried() {
        String[] s = carried;
        carried = null;
        if (s == null || s[1].isEmpty()) return;
        keep();
        talk(true);
        asked1 = s[0].isEmpty() ? null : s[0];
        if (asked1 != null) show(asked1);
        line.setText(s[1]);
        shown(s[1]);
    }

    /** There is one microphone and one voice: whoever begins has them, and the other is quiet. */
    private static java.lang.ref.WeakReference<Panel> front = new java.lang.ref.WeakReference<>(null);

    private void mine() {
        Panel old = front.get();
        front = new java.lang.ref.WeakReference<>(this);
        if (old == null || old == this || old.today == null || !old.talking) return;
        old.unfinished();
        old.asked++;
        old.hands.hangUp();
        old.hush();
        old.mood(Face.Mood.REST);
    }

    /** An answer you didn't wait for. */
    private void unfinished() {
        if (today == null || !thinking) return;
        line.setText("You left before I had an answer. Ask me again?");
        said1 = null;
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
        secrecy();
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
        mine();
        typing(true);
        answerTo = null;
        unanswered = null;
        clear();
        shownAt = at;
        written = "";
        mood(Face.Mood.REST);
        line.setText("What can I do for you?");
        if (Mind.get(getContext()).there()) Mind.get(getContext()).warm();
        keyboard();
        Journal.put(getContext(), "typing");
    }

    private void typing(boolean on) {
        typing = on;
        written = "";
        if (today == null) entry.setVisibility(on ? VISIBLE : GONE);
        box.setText("");
        if (!on) noKeyboard();
    }

    private void typed() {
        String s = box.getText().toString().strip();
        if (s.isEmpty()) return;
        box.setText("");
        noKeyboard();
        if (today != null) {
            hush();                                         // she may have been listening or talking; you'd rather write
            rest();
            typing = true;
            mine();
            talk(true);
        }
        // an answer to her question, or something new, which puts an end to what she was doing
        Consumer<String> answer = answerTo;
        if (answer == null || offering) clear();
        answerTo = answer;
        written = "";
        took(s);
    }

    /** She answers in writing: you typed, or you want her quiet now (Voice). */
    private boolean written() {
        return typing || Voice.hushed(getContext());
    }

    /** What her voice says, a screen reader needn't say too. */
    private void heardAloud(boolean yes) {
        line.setAccessibilityLiveRegion(yes ? ACCESSIBILITY_LIVE_REGION_NONE : ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private static final long STOP_MS = 500;
    private Face.Mood how = Face.Mood.REST;
    /** Under her answer it says "Stop" now. */
    private boolean stops;
    private final Runnable stoppable = () -> {
        foot("Stop", this::halt);
        stops = true;
    };

    /** The small words under her answer in the panel over another app; null for none. */
    private void foot(String s, Runnable r) {
        if (more == null) return;
        stops = false;
        more.setVisibility(s == null ? GONE : VISIBLE);
        if (s == null) return;
        more.setText(s);
        Skin.button(more, s, r);
    }

    /** Enough of that: no more talking, or no answer after all. */
    private void halt() {
        if (Voice.talking()) {
            Voice.stop();
            linger();
        } else if (today == null) quiet();
        else {
            stop();
            line.setText("Okay, I stopped.");
        }
    }

    private void goes() {
        boolean none = box.getText().toString().isBlank();
        if (today != null) {
            boolean listening = ears != null || called != null;
            go.setImageResource(!none ? R.drawable.ui_send : listening || thinking || Voice.talking() ? R.drawable.ui_stop : R.drawable.ui_mic);
            go.setColorFilter(k.on());
            go.setContentDescription(!none ? "Send" : listening ? "Stop listening" : thinking ? "Stop thinking" : Voice.talking() ? "Stop talking" : "Talk to Nyx");
            return;
        }
        go.setImageResource(none ? R.drawable.ui_mic : R.drawable.ui_send);
        go.setColorFilter(k.on());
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
        mine();
        leaving = false;
        talk(true);
        typing(false);
        answerTo = null;
        unanswered = null;
        clear();
        if (today != null) line.setText("");
        shownAt = at;
        Cast.aside(getContext(), true);
        audio.requestAudioFocus(focus);
        awake.acquire(120_000);
        if (!written()) Voice.warm(getContext());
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
        mine();
        talk(true);
        typing(false);
        clear();
        answerTo = answer;
        audio.requestAudioFocus(focus);
        awake.acquire(120_000);
        if (!written()) Voice.warm(getContext());
        took(words);
    }

    /** Something finished while she was away. */
    void told(String s) {
        mine();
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
        keep();
        foot(null, null);
        asked++;
        hands.hangUp();
        offering = false;
        removeCallbacks(away);
        if (pending != null) removeCallbacks(pending);
        pending = null;
        hush();
        card.removeAllViews();
        if (today == null) card.setPadding(dp(16), 0, 0, 0);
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
            if (today != null) host.allow(null, new String[]{Manifest.permission.RECORD_AUDIO});
            line.setText(today != null ? "I need the microphone for that. You can also type." : "Open the Nyx app and let me use the microphone first.");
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
        if (today != null) goes();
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
        mood(Face.Mood.LISTEN);
        if (answerTo != null) return;
        heardAloud(true);
        line.setText("I'm listening…");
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
        secrecy();
        deafen();
        offering = false;
        doneAt = SystemClock.elapsedRealtime();
        keep();
        if (today != null) {
            asked1 = s;
            written = "";
        }
        show(s);
        line.setText("");
        mood(Face.Mood.THINK);
        Consumer<String> a = answerTo;
        answerTo = null;
        if (a != null && !"stop".equals(house.owl.nyx.brain.PhoneRules.parse(s).tool)) a.accept(s);
        else hands.run(WakeWords.polite(s));
    }

    private void missed() {
        deafen();
        if (!offering) unanswered = answerTo;
        answerTo = null;
        mood(Face.Mood.REST);
        if (offering) {
            offering = false;
            if (today != null) rest();
            return;
        }
        Journal.put(getContext(), "missed");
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

    private void speak(String s, Runnable next) {
        removeCallbacks(away);
        foot(null, null);
        Runnable then = next == null && today != null ? this::rest : next;
        String aloud = CloudWords.spoken(s);
        s = CloudWords.shown(s);
        heardAloud(!written());
        if (written()) {
            line.setText(written.isEmpty() ? s : written + "\n\n" + s);
            shown(line.getText().toString());
            line.scrollTo(0, 0);
            mood(Face.Mood.REST);
            if (then != null) post(then);
            return;
        }
        line.setText(today == null || written.isEmpty() ? s : written + "\n\n" + s);
        shown(line.getText().toString());
        // her mouth moves with the sound, not while she is still working out how to say it
        Voice.say(getContext(), aloud, doneAt, () -> mood(Face.Mood.TALK), () -> {
            mood(Face.Mood.REST);
            if (then != null) then.run();
        });
    }

    private void linger() {
        if (today != null) {
            rest();
            return;
        }
        audio.abandonAudioFocusRequest(focus);
        mood(Face.Mood.REST);
        removeCallbacks(away);
        if (host.app() && card.getChildCount() == 0 && heard.length() > 0) foot("Open in app", this::onward);
        postDelayed(away, written() ? reading() : LINGER_MS);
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
            if (written() || today != null) written = line.getText().toString();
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
        line.setText(CloudWords.shown(shown));
        shown(CloudWords.shown(shown));
        written = "";
    }

    /** Google's terms: its name stays with what came from it, 12 sp or larger, unchanged. For Hermes: which model it was. */
    private void credit(String s) {
        face.got();                                     // every answer from a model has its small print
        TextView t = text(today == null ? 12 : 13, today == null ? k.ink() : k.quiet());
        t.setText(s);
        t.setSingleLine();
        t.setPadding(0, 0, 0, dp(8));
        card.addView(t);
        rests();
    }

    private List<CloudWords.Source> pages = List.of();
    private String suggestions;

    @Override
    public void sources(List<CloudWords.Source> pages, String suggestions) {
        this.pages = pages;
        this.suggestions = suggestions;
    }

    /** Where it is from: each page with its number, to open. And Google's own suggestions as they came, which is how Google wants it. */
    private void rests() {
        for (int n = 1; n <= pages.size() && n <= 10; n++) {
            CloudWords.Source s = pages.get(n - 1);
            String site = s.site(), title = s.title().isBlank() || s.title().equals(s.url()) ? site : s.title();
            TextView t = text(14, k.accent());
            t.setText(CloudWords.small(n) + " " + title + (title.equals(site) || site.endsWith("vertexaisearch.cloud.google.com") ? "" : " · " + site));
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(dp(44));
            Skin.button(t, "Source " + n + ": " + title, () -> page(s.url()));
            card.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        if (suggestions != null) {
            android.webkit.WebView w = new android.webkit.WebView(getContext());
            w.setBackgroundColor(0);
            w.getSettings().setJavaScriptEnabled(false);
            w.getSettings().setAllowFileAccess(false);
            w.getSettings().setAllowContentAccess(false);
            w.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                    page(r.getUrl().toString());
                    return true;
                }
            });
            w.loadDataWithBaseURL(null, suggestions, "text/html", "utf-8", null);
            card.addView(w, new LinearLayout.LayoutParams(-1, -2));
        }
        boolean any = !pages.isEmpty() || suggestions != null;
        pages = List.of();
        suggestions = null;
        if (any) size();
    }

    private void page(String url) {
        if (url.matches("(?i)https?://\\S+")) open(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)), null);
    }

    @Override
    public void tell(String s, String credit) {
        card.removeAllViews();
        boolean read = !pages.isEmpty() || suggestions != null;
        credit(credit);
        speak(s, () -> {
            linger();
            if (today != null) return;
            if (host.app()) foot("Open in app", this::onward);   // its small print is all there is on the card
            removeCallbacks(away);
            postDelayed(away, written() || read ? reading() + (read ? 2 * LINGER_MS : 0) : 2 * LINGER_MS);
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
        heardAloud(false);
        line.setText(s);
        mood(Face.Mood.THINK);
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
        if (s != null && !written()) Voice.say(getContext(), s, doneAt, () -> audio.abandonAudioFocusRequest(focus));
        else audio.abandonAudioFocusRequest(focus);
        if (today != null) {
            WakeService.letGo();
            mood(Face.Mood.REST);
        }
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
            else if (Models.ready(getContext())) say("I don't know how to do that one yet.");
            else ask("I can't answer that by myself yet. For questions I need a larger model.", List.of(new Hands.Choice("Choose my brain", () -> open(StartActivity.page(getContext(), StartActivity.BRAIN), null), true)));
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
            else if (a.text() != null) hands.chatted(words, a.text());
            else say("I lost my train of thought. Say that again?");
        });
    }

    private void detail(String s) {
        TextView t = text(16, k.ink());
        t.setText(s);
        t.setPadding(0, 0, 0, dp(8));
        card.addView(t);
    }

    private Button button(String label, boolean main, Runnable r) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(main ? k.on() : k.ink());
        b.setBackground(Skin.box(getContext(), main ? k.accent() : k.card(), main || today == null && !Comfort.contrast(getContext()) ? 0 : k.line(), 22));
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        b.setMinimumHeight(dp(46));
        p.bottomMargin = dp(8);
        card.addView(b, p);
        card.setPadding(today == null ? dp(16) : 0, 0, 0, dp(8));
        size();
        return b;
    }

    /** The panel is gone: everything stops, except her last line when she opened something. */
    void stop() {
        unfinished();
        awake.release();
        hands.hangUp();
        uncall();
        WakeService.letGo();
        boolean finish = leaving;
        Cast.aside(getContext(), false);
        if (today == null) typing(false);                // in the app, half a sentence can wait for you
        else typing = false;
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
        mood(Face.Mood.REST);
    }
}
