package house.owl.nyx.brain;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import house.owl.nyx.Json;
import house.owl.nyx.voice.Brain;
import house.owl.nyx.voice.SpeechStream;
import house.owl.nyx.voice.Tts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Her mind: what she does with what she heard (Phase 4, plan.md §3 "The brain in detail"). One turn at a time, on
 * the conductor's worker:
 *
 * 1. Rules (Rules.parse): reflexes run here with a line from her pools, no model; what must go to the big brain is
 *    routed there by rule; "stop" / "never mind" ends it quietly; a safety moment goes to the model with a note.
 * 2. Otherwise the local model answers, streamed into her voice as it writes, one or two sentences.
 *
 * The house, memory, the model's own tool calls and the big brain join milestone by milestone (B3–B5).
 */
public final class Mind {
    public static final String TAG = "NyxMind";
    /** Her persona's rule, enforced here: one or two sentences, and the model may write at most this much. */
    public static final int MAX_SENTENCES = 2, MAX_TOKENS = 80;

    private static volatile Mind instance;
    private final Context ctx;
    private final Hands hands;

    private Mind(Context c) {
        ctx = c.getApplicationContext();
        hands = new Hands(ctx);
    }

    public static synchronized Mind get(Context c) {
        if (instance == null) instance = new Mind(c);
        return instance;
    }

    /** What one turn did, for the turn log. */
    public static final class Reply {
        public String route = "local", text = "", error;
        public long firstTokenMs = -1, brainMs = -1;
        public List<Move> moves = new ArrayList<>();
        public List<String> facts = new ArrayList<>();
        public Brain.Turn turn;
        public Tts.Said said;

        public String json() {
            StringBuilder b = new StringBuilder();
            b.append("{\"route\":").append(Json.str(route))
                    .append(",\"moves\":").append(Rules.json(moves))
                    .append(",\"text\":").append(Json.str(text))
                    .append(",\"error\":").append(error == null ? "null" : Json.str(error));
            if (!facts.isEmpty()) {
                b.append(",\"facts\":[");
                for (int i = 0; i < facts.size(); i++) b.append(i > 0 ? "," : "").append(Json.str(facts.get(i)));
                b.append(']');
            }
            if (turn != null) {
                b.append(String.format(Locale.US, ",\"llm\":{\"device\":\"%s\",\"first_token_ms\":%d,\"total_ms\":%d,"
                                + "\"prompt_n\":%d,\"cache_n\":%d,\"predicted_n\":%d}", turn.device, turn.firstTokenMs,
                        turn.totalMs, turn.promptN, turn.cacheN, turn.predictedN));
            }
            if (said != null) b.append(",\"tts\":").append(said.json());
            return b.append('}').toString();
        }
    }

    /** The first moves for `heard`, without doing anything (`brain route`, the exit test). */
    public List<Move> route(String heard) {
        return Rules.parse(heard);
    }

    /**
     * Answers `heard` aloud and returns when she's done. `l` hears her voice start and each chunk as it plays (the
     * conductor's face and captions). With her voice not loaded the reply is still written (Reply.text) for a caption.
     */
    public Reply answer(String heard, Tts.Listener l) {
        Timers.get(ctx).hush();                       // anything said to her stops a ringing timer
        Reply r = new Reply();
        r.moves = Rules.parse(heard);
        if (r.moves.isEmpty()) return local(heard, null, l, r);
        Move m0 = r.moves.get(0);
        if (m0.tool.equals("none")) {
            if (m0.safety) {                           // a fixed, checked line, said straight away
                r.route = "safety";
                return speak(Lines.get(ctx).pick("safety_" + m0.why), heard, l, r);
            }
            r.route = "hush";                          // "never mind": nothing to say
            return r;
        }
        if (m0.tool.equals("ask_big_brain")) {
            r.route = "big";
            return speak(Lines.get(ctx).pick("big_not_yet"), heard, l, r);
        }
        r.route = "reflex";
        StringBuilder say = new StringBuilder();
        for (Move m : r.moves) {
            Hands.Done d = hands.run(m, heard);
            if (!d.fact.isEmpty()) r.facts.add(m.tool + ": " + d.fact);
            if (!d.ok) r.error = d.fact;
            if (!d.say.isEmpty()) say.append(say.length() > 0 ? " " : "").append(d.say);
        }
        return speak(say.toString(), heard, l, r);
    }

    /** A known line, said whole. */
    private Reply speak(String text, String heard, Tts.Listener l, Reply r) {
        r.text = text;
        Tts tts = Tts.get(ctx);
        if (!text.isEmpty() && tts.ready()) r.said = tts.speak(text, heard, l);
        Brain b = Brain.get();
        if (b != null) b.addHistory(heard, text);
        Log.i(TAG, r.route + ": \"" + heard + "\" → \"" + text + "\"");
        return r;
    }

    /** The local model answers, streamed into her voice. `note` (or null) goes after what she heard. */
    private Reply local(String heard, String note, Tts.Listener l, Reply r) {
        Brain b = Brain.get();
        if (b == null) {
            r.error = "no brain";
            return r;
        }
        if (r.moves.isEmpty()) r.route = "local";
        SpeechStream s = new SpeechStream(MAX_SENTENCES);
        long t0 = SystemClock.elapsedRealtime();
        String asked = note == null ? heard : heard + note;
        Thread think = new Thread(() -> {
            try {
                r.turn = b.say(asked, MAX_TOKENS, s::add, s.cancelFlag(), false);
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
        if (r.text.isEmpty() && r.error != null) {
            // the local brain is down or restarting: say so rather than nothing
            r.route = r.route + "-down";
            return speak(Lines.get(ctx).pick("brain_down"), heard, l, r);
        }
        b.addHistory(heard, r.text);
        Log.i(TAG, "answered \"" + heard + "\" → \"" + r.text + "\"" + (r.error == null ? "" : " (" + r.error + ")"));
        return r;
    }
}
