package house.owl.nyx.brain;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import house.owl.nyx.Json;
import house.owl.nyx.voice.Brain;
import house.owl.nyx.voice.SpeechStream;
import house.owl.nyx.voice.Tts;

import java.util.Locale;

/**
 * Her mind: what she does with what she heard (Phase 4, plan.md §3 "The brain in detail"). One turn at a time, on
 * the conductor's worker. B1: the local model answers, streamed into her voice as it writes, one or two sentences.
 * The tiers grow a milestone at a time: reflexes, the house, tools and memory, the big brain.
 */
public final class Mind {
    public static final String TAG = "NyxMind";
    /** Her persona's rule, enforced here: one or two sentences, and the model may write at most this much. */
    public static final int MAX_SENTENCES = 2, MAX_TOKENS = 80;

    private static volatile Mind instance;
    private final Context ctx;

    private Mind(Context c) {
        ctx = c.getApplicationContext();
    }

    public static synchronized Mind get(Context c) {
        if (instance == null) instance = new Mind(c);
        return instance;
    }

    /** What one turn did, for the turn log. */
    public static final class Reply {
        public String route = "local", text = "", error;
        public long firstTokenMs = -1, brainMs = -1;
        public Brain.Turn turn;
        public Tts.Said said;

        public String json() {
            StringBuilder b = new StringBuilder();
            b.append("{\"route\":").append(Json.str(route))
                    .append(",\"text\":").append(Json.str(text))
                    .append(",\"error\":").append(error == null ? "null" : Json.str(error));
            if (turn != null) {
                b.append(String.format(Locale.US, ",\"llm\":{\"device\":\"%s\",\"first_token_ms\":%d,\"total_ms\":%d,"
                                + "\"prompt_n\":%d,\"cache_n\":%d,\"predicted_n\":%d}", turn.device, turn.firstTokenMs,
                        turn.totalMs, turn.promptN, turn.cacheN, turn.predictedN));
            }
            if (said != null) b.append(",\"tts\":").append(said.json());
            return b.append('}').toString();
        }
    }

    /**
     * Answers `heard` aloud and returns when she's done. `l` hears her voice start and each chunk as it plays (the
     * conductor's face and captions). With her voice not loaded the reply is still written (Reply.text) for a caption.
     */
    public Reply answer(String heard, Tts.Listener l) {
        Reply r = new Reply();
        Brain b = Brain.get();
        if (b == null) {
            r.error = "no brain";
            return r;
        }
        SpeechStream s = new SpeechStream(MAX_SENTENCES);
        long t0 = SystemClock.elapsedRealtime();
        Thread think = new Thread(() -> {
            try {
                r.turn = b.say(heard, MAX_TOKENS, s::add, s.cancelFlag(), false);
            } finally {
                s.end();
            }
        }, "nyx-mind");
        think.start();
        Tts tts = Tts.get(ctx);
        r.said = tts.ready() ? tts.speak(s, heard, l) : null;
        if (r.said == null) {            // no voice: let the brain finish and keep the text for a caption
            try {
                while (true) {
                    String c = s.next();
                    if (c == null) break;
                }
            } catch (InterruptedException ignored) {
            }
        }
        try {
            think.join(5_000);
        } catch (InterruptedException ignored) {
        }
        r.brainMs = SystemClock.elapsedRealtime() - t0;
        r.text = s.spoken();
        if (r.turn != null) {
            r.firstTokenMs = r.turn.firstTokenMs;
            if (r.turn.error != null && !r.turn.error.equals("cancelled")) r.error = r.turn.error;
        }
        if (r.text.isEmpty() && r.error != null && tts.ready()) {
            // the local brain is down or restarting: say so rather than nothing
            r.said = tts.speak("Sorry, my head's a little foggy right now. Try me again in a sec.", null, l);
            r.route = "local-down";
            return r;
        }
        b.addHistory(heard, r.text);
        Log.i(TAG, "answered \"" + heard + "\" → \"" + r.text + "\"" + (r.error == null ? "" : " (" + r.error + ")"));
        return r;
    }
}
