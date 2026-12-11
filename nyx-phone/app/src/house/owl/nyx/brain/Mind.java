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
    public static final int MAX_SENTENCES = 2, MAX_TOKENS = 120;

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
        /** Say the next line with no filler (one has already played this turn). */
        boolean plain;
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

    /**
     * The first moves for `heard`, decided but not done (`brain route`, the exit test): the rules, her memory, then
     * the local model's first move (a tool call, or "none" as soon as it starts to answer). With `test`, the test's
     * own memory is used, and what it's told to remember is kept there so later questions can find it.
     */
    public List<Move> route(String heard, boolean test) {
        Memory mem = test ? Memory.test(ctx) : Memory.get(ctx);
        List<Move> ms = byRules(heard, mem);
        if (test) for (Move m : ms) if (m.tool.equals("remember") && m.str("fact") != null) mem.remember(m.str("fact"));
        if (!ms.isEmpty()) return ms;
        Brain b = Brain.get();
        List<Move> out = new ArrayList<>();
        if (b == null) return out;
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        Brain.Turn t = b.say(heard, MAX_TOKENS, piece -> {
            if (!piece.isBlank()) stop.set(true);          // she's answering herself: that's her move
        }, stop, false);
        Move m = t.toolCalls.isEmpty() ? new Move("none") : fromCall(t.toolCalls.get(0));
        m.by = "model";
        if (t.error != null && !t.error.equals("cancelled")) m.why = "error: " + t.error;
        out.add(m);
        return out;
    }

    /** The rules, then her memory: a question about something she was told ("how do I take my coffee?"). */
    List<Move> byRules(String heard, Memory mem) {
        List<Move> ms = Rules.parse(heard);
        if (!ms.isEmpty()) return ms;
        String t = Rules.clean(heard);
        boolean question = heard.trim().endsWith("?") || t.matches("^(?:what|when|where|who|which|how|do|does|did|is|are|was|tell me)\\b.*");
        if (question && t.matches(".*\\b(?:my|i|i'm|me|mine)\\b.*")) {
            List<String> kw = Memory.keywords(t);
            for (String f : mem.recall(t, 1)) {
                int hits = 0;
                List<String> fw = Memory.keywords(f);
                for (String k : kw) for (String w : fw) if (w.startsWith(k) || k.startsWith(w)) {
                    hits++;
                    break;
                }
                if (hits >= 1 && hits * 2 >= kw.size()) {
                    Move m = new Move("recall").arg("query", t);
                    m.by = "memory";
                    ms.add(m);
                }
            }
        }
        return ms;
    }

    /** A tool call from the model as a move. */
    static Move fromCall(String[] call) {
        Move m = new Move(call[0].trim());
        try {
            if (!call[1].isBlank()) {
                org.json.JSONObject a = new org.json.JSONObject(call[1]);
                for (java.util.Iterator<String> it = a.keys(); it.hasNext(); ) {
                    String k = it.next();
                    Object v = a.get(k);
                    m.arg(k, v == org.json.JSONObject.NULL ? null : v);
                }
            }
        } catch (Exception e) {
            m.why = "bad arguments: " + call[1];
        }
        return m;
    }

    /**
     * Answers `heard` aloud and returns when she's done. `l` hears her voice start and each chunk as it plays (the
     * conductor's face and captions). With her voice not loaded the reply is still written (Reply.text) for a caption.
     */
    public Reply answer(String heard, Tts.Listener l) {
        Timers.get(ctx).hush();                       // anything said to her stops a ringing timer
        Reply r = new Reply();
        Memory mem = Memory.get(ctx);
        r.moves = byRules(heard, mem);
        if (r.moves.isEmpty()) {
            local(heard, null, l, r);
            if (r.turn != null && !r.turn.toolCalls.isEmpty() && r.text.isEmpty()) {
                // the model chose a tool: do it, and say how it went (her filler has already played)
                Move m = fromCall(r.turn.toolCalls.get(0));
                m.by = "model";
                r.moves.add(m);
                r.route = "model:" + m.tool;
                r.plain = true;
            } else {
                mem.turn(heard, r.text, r.route);
                return r;
            }
        }
        Reply done = act(heard, l, r);
        mem.turn(heard, done.text, done.route);
        return done;
    }

    /** Does r.moves and says what happened. */
    private Reply act(String heard, Tts.Listener l, Reply r) {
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
        if (!r.route.startsWith("model")) r.route = m0.by.equals("memory") ? "memory" : "reflex";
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
        if (!text.isEmpty() && tts.ready()) r.said = r.plain ? tts.speakPlain(text, l) : tts.speak(text, heard, l);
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
