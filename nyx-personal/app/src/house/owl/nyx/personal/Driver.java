package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import house.owl.nyx.brain.CarWords;
import house.owl.nyx.brain.PhoneRules;
import house.owl.nyx.brain.WakeWords;

/**
 * Nyx in the car: the same requests as in the Panel, but nothing to look at and nothing to tap. The phone stays dark and locked, in a
 * pocket or a purse. She hears through the microphone WakeService already has open, and what a card would ask she asks out loud.
 */
@SuppressWarnings("deprecation")
final class Driver implements Hands.Ui {
    private static final long PAUSE_MS = 1100, DICTATION_MS = 1700, NOBODY_MS = 6000, SETTLE_MS = 1500, SLOW_MS = 2500, GUIDE_MS = 6000;
    private static final int TRIES = 6;
    private static Driver me;

    private final Context c;
    private final Hands hands;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final PowerManager.WakeLock awake;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** Counts what she says and asks, so a late answer to an old question is dropped. */
    private int asked;
    private long doneAt;
    private Ears ears;
    private Runnable slow;
    /** What she said last; only while rehearsing, for the connected computer. */
    private static String line = "";

    private Driver(Context c) {
        this.c = c;
        hands = new Hands(c, this, true);
        audio = c.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:driver");
        awake.setReferenceCounted(false);
    }

    private static Driver get(Context c) {
        if (me == null) me = new Driver(c.getApplicationContext());
        return me;
    }

    // ------------------------------------------------------------------ her name, and the end

    /** "Hey Nyx", with or without the rest in one breath. Also in the middle of something: then this is what counts. */
    static void called(Context c) {
        Driver d = get(c);
        ParcelFileDescriptor sound = WakeService.take();
        d.begin();
        Journal.put(c, "driving", "yours", Car.yours(c));
        d.hear(sound, true, NOBODY_MS, NOBODY_MS + 14_000, PAUSE_MS, null, s -> {
            if (s.isEmpty()) {
                // nobody was talking to her: gone again, without a word
                Journal.put(c, "called for nothing");
                d.end();
            } else d.took(s);
        });
    }

    /** Words from the connected computer, as if heard: an answer if she is waiting for one, else a new request. */
    static void given(Context c, String words) {
        Driver d = get(c);
        if (d.ears != null && !d.ears.name) d.ears.finish(words);
        else {
            d.begin();
            d.took(words);
        }
    }

    static String said() {
        return line + (me != null && me.ears != null ? " [listening]" : "");
    }

    /** The car is gone. */
    static void leave() {
        if (me != null) me.end();
    }

    private void begin() {
        stop();
        awake.acquire(180_000);
        audio.requestAudioFocus(focus);
        Voice.warm(c);
        if (Mind.get(c).there()) Mind.get(c).warm();
    }

    private void stop() {
        asked++;
        hands.hangUp();
        deaf();
        if (slow != null) h.removeCallbacks(slow);
        slow = null;
        Voice.stop();
    }

    private void end() {
        stop();
        audio.abandonAudioFocusRequest(focus);
        awake.release();
    }

    private void took(String s) {
        doneAt = SystemClock.elapsedRealtime();
        Boolean quiet = CarWords.privately(s);
        if (quiet != null) {
            Car.quiet = quiet;
            Journal.put(c, "private mode", "on", quiet);
            say(quiet ? "Private mode. I'll keep your texts to myself for this drive." : "Okay, just us again. I can read you your texts.");
        } else hands.run(WakeWords.polite(s));
    }

    // ------------------------------------------------------------------ talking

    /** Says it, but never over Maps telling you where to turn. */
    private void talk(String s, Runnable then) {
        deaf();
        if (slow != null) h.removeCallbacks(slow);
        slow = null;
        line = Car.rehearsing() ? s : "";
        int mine = ++asked;
        audio.requestAudioFocus(focus);
        awake.acquire(180_000);
        after(mine, SystemClock.elapsedRealtime(), () -> Voice.say(c, s, doneAt, () -> {
            if (mine == asked) then.run();
        }));
    }

    private void after(int mine, long since, Runnable r) {
        if (mine != asked) return;
        if (guiding() && SystemClock.elapsedRealtime() - since < GUIDE_MS) h.postDelayed(() -> after(mine, since, r), 200);
        else r.run();
    }

    private boolean guiding() {
        for (AudioPlaybackConfiguration p : audio.getActivePlaybackConfigurations())
            if (p.getAudioAttributes().getUsage() == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE) return true;
        return false;
    }

    @Override
    public void say(String s) {
        talk(s, this::end);
    }

    @Override
    public void tell(String s, String credit) {
        say(CarWords.brief(house.owl.nyx.brain.CloudWords.spoken(s)));
    }

    @Override
    public void part(String s, Runnable then) {
        talk(s, then);
    }

    /** What could be done next isn't read out; she only listens a moment longer, for "reply" or something else altogether. */
    @Override
    public void after(String s, List<Hands.Choice> choices) {
        if (spoken(choices).isEmpty()) say(s);
        else talk(s, () -> hear(5000, PAUSE_MS, null, a -> {
            if (a.isEmpty() || CarWords.no(a)) end();
            else took(a);
        }));
    }

    // ------------------------------------------------------------------ waiting

    @Override
    public int wait(String s) {
        deaf();
        if (slow != null) h.removeCallbacks(slow);
        int mine = ++asked;
        slow = () -> {
            // so a silence isn't mistaken for not having heard
            if (mine == asked) Voice.say(c, s, doneAt, () -> {
            });
        };
        h.postDelayed(slow, SLOW_MS);
        return mine;
    }

    @Override
    public boolean waiting(int ticket) {
        return ticket == asked;
    }

    @Override
    public void working(String s) {
    }

    @Override
    public void think(String words, boolean hermes) {
        Mind mind = Mind.get(c);
        if (!mind.there()) {
            if (hermes) hands.hermes(words);
            else say("I don't know how to do that one yet.");
            return;
        }
        int ticket = wait("Mm, one moment…");
        mind.ask(words, !hermes, hermes, a -> {
            if (!waiting(ticket)) return;
            if (a.move() != null) hands.run(a.move(), words);
            else if (hermes) hands.hermes(words);
            else if (a.text() != null) hands.chatted(words, CarWords.brief(a.text()));
            else say("I lost my train of thought. Say that again?");
        });
    }

    // ------------------------------------------------------------------ asking

    /** Without a tap there is only your voice to stop it: three seconds for "cancel". */
    @Override
    public void soon(String s, String detail, Runnable then) {
        talk(s, () -> hear(WakeService.open(), false, 3000, 4000, 600, CarWords::cancels, a -> {
            if (CarWords.cancels(a)) {
                Journal.put(c, "cancelled");
                say("Okay, I won't.");
            } else then.run();
        }));
    }

    @Override
    public void listenFor(String question, Consumer<String> answer) {
        ask(question, answer, true);
    }

    @Override
    public void offer(String shown, String spoken, String credit, List<Hands.Choice> choices, Consumer<String> answer) {
        ask(house.owl.nyx.brain.CloudWords.spoken(spoken), answer, false);
    }

    private void ask(String question, Consumer<String> answer, boolean long_) {
        talk(question, () -> hear(NOBODY_MS, long_ ? DICTATION_MS : PAUSE_MS, null, a -> {
            doneAt = SystemClock.elapsedRealtime();
            if (a.isEmpty()) end();
            else if ("stop".equals(PhoneRules.parse(a).tool)) say("Okay.");
            else answer.accept(a);
        }));
    }

    @Override
    public void ask(String s, List<Hands.Choice> choices) {
        List<Hands.Choice> can = spoken(choices);
        if (can.isEmpty()) say(s);
        else which(s, can, 0);
    }

    private void which(String s, List<Hands.Choice> can, int tries) {
        List<String> names = names(can);
        talk(s + " " + list(names), () -> hear(NOBODY_MS, PAUSE_MS, null, a -> {
            doneAt = SystemClock.elapsedRealtime();
            int k = CarWords.pick(a, names);
            if (k >= 0) can.get(k).then().run();
            else if (a.isEmpty()) end();
            else if (CarWords.no(a)) say("Okay.");
            else if (tries == 0) which("Sorry, which one?", can, 1);
            else say("Let's sort that one out when you're parked.");
        }));
    }

    private static List<Hands.Choice> spoken(List<Hands.Choice> all) {
        return all.stream().filter(x -> !x.screen()).toList();
    }

    /** A button's words, made for the ear: no phone numbers, unless that is all that tells two apart. */
    private static List<String> names(List<Hands.Choice> all) {
        List<String> out = new ArrayList<>();
        for (Hands.Choice x : all) out.add(x.label().split("\n")[0].replaceAll("\\s*\\(.*?\\)", "").replaceAll("[, ]*[+(]?\\d[\\d\\s().-]{5,}$", "").strip());
        Set<String> seen = new LinkedHashSet<>(out);
        if (seen.size() < out.size()) for (int k = 0; k < out.size(); k++) {
            String d = all.get(k).label().replaceAll("\\D", "");
            if (d.length() > 4) out.set(k, out.get(k) + ", ending in " + d.substring(d.length() - 2).replaceAll("(.)", "$1 ").strip());
        }
        return out;
    }

    /** Three at most are read; any of the others can still be named. */
    private static String list(List<String> names) {
        int n = Math.min(3, names.size());
        if (n == 1) return names.get(0) + "?";
        return String.join(", ", names.subList(0, n - 1)) + (n > 2 ? "," : "") + " or " + names.get(n - 1) + (names.size() > n ? ", or somebody else?" : "?");
    }

    @Override
    public void review(String title, String detail, String yes, Hands.Aloud aloud, Runnable then) {
        if (aloud == null) parked();
        else confirm(aloud.line(), yes.equals("Send"), aloud, then, 0);
    }

    /** Only a clear yes does it. Silence is a no, and so is a second answer that could mean anything. */
    private void confirm(String s, boolean send, Hands.Aloud aloud, Runnable then, int tries) {
        talk(s, () -> hear(NOBODY_MS + 1000, 900, null, a -> {
            doneAt = SystemClock.elapsedRealtime();
            CarWords.Answer is = a.isEmpty() ? CarWords.Answer.NO : CarWords.answer(a, send);
            Journal.put(c, "asked in the car", "for", send ? "text" : "call", "answer", a.isEmpty() ? "silence" : is.toString(), "again", tries);
            if (is == CarWords.Answer.CHANGE && aloud.change() == null) is = CarWords.Answer.NO;
            switch (is) {
                case YES -> then.run();
                case CHANGE -> aloud.change().run();
                case NO -> {
                    if (a.isEmpty() && aloud.later() != null) {
                        aloud.later().run();
                        say("I didn't hear a yes, so I haven't sent it. It's waiting on your phone.");
                    } else say(a.isEmpty() ? "I didn't hear a yes, so I won't." : "Okay, I won't.");
                }
                default -> {
                    if (tries == 0) confirm(send ? "Say send it, change it, or cancel." : "Yes or no?", send, aloud, then, 1);
                    else {
                        if (aloud.later() != null) aloud.later().run();
                        say(aloud.later() != null ? "I'm not sure, so I haven't sent it. It's waiting on your phone." : "I'm not sure, so I won't.");
                    }
                }
            }
        }));
    }

    // ------------------------------------------------------------------ what needs eyes or hands

    private void parked() {
        say("That one needs your eyes. Ask me when you're parked.");
    }

    @Override
    public void unlock(String heard) {
        say(Car.yours(c) ? "Not while you're driving. Ask me when you're parked." : "Unlock your phone once, when you're parked, and I'm all yours for the drive.");
    }

    @Override
    public void allow(String heard, String[] permissions) {
        say("I need your okay on the phone for that. Ask me when you're parked.");
    }

    /** Directions are the only thing she opens in the car: Android Auto shows them on its own screen. */
    @Override
    public void open(Intent i, String s) {
        String to = i.getDataString();
        if (to == null || !Around.MAPS.equals(i.getPackage()) || !to.startsWith("google.navigation:") && !to.contains("dir_action=navigate")) {
            parked();
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean ok = Assistant.open(i);
        Journal.put(c, "directions", "started", ok);
        if (!ok) say("Maps wouldn't start from here. You'll have to start that one yourself, parked.");
        else if (s != null) say(s);
        else end();
    }

    @Override
    public void quiet() {
        end();
    }

    // ------------------------------------------------------------------ hearing

    private void deaf() {
        Ears e = ears;
        ears = null;
        if (e != null) e.close();
    }

    private void hear(long nobody, long pause, Predicate<String> enough, Consumer<String> then) {
        hear(WakeService.open(), false, nobody, 20_000, pause, enough, then);
    }

    private void hear(ParcelFileDescriptor sound, boolean name, long nobody, long most, long pause, Predicate<String> enough, Consumer<String> then) {
        deaf();
        ears = new Ears(name, nobody, most, pause, enough, then);
        ears.start(sound);
    }

    /** One turn of yours: what the recognizer makes of the sound until you pause, or "" when nobody said anything. */
    private final class Ears implements RecognitionListener {
        final boolean name;
        private final long nobody, most, pause, since = SystemClock.elapsedRealtime();
        private final Predicate<String> watch;
        private final Consumer<String> then;
        private SpeechRecognizer rec;
        private ParcelFileDescriptor sound;
        private String whole = "", partly = "", shown = "";
        private boolean over, waited, rang;
        private int again;
        private final Runnable settle = this::settle, restart = this::again, chime = this::chime, enough = this::enough;

        Ears(boolean name, long nobody, long most, long pause, Predicate<String> watch, Consumer<String> then) {
            this.name = name;
            this.nobody = nobody;
            this.most = most;
            this.pause = pause;
            this.watch = watch;
            this.then = then;
        }

        void start(ParcelFileDescriptor s) {
            h.postDelayed(enough, nobody);
            h.postDelayed(this::enough, most);
            if (name) h.postDelayed(chime, 1500);
            else chime();
            if (s == null || !SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
                Journal.put(c, "no ears in the car", "sound", s != null);
                return;                                     // silence, then; and silence never says yes
            }
            sound = s;
            listen();
        }

        private void listen() {
            letGo();
            rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
            rec.setRecognitionListener(this);
            rec.startListening(Panel.request(sound));
        }

        private void letGo() {
            SpeechRecognizer old = rec;
            rec = null;
            if (old != null) old.destroy();
        }

        private String words() {
            String s = (whole + " " + partly).strip();
            return name ? WakeWords.strip(s) : s;
        }

        private boolean nothing(String s) {
            return s.isEmpty() || name && WakeWords.stray(s);
        }

        /** You said only her name, so she lets you know she is there; after a question, that it is your turn. */
        private void chime() {
            if (over || rang || !nothing(words())) return;
            rang = true;
            Driver.chime();
        }

        private void more() {
            if (over) return;
            String s = words();
            if (nothing(s) || s.equals(shown)) return;
            shown = s;
            if (watch != null && watch.test(s)) {
                finish(s);
                return;
            }
            h.removeCallbacks(enough);
            h.postDelayed(enough, pause);
        }

        private void enough() {
            if (over || waited) return;
            waited = true;
            WakeService.enough();
            h.postDelayed(settle, sound == null ? 0 : SETTLE_MS);
        }

        private void settle() {
            if (over) return;
            String s = words();
            // the recognizer was done early, but you may only be taking a breath: on with the same sound
            if (!waited && nothing(s) && again < TRIES) again();
            else finish(nothing(s) ? "" : s);
        }

        private void again() {
            if (over) return;
            again++;
            ParcelFileDescriptor more = WakeService.again();
            if (more == null) {
                finish(nothing(words()) ? "" : words());
                return;
            }
            Panel.close(sound);
            sound = more;
            whole = partly = "";
            listen();
        }

        void finish(String s) {
            if (over) return;
            if (ears == this) ears = null;
            close();
            then.accept(s);
        }

        void close() {
            if (over) return;
            over = true;
            for (Runnable r : new Runnable[]{settle, restart, chime, enough}) h.removeCallbacks(r);
            letGo();
            if (!waited) WakeService.enough();              // else it has had its end, and what is open now belongs to a newer call
            Panel.close(sound);
        }

        @Override
        public void onPartialResults(Bundle b) {
            String s = Panel.first(b);
            if (s.isEmpty()) return;
            partly = s;
            more();
        }

        @Override
        public void onSegmentResults(Bundle b) {
            whole = (whole + " " + Panel.first(b)).strip();
            partly = "";
            more();
        }

        @Override
        public void onEndOfSegmentedSession() {
            settle();
        }

        @Override
        public void onResults(Bundle b) {
            String s = Panel.first(b);
            if (!s.isEmpty()) partly = s;
            settle();
        }

        @Override
        public void onError(int code) {
            if (over) return;
            Journal.put(c, "recognizer error", "code", code, "car", true);
            if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || !nothing(words())) settle();
            else if (!waited && again < TRIES) h.postDelayed(restart, 250);
            else finish("");
        }

        @Override public void onReadyForSpeech(Bundle b) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float v) {}
        @Override public void onBufferReceived(byte[] b) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int t, Bundle b) {}
    }

    /** Two soft notes: your turn. */
    private static void chime() {
        int rate = 24_000, n = rate * 22 / 100;
        short[] s = new short[n];
        for (int k = 0; k < n; k++) {
            boolean second = k > n * 2 / 5;
            double t = (second ? k - n * 2 / 5 : k) / (double) rate, f = second ? 1174.7 : 880;
            s[k] = (short) (5200 * Math.sin(2 * Math.PI * f * t) * Math.min(1, t * 200) * Math.exp(-t * 18));
        }
        AudioTrack t = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(2 * n).build();
        t.write(s, 0, n);
        t.play();
        new Handler(Looper.getMainLooper()).postDelayed(t::release, 600);
    }
}
