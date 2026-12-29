package house.owl.nyx.brain;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import house.owl.nyx.Json;
import house.owl.nyx.Site;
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
    /** Answering by default, with no word from the big brain this long, she says "one sec". */
    static final long HOLD_AFTER_MS = 3000;
    static final long AGAIN_AFTER_MS = 15_000;
    private static final java.util.regex.Pattern JOKE = java.util.regex.Pattern.compile("\\b(?:joke|jokes|riddle|pun|knock knock)\\b");

    /** Asked for the news, two sentences are a headline and a half. */
    private static final java.util.regex.Pattern NEWS = java.util.regex.Pattern.compile("\\b(?:news|headlines?|briefing|brief me|rundown|report|recap|catch me up|fill me in|going on in the world)\\b");
    static final int NEWS_SENTENCES = 6;
    /** How long a "Shall I?" of hers stays open. */
    static final long ASKED_MS = 60_000;

    /** How much she may say to this: her usual two sentences, what you chose in the settings, or more for the news. */
    static int sentences(String heard, int length) {
        String t = heard.toLowerCase(Locale.US);
        if (NEWS.matcher(t).find()) return length < 0 ? 3 : NEWS_SENTENCES;
        int n = length < 0 ? 1 : length > 0 ? 5 : MAX_SENTENCES;
        return JOKE.matcher(t).find() ? Math.max(n, MAX_SENTENCES) + 1 : n;
    }

    private int sentences(String heard) {
        return sentences(heard, Site.length(ctx));
    }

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
        /** The big brain answering by default (not a question routed to it): no "let me ask my big brain", and the
         *  local model answers if it can't be reached. */
        boolean chat;
        /** She asked "Shall I?" and waits for a yes or no. */
        public boolean asks;
        public List<Move> moves = new ArrayList<>();
        public List<String> facts = new ArrayList<>();
        public Brain.Turn turn;
        public Tts.Said said;
        public BigBrain.Result big;
        /** You said yes to it. */
        boolean confirmed;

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
        List<Move> out = new ArrayList<>();
        Move m = modelMove(heard);
        BigBrain bb = BigBrain.get(ctx);
        if (bb.primary && !phoneTool(m, heard)) {
            // what a real turn does: not one of the phone's own tools, so the big brain answers
            Move b = new Move("ask_big_brain");
            b.by = "default";
            b.why = m == null ? "no local model" : "the local model said " + m.tool;
            m = b;
        }
        if (m != null) out.add(m);
        return out;
    }

    /** The local model's first move: a tool call, or "none" the moment it starts answering itself (~270 ms). */
    Move modelMove(String heard) {
        Brain b = Brain.get();
        if (b == null) return null;
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        Brain.Turn t = b.say(heard, MAX_TOKENS, piece -> {
            if (!piece.isBlank()) stop.set(true);          // she's answering herself: that's her move
        }, stop, false);
        Move m = t.toolCalls.isEmpty() ? new Move("none") : fromCall(t.toolCalls.get(0));
        m.by = "model";
        if (t.error != null && !t.error.equals("cancelled")) m.why = "error: " + t.error;
        return m;
    }

    /**
     * The phone's own tools the local model may pick, each with words the sentence must also have: a pick without them
     * (the camera for "what's the capital of France?") goes to the big brain instead. The eyes aren't here: the rules
     * catch "what do you see", and a wrong camera pick only costs a useless answer.
     */
    static final java.util.Map<String, java.util.regex.Pattern> PHONE_TOOLS = new java.util.HashMap<>();

    static {
        String[][] t = {
                {"get_time", "\\b(?:time|clock|date|day|today|o'?clock|hour)\\b"},
                {"timer", "\\b(?:timer|minutes?|seconds?|hours?|countdown)\\b"},
                {"alarm", "\\b(?:alarm|wake me|get me up)\\b"},
                {"flashlight", "\\b(?:flash ?light|torch|light)\\b"},
                {"set_volume", "\\b(?:volume|loud|louder|quiet|quieter|softer|mute|hear you|can't hear)\\b"},
                {"set_brightness", "\\b(?:bright|brighter|brightness|dim|dimmer|screen|too dark)\\b"},
                {"ha_call", "\\b(?:lights?|lamps?|fans?|switch|plug|turn|switch|dim|on|off)\\b"},
                {"ha_state", "\\b(?:lights?|lamps?|fans?|switch|plug|on|off|open|closed|temperature|humid\\w*)\\b"},
                {"weather", "\\b(?:weather|rain\\w*|snow\\w*|sunny|cloudy|wind\\w*|cold|hot|warm|umbrella|jacket|outside|forecast)\\b"},
                {"remember", "\\b(?:remember|don't forget|note that|keep in mind)\\b"},
                {"recall", "\\b(?:my|mine|i told you|remember|did i)\\b"},
        };
        for (String[] x : t) PHONE_TOOLS.put(x[0], java.util.regex.Pattern.compile(x[1]));
    }

    static boolean phoneTool(Move m, String heard) {
        java.util.regex.Pattern p = m == null ? null : PHONE_TOOLS.get(m.tool);
        return p != null && p.matcher(heard.toLowerCase(Locale.US)).find();
    }

    /** What she asked about and hasn't done yet, and the words that asked for it. */
    private List<Move> asked;
    private String askedFor;
    private long askedAt;

    /** The rules, then her memory: a question about something she was told ("how do I take my coffee?"). */
    List<Move> byRules(String heard, Memory mem) {
        String t = Rules.clean(heard);
        Move how = Rules.clockMode(t) != null ? null : Site.restyle(heard);         // "be yourself" brings her back from the clock
        if (how != null) return new ArrayList<>(List.of(how));
        List<Move> ms = Rules.parse(heard);
        if (!ms.isEmpty()) return ms;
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
        Reply r = reply(heard, l);
        if (Rules.goodNight(heard)) {                 // said good night, and now she's the clock on the nightstand
            Hands.ClockMode was = Hands.clockMode(null);
            if (was != null && was.allowed && !was.on) Hands.clockMode(true);
        }
        return r;
    }

    private Reply reply(String heard, Tts.Listener l) {
        Timers.get(ctx).quiet();                      // anything said to her stops a ringing timer, and snoozes an alarm
        Reply r = new Reply();
        Memory mem = Memory.get(ctx);
        String toAlarm = toAlarm(heard);
        if (toAlarm != null) {
            r.route = "reflex";
            Reply done = speak(toAlarm, heard, l, r);
            mem.turn(heard, done.text, done.route);
            return done;
        }
        List<Move> open = asked;
        asked = null;
        if (open != null && SystemClock.elapsedRealtime() - askedAt < ASKED_MS) {
            Boolean yes = Confirm.answer(Rules.clean(heard));
            if (yes != null) {
                Reply done;
                if (yes) {
                    r.moves = open;
                    r.confirmed = true;
                    done = act(askedFor, l, r);
                } else {
                    r.route = "reflex";
                    done = speak(Lines.get(ctx).pick("confirm_no"), heard, l, r);
                }
                mem.turn(heard, done.text, done.route);
                return done;
            }                                         // anything else is a new request, and nothing was done
        }
        r.moves = byRules(heard, mem);
        BigBrain bb = BigBrain.get(ctx);
        if (r.moves.isEmpty() && bb.primary && bb.online() && bb.configured()) {
            // the big brain answers; the local model only says whether it's one of the phone's own tools
            Move m = modelMove(heard);
            if (phoneTool(m, heard)) {
                r.moves.add(m);
                r.route = "model:" + m.tool;
            } else {
                Move b = new Move("ask_big_brain");
                b.by = "default";
                b.why = "she asks the big brain by default";
                if (m != null) r.facts.add("model: " + m.tool + (m.why.isEmpty() ? "" : " (" + m.why + ")"));
                r.moves.add(b);
                r.chat = true;
            }
        }
        if (r.moves.isEmpty()) {
            // the big brain is out of reach (or primary is off): the local model answers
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

    /** "Stop", "I'm up" or "snooze" to an alarm that just rang: done, and what she says. Null: it's about something else. */
    private String toAlarm(String heard) {
        Timers t = Timers.get(ctx);
        if (t.timerAnswered() && t.snoozing() == null) {
            AlarmTimes.Word d = AlarmTimes.toTimer(Rules.clean(heard));
            if (d == AlarmTimes.Word.STOP || d == AlarmTimes.Word.UP) return Lines.get(ctx).pick("timer_stop");
        }
        AlarmTimes.Word w = t.snoozing() == null ? null : AlarmTimes.word(Rules.clean(heard));
        if (w == null || w == AlarmTimes.Word.STOP && !t.answering()) return null;
        if (w == AlarmTimes.Word.SNOOZE) {
            Integer secs = Rules.duration(Rules.clean(heard).replaceAll("\\b(?:more|another)\\s+", ""));
            // "a few more minutes" is the usual nine
            if (secs != null && secs >= 60 && secs <= 3 * 3600 && !heard.toLowerCase(Locale.US).contains("few")) t.snoozeFor(secs);
            return Lines.get(ctx).pick("alarm_snooze", "when", Say.when(Hands.local(t.snoozing().at)));
        }
        t.endSnooze();
        return Lines.get(ctx).pick(w == AlarmTimes.Word.UP ? "alarm_up" : "alarm_stop");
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
        if (Site.careful(ctx) && !r.confirmed) for (Move m : r.moves) {
            String q = hands.ask(m, heard);
            if (q == null) continue;
            asked = r.moves;
            askedFor = heard;
            askedAt = SystemClock.elapsedRealtime();
            r.asks = true;
            r.facts.add("asked first: " + m.tool);
            return speak(q, heard, l, r);
        }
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
        if (r.chat) return chat(heard, m, l, r);
        if (!bb.online() || !bb.configured()) {
            r.big = bb.ask(question, m.why, null, null, null);       // logged, and returns at once
            r.route = "big:offline";
            r.error = r.big.error;
            return speak(lines.pick("big_offline"), heard, l, r);
        }
        String context = context(heard);
        SpeechStream s = new SpeechStream(sentences(heard) + (r.thought ? 0 : 1));  // her "let me think", then its answer
        s.check = x -> Site.tidy(ctx, x);
        if (!r.thought) s.add(lines.pick("big_thinking") + " ");
        // a long wait (Hermes looking something up) gets a second line, never in the middle of its answer
        java.util.concurrent.atomic.AtomicBoolean heardBack = new java.util.concurrent.atomic.AtomicBoolean();
        Object gate = new Object();
        waiting(s, gate, heardBack, "big_still", STILL_AFTER_MS);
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

    /**
     * The big brain answering by default: her usual filler, Hermes's answer streamed (two sentences), a "one sec"
     * line if it's slow, and the local model's own answer if Hermes can't be reached or says nothing.
     */
    private Reply chat(String heard, Move m, Tts.Listener l, Reply r) {
        BigBrain bb = BigBrain.get(ctx);
        Lines lines = Lines.get(ctx);
        String context = context(heard);
        SpeechStream s = new SpeechStream(sentences(heard));
        s.check = x -> Site.tidy(ctx, x);
        java.util.concurrent.atomic.AtomicBoolean heardBack = new java.util.concurrent.atomic.AtomicBoolean();
        Object gate = new Object();
        waiting(s, gate, heardBack, "chat_hold", HOLD_AFTER_MS);
        Thread ask = new Thread(() -> {
            try {
                r.big = bb.ask(heard, m.why, context, piece -> {
                    synchronized (gate) {
                        heardBack.set(true);
                        s.add(piece);
                    }
                }, s.cancelFlag());
                if (!r.big.answered() && !s.cancelFlag().get()) {
                    // Hermes is out of reach: the local model answers instead
                    synchronized (gate) {
                        heardBack.set(true);
                    }
                    Brain b = Brain.get();
                    java.util.concurrent.atomic.AtomicBoolean spoke = new java.util.concurrent.atomic.AtomicBoolean();
                    if (b != null) {
                        r.turn = b.say(heard, MAX_TOKENS, piece -> {
                            if (!piece.isBlank()) spoke.set(true);
                            s.add(piece);
                        }, s.cancelFlag(), false);
                        r.facts.add("big brain unanswered (" + r.big.error + "): the local model answered");
                    }
                    if (!spoke.get()) s.add(lines.pick("big_failed"));
                }
            } finally {
                s.end();
            }
        }, "nyx-chat");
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
            ask.join(BigBrain.TOTAL_MS + 15000);
        } catch (InterruptedException ignored) {
        }
        r.text = s.spoken();
        if (r.big != null) {
            r.route = r.big.answered() ? "chat:" + r.big.route : "chat:local";
            r.firstTokenMs = r.big.answered() ? r.big.firstTokenMs : r.turn != null ? r.turn.firstTokenMs : -1;
            if (!r.big.answered() && r.text.isEmpty()) r.error = r.big.error;
        }
        Brain b = Brain.get();
        String answer = r.big != null && r.big.answered() ? r.big.text : r.text;
        if (b != null) b.addHistory(heard, clip(answer, 400));
        Log.i(TAG, r.route + ": \"" + heard + "\" → \"" + r.text + "\"");
        return r;
    }

    /** While Hermes looks something up she says so once, and again every fifteen seconds: silence sounds like a fault. */
    private void waiting(SpeechStream s, Object gate, java.util.concurrent.atomic.AtomicBoolean heardBack, String first, long after) {
        Thread t = new Thread(() -> {
            String pool = first;
            long wait = after;
            while (true) {
                SystemClock.sleep(wait);
                synchronized (gate) {
                    if (heardBack.get() || s.ended()) return;
                    s.allow(1);
                    s.add(Lines.get(ctx).pick(pool) + " ");
                }
                pool = "big_still";
                wait = AGAIN_AFTER_MS;
            }
        }, "nyx-waiting");
        t.setDaemon(true);
        t.start();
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
        SpeechStream s = new SpeechStream(sentences(heard));
        s.check = x -> Site.tidy(ctx, x);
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
