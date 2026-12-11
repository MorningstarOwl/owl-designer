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
 * After a wake with nothing more said (the VAD hears no speech ACK_WAIT_MS on), she says one of her acks ("Hi?",
 * "Sup?") so you know she's listening. Her ears stay open meanwhile (there's no echo canceller until M6), so
 * whatever she hears that began before her ack ended loses its leading ack word: her own "Sup?" alone becomes
 * nothing, "Sup? Turn off the lights" (you started while she spoke) becomes the command. A command said straight after "Hey Nyx" gets no ack.
 * In parrot mode (`voice parrot on`) she says back what she heard, in her voice: ears to mouth with no brain.
 * The brain joins in M5. Every turn's timings go to files/turns.jsonl (the last 200).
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
    private volatile boolean parrot, acks = true;
    /** Her ack this turn ("" for none), for the turn log. */
    private volatile String turnAck = "";
    private volatile long wakeFrame = -1, ackUntilMs;
    /** What's left of "Hey Nyx" when the rewind catches its tail ("X, what time is it?"). */
    private static final java.util.regex.Pattern WAKE_TAIL = java.util.regex.Pattern.compile(
            "^(?:hey[,.]?\\s+)?(?:(?:nyx|nix|nicks|knicks|nick|next)[,.!]|(?:x|ex)[,.!]?)\\s+(?=\\S)",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private volatile String lastTurn = "{}";

    private Conductor(Context c) {
        ctx = c.getApplicationContext();
    }

    public static synchronized Conductor start(Context c) {
        if (instance != null) return instance;
        instance = new Conductor(c);
        Tts.get(c).load();
        house.owl.nyx.brain.Timers timers = house.owl.nyx.brain.Timers.get(c);
        timers.setVoice(instance::announce);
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
        wakeFrame = frame;
        worker.execute(() -> listen("wake", p, frame - rewindMs / 10));
    }

    public void setRewindMs(int ms) {
        rewindMs = Math.max(0, Math.min(1500, ms));
    }

    /** A tap, or a test: listen without the wake word. */
    public void listenNow() {
        worker.execute(() -> listen("tap", 1, -1));
    }

    private void listen(String why, double p, long fromFrame) {
        if (!state.equals("idle")) return;
        house.owl.nyx.brain.Timers.get(ctx).hush();       // "Hey Nyx" stops a ringing timer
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
        Tts.Said said = tts.ack(new Tts.Listener() {
            @Override
            public void onStart(long ms) {
                face("responding");
            }
        });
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
                Tts.Said said = speakNow(text, text);
                if (said != null) turn = turn.substring(0, turn.length() - 1) + ",\"tts\":" + said.json() + "}";
                finish(turn);
                return;
            }
            if (text.isEmpty() || r.error != null) {
                finish(turn);
                return;
            }
            finish(respond(text, turn, endToText));
        });
    }

    /**
     * On the worker, with what was heard: her mind answers aloud (Phase 4). Returns the turn's log line with the
     * reply added. `endToText` is the end of speech → words time (0 for typed text).
     */
    private String respond(String text, String turn, long endToText) {
        state = "thinking";
        caption("\u201c" + text + "\u201d");
        house.owl.nyx.brain.Mind.Reply rep = house.owl.nyx.brain.Mind.get(ctx).answer(text, new Tts.Listener() {
            @Override
            public void onStart(long ms) {
                state = "speaking";
                face("responding");
            }

            @Override
            public void onChunk(String chunk) {
                caption(chunk);
            }
        });
        if (rep.said == null && !rep.text.isEmpty()) caption(rep.text);      // no voice: the words at least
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

    /** On the worker: her talking face and the caption while she says it; null if her voice isn't loaded. */
    private Tts.Said speakNow(String text, String heard) {
        Tts tts = Tts.get(ctx);
        if (!tts.ready()) {
            Log.w(TAG, "her voice isn't loaded: " + tts.brief());
            return null;
        }
        state = "speaking";
        Tts.Said said = tts.speak(text, heard, new Tts.Listener() {
            @Override
            public void onStart(long ms) {
                face("responding");
                caption(text);
            }
        });
        face("wake");
        state = "idle";
        return said;
    }

    /** A timer or alarm going off: she says it when she's free (no filler, no listening after). */
    public void announce(String text) {
        worker.execute(() -> {
            if (!state.equals("idle")) return;
            Tts tts = Tts.get(ctx);
            if (!tts.ready()) {
                caption(text);
                return;
            }
            state = "speaking";
            tts.speakPlain(text, new Tts.Listener() {
                @Override
                public void onStart(long ms) {
                    face("responding");
                    caption(text);
                }
            });
            face("wake");
            state = "idle";
        });
    }

    /** Says `text` now (the `voice say` test, a brain reply), waiting until she's done. */
    public Tts.Said say(String text) throws Exception {
        return say(text, null);
    }

    /** As say(text); `heard` is what she's answering (it picks her filler), or null. */
    public Tts.Said say(String text, String heard) throws Exception {
        return worker.submit(() -> speakNow(text, heard)).get();
    }

    public void setParrot(boolean on) {
        parrot = on;
    }

    private void finish(String turn) {
        Ears.get(ctx).doneVad(this);             // counted per user: a second call is a no-op
        lastTurn = turn;
        turns++;
        log(turn);
        state = "idle";
        face("wake");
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
        return String.format(Locale.US, "{\"state\":\"%s\",\"rewind_ms\":%d,\"parrot\":%b,\"acks\":%b,\"turns\":%d,\"last\":%s}",
                state, rewindMs, parrot, acks, turns, lastTurn);
    }
}
