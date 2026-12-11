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
    /** With no word from the big brain this long, she says she's still on it. */
    static final long STILL_AFTER_MS = 4500;
    private static final java.util.regex.Pattern JOKE = java.util.regex.Pattern.compile("\\b(?:joke|jokes|riddle|pun|knock knock)\\b");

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
        /** She has already said she's thinking (the small model stalled): the big brain needs no "let me think". */
        boolean thought;
        public List<Move> moves = new ArrayList<>();
        public List<String> facts = new ArrayList<>();
        public Brain.Turn turn;
        public Tts.Said said;
        public BigBrain.Result big;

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
            if (big != null) b.append(String.format(Locale.US, ",\"big\":{\"route\":%s,\"tried\":%s,\"session\":%s,"
                            + "\"connect_ms\":%d,\"first_token_ms\":%d,\"total_ms\":%d,\"error\":%s}", Json.str(big.route),
                    Json.str(String.join(",", big.tried)), big.session == null ? "null" : Json.str(big.session),
                    big.connectMs, big.firstTokenMs, big.totalMs, big.error == null ? "null" : Json.str(big.error)));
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
            } else if (r.error == null && stalled(r.text)) {
                // the small model said "let me think about that" and stopped: that's a question for the big brain
                Move m = new Move("ask_big_brain");
                m.by = "fallback";
                m.why = "the small brain stalled";
                r.moves.add(m);
                r.plain = r.thought = true;
                r.facts.add("stalled: " + r.text);
            } else {
                mem.turn(heard, r.text, r.route);
                return r;
            }
        }
        Reply done = act(heard, l, r);
        mem.turn(heard, done.text, done.route);
        return done;
    }

    private static final java.util.regex.Pattern STALL = java.util.regex.Pattern.compile("\\b(?:let me (?:think|check|look|see|find|ask|figure)"
            + "|i'?ll (?:check|look|find|ask|figure)|i need to (?:check|look|think)|(?:give me|just|one) (?:a )?(?:sec|second|moment|minute)"
            + "|hold on|hang on)\\b");

    /** A short reply from the small model that only promises an answer ("That's tricky! Let me think about this..."). */
    static boolean stalled(String text) {
        String t = text.toLowerCase(Locale.US).trim();
        if (t.isEmpty() || t.split("\\s+").length > 16) return false;
        String[] sentences = t.split("(?<=[.!?])\\s+");
        return STALL.matcher(sentences[sentences.length - 1]).find();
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
        if (m0.tool.equals("ask_big_brain")) return big(heard, m0, l, r);
        if (!r.route.startsWith("model")) r.route = m0.by.equals("memory") ? "memory" : "reflex";
        StringBuilder say = new StringBuilder();
        for (Move m : r.moves) {
            Hands.Done d = hands.run(m, heard);
            if (r.moves.size() == 1 && d.fact.startsWith("house: ") && !d.ok) {
                // HA can't find it, or can't be reached (she's away from home): Hermes has the house too
                Move b = new Move("ask_big_brain").arg("question", heard);
                b.why = d.fact;
                b.by = "fallback";
                r.moves.add(b);
                return big(heard, b, l, r);
            }
            if (!d.fact.isEmpty()) r.facts.add(m.tool + ": " + d.fact);
            if (!d.ok) r.error = d.fact;
            if (!d.say.isEmpty()) say.append(say.length() > 0 ? " " : "").append(d.say);
        }
        return speak(say.toString(), heard, l, r);
    }

    /**
     * The big brain: her filler, a "let me think" line while Hermes works, then its answer in her voice (two
     * sentences at most). Offline, or with Hermes out of reach, she says so plainly and never guesses.
     */
    private Reply big(String heard, Move m, Tts.Listener l, Reply r) {
        r.route = "big";
        BigBrain bb = BigBrain.get(ctx);
        Lines lines = Lines.get(ctx);
        String question = m.str("question") == null || m.by.equals("model") && m.str("question").length() < heard.length() / 2
                ? heard : m.str("question");
        if (!bb.online() || !bb.configured()) {
            r.big = bb.ask(question, m.why, null, null, null);       // logged, and returns at once
            r.route = "big:offline";
            r.error = r.big.error;
            return speak(lines.pick("big_offline"), heard, l, r);
        }
        String context = context(heard);
        SpeechStream s = new SpeechStream(r.thought ? MAX_SENTENCES : MAX_SENTENCES + 1);  // her "let me think" + two of its sentences
        if (!r.thought) s.add(lines.pick("big_thinking") + " ");
        // a long wait (Hermes looking something up) gets a second line, never in the middle of its answer
        java.util.concurrent.atomic.AtomicBoolean heardBack = new java.util.concurrent.atomic.AtomicBoolean();
        Object gate = new Object();
        Thread still = new Thread(() -> {
            SystemClock.sleep(STILL_AFTER_MS);
            synchronized (gate) {
                if (!heardBack.get() && !s.ended()) {
                    s.allow(1);
                    s.add(lines.pick("big_still") + " ");
                }
            }
        }, "nyx-big-still");
        still.setDaemon(true);
        still.start();
        Thread ask = new Thread(() -> {
            try {
                r.big = bb.ask(question, m.why, context, piece -> {
                    synchronized (gate) {
                        heardBack.set(true);
                        s.add(piece);
                    }
                }, s.cancelFlag());
                if (!r.big.answered()) s.add(" " + lines.pick("big_failed"));
            } finally {
                s.end();
            }
        }, "nyx-big-brain");
        ask.start();
        Tts tts = Tts.get(ctx);
        r.said = tts.ready() ? tts.speak(s, heard, l) : null;
        if (r.said == null) {
            try {
                while (s.next() != null) ;
            } catch (InterruptedException ignored) {
            }
        }
        try {
            ask.join(BigBrain.TOTAL_MS + 5000);
        } catch (InterruptedException ignored) {
        }
        r.text = s.spoken();
        if (r.big != null) {
            r.route = "big:" + r.big.route;
            r.firstTokenMs = r.big.firstTokenMs;
            if (!r.big.answered()) r.error = r.big.error;
        }
        Brain b = Brain.get();
        // the history (and the next escalation's context) keeps the answer, not her "let me think"
        String answer = r.big != null && r.big.answered() ? r.big.text : r.text;
        if (b != null) b.addHistory(heard, clip(answer, 400));
        Log.i(TAG, r.route + ": \"" + heard + "\" → \"" + r.text + "\"");
        return r;
    }

    /** What goes with a question to Hermes: the last two exchanges here, and anything she remembers about it. */
    String context(String heard) {
        StringBuilder b = new StringBuilder();
        Brain br = Brain.get();
        if (br != null) {
            for (String[] t : br.recent(2)) {
                b.append(b.length() == 0 ? "(Said to Nyx on the phone just before: " : " / ")
                        .append("\"").append(clip(t[0], 120)).append("\" - she said \"").append(clip(t[1], 160)).append("\"");
            }
            if (b.length() > 0) b.append(")");
        }
        List<String> facts = Memory.get(ctx).recall(heard, 2);
        if (!facts.isEmpty()) {
            b.append(b.length() > 0 ? " " : "").append("(Nyx remembers: ");
            for (int i = 0; i < facts.size(); i++) b.append(i > 0 ? "; " : "").append(clip(facts.get(i), 160));
            b.append(")");
        }
        return b.toString();
    }

    private static String clip(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "…";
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
        // a joke's setup and punchline can be two sentences after her "okay, here's one"
        SpeechStream s = new SpeechStream(JOKE.matcher(heard.toLowerCase(Locale.US)).find() ? MAX_SENTENCES + 1 : MAX_SENTENCES);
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
