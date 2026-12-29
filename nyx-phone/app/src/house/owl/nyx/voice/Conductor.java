package house.owl.nyx.voice;

import android.content.Context;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import house.owl.nyx.face.FaceView;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One turn at a time: idle → (wake) → listening → hearing → idle. It grows a milestone at a time (plan.md, "Phase
 * 3 plan"): so far a wake ("Hey Nyx") turns her to listen, with a short buzz, until the VAD hears the end of what
 * was said (or 6 s pass without speech); Moonshine makes it into words, shown as a caption; then she's idle again.
 * Since 0.8.40 the face's neon pink border tells you she's listening, at once and silently; the spoken acks below are
 * off unless `voice acks on`.
 * After a wake with nothing more said (the VAD hears no speech ACK_WAIT_MS on), she says one of her acks ("Hi?",
 * "Sup?") so you know she's listening. Her ears stay open meanwhile (there's no echo canceller until M6), so
 * whatever she hears that began before her ack ended loses its leading ack word: her own "Sup?" alone becomes
 * nothing, "Sup? Turn off the lights" (you started while she spoke) becomes the command. A command said straight after "Hey Nyx" gets no ack.
 * In parrot mode (`voice parrot on`) she says back what she heard, in her voice: ears to mouth with no brain.
 * The brain joins in M5. Every turn's timings go to files/turns.jsonl (the last 200).
 *
 * Taps and barge-in (Phase 3 M6/M7): a quick tap on her face is tap-to-talk while she's idle, cancels her listening,
 * and stops her while she thinks or talks (a long press is her playful reaction). "Hey Nyx" while she talks, at a
 * higher cutoff (BARGE_CUTOFF, her own voice is in the room too), stops her and listens at once, from the wake.
 * The stage shows your words (quieter) and then hers, a sentence at a time as each is heard.
 */
public final class Conductor implements WakeWord.Listener, Ears.SegmentListener {
    public static final String TAG = "NyxConductor";
    private static final long NO_SPEECH_MS = 6_000, MAX_LISTEN_MS = 16_000;
    /**
     * How long after the wake fires she waits for you to go on before she says an ack. The VAD calls it speech
     * ~0.25 s after you start, and a command often starts ~0.3-0.5 s after "Nyx": at 0.65 s and even 0.9 s she
     * sometimes talked over one.
     */
    private static final long ACK_WAIT_MS = 1100;
    /** Her ack word at the start of what she heard (her own voice, or both of you): taken off. */
    private static final java.util.regex.Pattern ACK_ECHO = java.util.regex.Pattern.compile(
            "^(?:(?:hi|hey|huh|uh-?huh|uh-?h*m+|uh|m+-?hm+|m+|h+m+|sup|what's up|here|yeah|yes|yep)[.,!?]*\\s*)+",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    private static volatile Conductor instance;

    private final Context ctx;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private volatile String state = "idle";
    private volatile long listenSince, turns;
    private volatile String why = "";
    private volatile double wakeP;
    /**
     * How far before the wake fired listening begins (ms). The wake word fires a beat after "Nyx" ends, often inside
     * the first word of a command said straight after it; too far back and the end of "Nyx" leaks in instead.
     */
    private volatile int rewindMs = 300;
    // acks are off since 0.8.40: her spoken "Huh?" came late and talked over you; the face's neon border says it instead
    private volatile boolean parrot, acks = false;
    /** Her ack this turn ("" for none), for the turn log. */
    private volatile String turnAck = "";
    private volatile long wakeFrame = -1, ackUntilMs;
    /** What's left of "Hey Nyx" when the rewind catches its tail ("X, what time is it?"). */
    private static final java.util.regex.Pattern WAKE_TAIL = java.util.regex.Pattern.compile(
            "^(?:hey[,.]?\\s+)?(?:(?:nyx|nix|nicks|knicks|nick|next)[,.!]|(?:x|ex)[,.!]?)\\s+(?=\\S)",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern JUST_HER_NAME = java.util.regex.Pattern.compile(
            "\\W*(?:(?:hey|hay|hi|a)\\W+)?(?:nyx|nix|nicks|knicks|nick|next|necks|x|ex)?\\W*", java.util.regex.Pattern.CASE_INSENSITIVE);
    private volatile String lastTurn = "{}";
    /** Live transcript listeners (the landscape panel); called after a turn is logged. */
    private final java.util.List<Transcript.Listener> turnListeners = new java.util.ArrayList<>();
    /** "Hey Nyx" over her own voice needs this mean probability to stop her (`voice wake barge X`). */
    private volatile double bargeCutoff = 0.97;
    /** Run once she's idle again after a stop: listening after a wake that cut her off. */
    private volatile Runnable afterStop;
    private volatile long bargeAt;
    private volatile String bargeHow = "";

    private Conductor(Context c) {
        ctx = c.getApplicationContext();
    }

    public static synchronized Conductor start(Context c) {
        if (instance != null) return instance;
        instance = new Conductor(c);
        FaceView.talkTap = instance::tap;
        Tts.get(c).load();
        house.owl.nyx.brain.Timers timers = house.owl.nyx.brain.Timers.get(c);
        timers.setVoice(new house.owl.nyx.brain.Timers.Voice() {
            @Override
            public void announce(String text) {
                instance.announce(text);
            }

            @Override
            public void announceThen(String text, Runnable after) {
                instance.announceThen(text, after);
            }
        });
        timers.rearm();
        WakeWord w = WakeWord.start(c);
        if (w != null) w.addListener(instance);
        return instance;
    }

    public static Conductor get() {
        return instance;
    }

    @Override
    public void onWake(double p, long frame) {
        String st = state;
        if (st.equals("thinking") || st.equals("speaking")) {
            // while she says "Time's up" the bar is the ringing's own
            if (p < (house.owl.nyx.brain.Timers.ringingNow ? WakeWord.RING_CUTOFF : bargeCutoff)) {
                Log.i(TAG, String.format(Locale.US, "a wake (%.3f) while %s, under the barge-in cutoff", p, st));
                return;
            }
            wakeFrame = frame;
            long from = rewound(frame);
            barge("wake", () -> listen("barge", p, from));
            return;
        }
        wakeFrame = frame;
        long from = rewound(frame);
        worker.execute(() -> listen("wake", p, from));
    }

    /**
     * Where listening begins after a wake on `frame`. Over a ringing alarm further back: said in one breath, "Hey Nyx,
     * stop" is half over when the wake fires, and the rest of "stop" is too short for the VAD. Her name is in it then,
     * and AlarmTimes.overRing() takes it off.
     */
    private long rewound(long frame) {
        overRing = house.owl.nyx.brain.Timers.ringingNow;
        wokeAt = SystemClock.elapsedRealtime();
        return frame - (overRing ? OVER_RING_REWIND_MS : rewindMs) / 10;
    }

    /**
     * What's for the alarm in a segment that made no sense whole ("Duff thee alone" for "stop the alarm"): its start,
     * with her name and the loudest of the music, is cut off and the rest read again. Null: still nothing.
     */
    private String withoutHerName(float[] samples) {
        for (int ms : new int[]{350, 550, 750}) {
            int cut = ms * 16;
            if (samples.length - cut < 16 * 400) return null;                     // too little left to be a word
            Stt.Result again = Stt.get(ctx).transcribe(java.util.Arrays.copyOfRange(samples, cut, samples.length));
            String said = again.error != null ? null : forAlarm(again.text);
            Log.i(TAG, "read again from " + ms + " ms: \"" + again.text + "\" → " + said);
            if (said != null) return said;
        }
        return null;
    }

    private static final int OVER_RING_REWIND_MS = 800;
    private volatile long wokeAt;
    private volatile boolean overRing;                 // this listen began over a ringing timer or alarm

    /** The words for the alarm in `heard` as she'd have heard them in quiet ("Stop"), or null: not for the alarm. */
    private static String forAlarm(String heard) {
        house.owl.nyx.brain.AlarmTimes.Word w = house.owl.nyx.brain.AlarmTimes.overRing(heard);
        if (w == null) return null;
        return w == house.owl.nyx.brain.AlarmTimes.Word.STOP ? "Stop" : w == house.owl.nyx.brain.AlarmTimes.Word.UP ? "I'm up"
                : heard.replaceFirst("^.*?(?i)\\b(?=snooze|news|sneeze|not yet|let me|give me|just|a few|five|ten|nine|some|\\d)", "");
    }

    // ------------------------------------------------------------------ half heard over the ringing

    /** How long the music stays down after a "maybe", and how long she listens for a word to the alarm. */
    private static final long MAYBE_MS = 4000;
    private boolean noSmile;                            // worker only: this turn ends without her happy face
    private long maybeUntil;                           // worker only; 0: not listening for one
    private double maybeP;
    private final Ears.SegmentListener maybe = this::onMaybe;

    /**
     * That may have been "Hey Nyx" under the alarm's music. The music dips at once, so her name said again is heard
     * plainly (onWake), and "stop", "snooze" or "I'm up" said right after it counts by itself. Anything else, or
     * nothing: the music comes back and nothing has happened.
     */
    @Override
    public void onHint(double p, long frame) {
        house.owl.nyx.brain.Timers.get(ctx).dip(MAYBE_MS);
        long at = SystemClock.elapsedRealtime();
        worker.execute(() -> {
            if (!state.equals("idle") || !house.owl.nyx.brain.Timers.ringingNow) return;
            if (SystemClock.elapsedRealtime() - at > 1500) return;            // she was busy: too late for it
            if (maybeUntil == 0) Ears.get(ctx).wantVad(maybe, frame - OVER_RING_REWIND_MS / 10);
            maybeUntil = at + MAYBE_MS;
            maybeP = p;
            worker.schedule(this::maybeOver, MAYBE_MS + 50, TimeUnit.MILLISECONDS);
        });
    }

    private void maybeOver() {
        if (maybeUntil == 0 || SystemClock.elapsedRealtime() < maybeUntil) return;
        if (Ears.get(ctx).speaking() && SystemClock.elapsedRealtime() < maybeUntil + 3000) {      // mid-sentence
            worker.schedule(this::maybeOver, 250, TimeUnit.MILLISECONDS);
            return;
        }
        endMaybe();
    }

    private void endMaybe() {
        if (maybeUntil == 0) return;
        maybeUntil = 0;
        Ears.get(ctx).doneVad(maybe);
    }

    private void onMaybe(Ears.Segment s) {
        long poppedAt = SystemClock.elapsedRealtime();
        worker.execute(() -> {
            if (maybeUntil == 0 || !state.equals("idle")) return;
            if (!house.owl.nyx.brain.Timers.ringingNow) {
                endMaybe();
                return;
            }
            Stt.Result r = Stt.get(ctx).transcribe(s.samples);
            String text = r.error != null ? null : forAlarm(r.text);
            if (text == null && r.error == null) text = withoutHerName(s.samples);
            Log.i(TAG, "over the ringing: \"" + r.text + "\" → " + text);
            if (text == null) return;                      // not for the alarm; keep listening until the time is up
            endMaybe();
            house.owl.nyx.brain.Timers.get(ctx).quiet();
            why = "ring";
            wakeP = maybeP;
            turnAck = "";
            listenSince = SystemClock.elapsedRealtime();
            long endToText = s.endpointLagMs() + (SystemClock.elapsedRealtime() - poppedAt);
            finish(respond(text, String.format(Locale.US, "{\"at\":%d,\"why\":\"ring\",\"wake_p\":%.3f,\"ack\":null,\"heard\":true,"
                            + "\"speech_s\":%.2f,\"endpoint_lag_ms\":%d,\"stt_ms\":%d,\"speech_end_to_text_ms\":%d,\"text\":%s}",
                    System.currentTimeMillis(), wakeP, s.durationS(), s.endpointLagMs(), r.ms, endToText, house.owl.nyx.Json.str(text)), endToText));
        });
    }

    /**
     * A quick tap on her face (the UI thread): talk while idle, cancel while listening, stop while thinking or
     * talking. Always takes the tap.
     */
    public boolean tap() {
        String st = state;
        Log.i(TAG, "tap while " + st);
        switch (st) {
            case "idle":
                listenNow();
                break;
            case "listening":
                worker.execute(this::cancelListening);
                break;
            case "thinking":
            case "speaking":
                barge("tap", null);
                break;
            default:                       // "hearing": the words are a moment away
                break;
        }
        return true;
    }

    /** Off the worker (it's busy with her reply): stop her now; `then` runs on the worker once she's idle. */
    private void barge(String how, Runnable then) {
        bargeAt = SystemClock.elapsedRealtime();
        bargeHow = how;
        afterStop = then;
        Tts.get(ctx).stopAll();
        Log.i(TAG, "barge-in (" + how + ") while " + state);
        worker.execute(this::afterBarge);
    }

    /**
     * On the worker, queued by barge(): it runs after her turn, whose idleAgain() normally took the barge already.
     * If the turn ended between the check and the barge, the wake still gets its listen, and nothing carries over.
     */
    private void afterBarge() {
        if (!state.equals("idle")) return;
        Runnable then = afterStop;
        afterStop = null;
        if (then == null) bargeAt = 0;
        else then.run();
    }

    private void cancelListening() {
        if (!state.equals("listening")) return;
        Tts.get(ctx).stop();                       // her ack, if it's still playing
        Log.i(TAG, "listening cancelled by a tap");
        noSmile = true;
        finish(String.format(Locale.US, "{\"at\":%d,\"why\":\"%s\",\"wake_p\":%.3f,\"ack\":%s,\"heard\":false,"
                + "\"cancelled\":true}", System.currentTimeMillis(), why, wakeP, ackJson()));
    }

    public void setBargeCutoff(double c) {
        bargeCutoff = c;
    }

    public void setRewindMs(int ms) {
        rewindMs = Math.max(0, Math.min(1500, ms));
    }

    /** A tap, or a test: listen without the wake word. */
    public void listenNow() {
        overRing = false;
        worker.execute(() -> listen("tap", 1, -1));
    }

    private void listen(String why, double p, long fromFrame) {
        if (!state.equals("idle")) return;
        endMaybe();
        Tts.get(ctx).clearStop();
        house.owl.nyx.brain.Timers.get(ctx).quiet();      // "Hey Nyx" stops a ringing timer, and snoozes an alarm
        state = "listening";
        turnAck = "";
        this.why = why;
        wakeP = p;
        Stt.get(ctx).load();                 // normally loaded already; this retries after a push or a failure
        listenSince = SystemClock.elapsedRealtime();
        buzz();
        face("listening");
        Ears ears = Ears.get(ctx);
        ears.wantVad(this, fromFrame);
        Log.i(TAG, String.format(Locale.US, "listening (%s %.3f)", why, p));
        long since = listenSince;
        worker.schedule(() -> timeout(since), 250, TimeUnit.MILLISECONDS);
        if (why.equals("wake") && acks) worker.schedule(() -> ack(since), ACK_WAIT_MS, TimeUnit.MILLISECONDS);
    }

    /** On the worker, ACK_WAIT_MS after a wake: if you've said nothing more, she lets you know she's listening. */
    private void ack(long since) {
        if (!state.equals("listening") || listenSince != since) return;   // already hearing a command
        Ears ears = Ears.get(ctx);
        if (ears.speaking() || ears.speechOnFrame > wakeFrame) return;    // you went straight on
        Tts tts = Tts.get(ctx);
        if (!tts.ready()) return;
        // the VAD keeps going: if you start while she says it, both are in one segment and her word comes off
        long t0 = SystemClock.elapsedRealtime();
        Tts.Said said = tts.ack(new FaceFollows(false));
        if (said == null) return;
        ackUntilMs = SystemClock.elapsedRealtime() + 100;      // and the room's echo of it
        turnAck = said.spoken;
        Log.i(TAG, "ack: " + said.spoken + " (" + (SystemClock.elapsedRealtime() - t0) + " ms)");
        if (state.equals("listening")) face("listening");
        listenSince = SystemClock.elapsedRealtime();   // the 6 s for you to speak start after her ack
        long s2 = listenSince;
        worker.schedule(() -> timeout(s2), 250, TimeUnit.MILLISECONDS);
    }

    private String ackJson() {
        return turnAck.isEmpty() ? "null" : house.owl.nyx.Json.str(turnAck);
    }

    public void setAcks(boolean on) {
        acks = on;
    }

    /** Gives up if nobody speaks within 6 s, or after 16 s in all. */
    private void timeout(long since) {
        if (!state.equals("listening") || listenSince != since) return;
        long t = SystemClock.elapsedRealtime() - since;
        Ears ears = Ears.get(ctx);
        if ((t > NO_SPEECH_MS && !ears.speaking()) || t > MAX_LISTEN_MS) {
            Log.i(TAG, "nothing said; idle again");
            finish(String.format(Locale.US, "{\"at\":%d,\"why\":\"%s\",\"wake_p\":%.3f,\"ack\":%s,\"heard\":false}",
                    System.currentTimeMillis(), why, wakeP, ackJson()));
            puzzled();                             // after: the face drops "oops" while she's still listening
            return;
        }
        worker.schedule(() -> timeout(since), 250, TimeUnit.MILLISECONDS);
    }

    @Override
    public void onSegment(Ears.Segment s) {
        long poppedAt = SystemClock.elapsedRealtime();
        worker.execute(() -> {
            if (!state.equals("listening")) return;
            state = "hearing";
            Ears.get(ctx).doneVad(this);
            face("processing");
            Stt.Result r = Stt.get(ctx).transcribe(s.samples);
            String text = WAKE_TAIL.matcher(r.text).replaceFirst("");
            if (overRing) {
                String said = forAlarm(r.text);
                // it ended about when the wake fired: that was only her name, however it was read ("Inix?")
                boolean onlyName = s.poppedAtMs - s.endpointLagMs() < wokeAt + 250;
                if (said == null && !onlyName) said = withoutHerName(s.samples);
                if (said != null) text = said;
                else if (onlyName || JUST_HER_NAME.matcher(text).matches()) text = "";       // the rewind brought it: listen on
                else if (house.owl.nyx.brain.AlarmTimes.garbled(text)) {
                    Log.i(TAG, "garbled over the ringing: \"" + r.text + "\"");
                    // the ringing has stopped already: "Snooze" and "Stop" only have her say so
                    text = house.owl.nyx.brain.Timers.get(ctx).snoozing() != null ? "Snooze" : "Stop";
                }
            }
            // a segment that began before her ack ended has her ack word in it ("Sup? Turn off the lights.")
            long segStartMs = s.poppedAtMs - s.endpointLagMs() - Math.round(s.durationS() * 1000);
            if (!turnAck.isEmpty() && segStartMs < ackUntilMs) {
                String t2 = ACK_ECHO.matcher(text).replaceFirst("").trim();
                Log.i(TAG, "heard during her ack: \"" + text + "\" → \"" + t2 + "\"");
                text = t2;
            }
            if (r.error == null && text.isEmpty() && SystemClock.elapsedRealtime() - listenSince < MAX_LISTEN_MS) {
                // nothing in it (a cough, the tail of "Nyx", her own ack): keep listening for the real thing
                Log.i(TAG, String.format(Locale.US, "%.2f s with no words; still listening", s.durationS()));
                state = "listening";
                face("listening");
                Ears.get(ctx).wantVad(this);
                return;
            }
            if (!text.isEmpty()) text = Character.toUpperCase(text.charAt(0)) + text.substring(1);
            // from the real end of speech (the segment's last sample) to the words: the VAD's 0.4 s of silence,
            // any queueing, then the recognizer
            long endToText = s.endpointLagMs() + (SystemClock.elapsedRealtime() - poppedAt);
            String turn = String.format(Locale.US, "{\"at\":%d,\"why\":\"%s\",\"wake_p\":%.3f,\"ack\":%s,\"heard\":true,"
                            + "\"speech_s\":%.2f,\"endpoint_lag_ms\":%d,\"stt_ms\":%d,\"speech_end_to_text_ms\":%d,"
                            + "\"text\":%s%s}", System.currentTimeMillis(), why, wakeP, ackJson(), s.durationS(), s.endpointLagMs(),
                    r.ms, endToText, house.owl.nyx.Json.str(text),
                    r.error == null ? "" : ",\"stt_error\":" + house.owl.nyx.Json.str(r.error));
            Log.i(TAG, "heard " + turn);
            if (parrot && !text.isEmpty()) {
                Tts.Said said = utter(text, text);          // finish() makes her idle (and runs a barge's listen)
                if (said != null) turn = turn.substring(0, turn.length() - 1) + ",\"tts\":" + said.json() + "}";
                finish(turn);
                return;
            }
            if (text.isEmpty() || r.error != null) {
                noSmile = true;
                finish(turn);
                puzzled();
                return;
            }
            finish(respond(text, turn, endToText));
            if (asks) worker.execute(() -> listen("ask", 1, -1));      // "Shall I?" wants an answer without her name
        });
    }

    /** What she said last was a question that she needs answered. */
    private boolean asks;

    /**
     * On the worker, with what was heard: her mind answers aloud (Phase 4). Returns the turn's log line with the
     * reply added. `endToText` is the end of speech → words time (0 for typed text).
     */
    private String respond(String text, String turn, long endToText) {
        state = "thinking";
        stage("heard", text);
        FaceView.formal(house.owl.nyx.Site.careful(ctx));
        house.owl.nyx.brain.Mind.Reply rep = house.owl.nyx.brain.Mind.get(ctx).answer(text, new FaceFollows(true) {
            @Override
            public void onStart(long ms) {
                state = "speaking";                // her "Mm," counts (a tap stops it); her face waits for words
            }

            @Override
            public void onChunk(String chunk) {
                stage("says", chunk);
            }
        });
        // the executive officer asks only what needs an answer; the others end on a question for fun, and that must not open the microphone
        asks = (rep.asks || house.owl.nyx.Site.careful(ctx) && rep.text.strip().endsWith("?")) && (rep.said == null || !rep.said.stopped);
        if (rep.said == null && !rep.text.isEmpty()) stage("says", rep.text);   // no voice: the words at least
        stage("capdone", "");
        long firstSound = rep.said != null && rep.said.firstSoundMs >= 0 ? endToText + rep.said.firstSoundMs : -1;
        long firstWord = rep.said != null && rep.said.firstWordMs >= 0 ? endToText + rep.said.firstWordMs : -1;
        return turn.substring(0, turn.length() - 1) + String.format(Locale.US,
                ",\"reply\":%s,\"speech_end_to_first_sound_ms\":%d,\"speech_end_to_first_word_ms\":%d}",
                rep.json(), firstSound, firstWord);
    }

    /** A turn from typed text (`tools/nyx brain ask`): as if heard, answered aloud. Returns its log line. */
    public String ask(String text) throws Exception {
        return worker.submit(() -> {
            if (!state.equals("idle")) return "{\"error\":\"busy: " + state + "\"}";
            Tts.get(ctx).clearStop();
            state = "thinking";
            why = "text";
            face("processing");
            String turn = String.format(Locale.US, "{\"at\":%d,\"why\":\"text\",\"heard\":true,\"text\":%s}",
                    System.currentTimeMillis(), house.owl.nyx.Json.str(text));
            String done = respond(text, turn, 0);
            finish(done);
            return done;
        }).get();
    }

    /**
     * Her face follows what can be heard of her: talking while there are words, her mouth closed in a pause, and in
     * an answer her thinking face whenever nothing plays and more is to come. Before 0.23.0 her first "Mm," put on
     * her talking face for the rest of the turn, so she mouthed in silence for as long as the model thought.
     * Posted, not awaited: these come between writes to the speaker.
     */
    private static class FaceFollows implements Tts.Listener {
        private final boolean answering;         // or an announcement, an ack: nothing to think about
        private boolean talking;

        FaceFollows(boolean answering) {
            this.answering = answering;
        }

        @Override
        public void onVoice(Sounding.Now now) {
            switch (now) {
                case TALKING:
                    if (talking) FaceView.post("mouth", "on");
                    else FaceView.post("state", "responding");
                    talking = true;
                    break;
                case PAUSE:
                    FaceView.post("mouth", "off");
                    break;
                default:
                    if (!answering) {
                        FaceView.post("mouth", "off");
                        break;
                    }
                    if (talking) FaceView.post("state", "processing");
                    talking = false;
                    FaceView.post("mouth", now == Sounding.Now.ASIDE ? "on" : "off");
            }
        }

        @Override
        public void onDone(boolean stopped) {
            FaceView.post("mouth", answering ? "done" : "off");     // done: thinking again if the turn goes on
        }
    }

    /** On the worker: her talking face and the caption while she says it, then idle; null if her voice isn't loaded. */
    private Tts.Said speakNow(String text, String heard) {
        Tts.Said said = utter(text, heard);
        if (state.equals("speaking")) idleAgain();
        return said;
    }

    /** As speakNow, but she stays "speaking" for the caller to finish the turn. */
    private Tts.Said utter(String text, String heard) {
        Tts tts = Tts.get(ctx);
        if (!tts.ready()) {
            Log.w(TAG, "her voice isn't loaded: " + tts.brief());
            return null;
        }
        tts.clearStop();
        state = "speaking";
        Tts.Said said = tts.speak(text, heard, new FaceFollows(true) {
            @Override
            public void onStart(long ms) {
                caption(text);
            }
        });
        return said;
    }

    /** A timer or alarm going off: she says it when she's free (no filler, no listening after). */
    public void announce(String text) {
        worker.execute(() -> sayPlainIfIdle(text));
    }

    /** As announce, then `after` once her line has played (at once if she was busy and skipped it): the alarm music. */
    public void announceThen(String text, Runnable after) {
        worker.execute(() -> {
            try {
                sayPlainIfIdle(text);
            } finally {
                after.run();
            }
        });
    }

    /**
     * An announcement from the house (POST /announce: the doorbell, a door, the laundry). Unlike a timer's, it is not
     * dropped when she is busy: she says it as soon as she is free, waiting up to `waitMs`; after that it is shown as
     * a caption only. Returns at once; the waiting happens on its own thread so the worker stays free for her turn.
     */
    public void announceWhenFree(String text, long waitMs) {
        Thread t = new Thread(() -> {
            long until = System.currentTimeMillis() + waitMs;
            while (true) {
                try {
                    if (worker.submit(() -> sayPlainIfIdle(text)).get()) return;
                } catch (Exception e) {
                    return;
                }
                if (System.currentTimeMillis() > until) {
                    caption(text);
                    return;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "nyx-announce");
        t.setDaemon(true);
        t.start();
    }

    /** On the worker: says `text` plainly if she is idle (false when she is in a turn). No voice loaded: a caption. */
    private boolean sayPlainIfIdle(String text) {
        if (!state.equals("idle")) return false;
        Tts tts = Tts.get(ctx);
        if (!tts.ready()) {
            caption(text);
            return true;
        }
        tts.clearStop();
        state = "speaking";
        tts.speakPlain(text, new FaceFollows(false) {
            @Override
            public void onStart(long ms) {
                caption(text);
            }
        });
        idleAgain();
        return true;
    }

    /** Says `text` now (the `voice say` test), waiting until she's done. */
    public Tts.Said say(String text) throws Exception {
        return say(text, null);
    }

    /** As say(text); `heard` is what she's answering (it picks her filler), or null. */
    public Tts.Said say(String text, String heard) throws Exception {
        return worker.submit(() -> {
            if (!state.equals("idle")) return null;          // she's in a turn: not over it
            return speakNow(text, heard);
        }).get();
    }

    public void setParrot(boolean on) {
        parrot = on;
    }

    private void finish(String turn) {
        Ears.get(ctx).doneVad(this);             // counted per user: a second call is a no-op
        if (bargeAt > 0) {
            long stopped = Tts.get(ctx).stoppedAtMs;
            turn = turn.substring(0, turn.length() - 1) + String.format(Locale.US,
                    ",\"barge\":{\"how\":\"%s\",\"to_silence_ms\":%d}}", bargeHow, stopped >= bargeAt ? stopped - bargeAt : -1);
        }
        lastTurn = turn;
        turns++;
        log(turn);
        notifyTranscript(turn);
        idleAgain();
    }

    /** Subscribe to completed turns for a live transcript; the callback runs on the conductor worker. */
    public void addTranscriptListener(Transcript.Listener l) {
        synchronized (turnListeners) {
            if (!turnListeners.contains(l)) turnListeners.add(l);
        }
    }

    public void removeTranscriptListener(Transcript.Listener l) {
        synchronized (turnListeners) {
            turnListeners.remove(l);
        }
    }

    private void notifyTranscript(String turn) {
        Transcript.Entry e = Transcript.parseTurn(turn);
        if (e == null || e.empty()) return;
        java.util.List<Transcript.Listener> copy;
        synchronized (turnListeners) {
            copy = new java.util.ArrayList<>(turnListeners);
        }
        for (Transcript.Listener l : copy) {
            try {
                l.onTurn(e);
            } catch (RuntimeException ex) {
                Log.w(TAG, "transcript listener", ex);
            }
        }
    }

    /**
     * On the worker: she's idle; if a wake cut her off, she listens now, and that turn's log keeps the barge's timing
     * (the turn she was cut off in has it too, when it was one).
     */
    private void idleAgain() {
        state = "idle";
        // stopped, called off, or nothing made out: no smile for that
        face(bargeAt > 0 || noSmile ? "cut" : "wake");
        noSmile = false;
        Runnable then = afterStop;
        afterStop = null;
        if (then == null) bargeAt = 0;
        else then.run();
    }

    /** Nothing she could make out: her puzzled face (the face's error reaction). */
    private void puzzled() {
        try {
            FaceView.command("error", "stt-no-text-recognized");
        } catch (InterruptedException ignored) {
        }
    }

    /** The stage: heard (yours), says (one more of hers), capdone. */
    private void stage(String cmd, String text) {
        try {
            FaceView.command(cmd, text);
        } catch (InterruptedException ignored) {
        }
    }

    private File turnsFile() {
        return new File(ctx.getFilesDir(), "turns.jsonl");
    }

    /** One line per turn; trimmed to the last 200 when it passes 400. */
    private synchronized void log(String turn) {
        File f = turnsFile();
        try {
            try (FileWriter w = new FileWriter(f, StandardCharsets.UTF_8, true)) {
                w.write(turn + "\n");
            }
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            if (lines.size() > 400) Files.write(f.toPath(), lines.subList(lines.size() - 200, lines.size()),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "couldn't log the turn", e);
        }
    }

    /** The last n turns, as a JSON array. */
    public synchronized String recentTurns(int n) {
        try {
            File f = turnsFile();
            if (!f.isFile()) return "[]";
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            return "[" + String.join(",", lines.subList(Math.max(0, lines.size() - n), lines.size())) + "]";
        } catch (Exception e) {
            return "[]";
        }
    }

    private void caption(String text) {
        try {
            FaceView.command("say", text);
        } catch (InterruptedException ignored) {
        }
    }

    private void buzz() {
        try {
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(40, 120));
        } catch (RuntimeException ignored) {
        }
    }

    private void face(String st) {
        try {
            FaceView.command("state", st);
        } catch (InterruptedException ignored) {
        }
    }

    public String status() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"rewind_ms\":%d,\"barge_cutoff\":%.3f,\"parrot\":%b,"
                        + "\"acks\":%b,\"turns\":%d,\"last\":%s}", state, rewindMs, bargeCutoff, parrot, acks, turns, lastTurn);
    }
}
