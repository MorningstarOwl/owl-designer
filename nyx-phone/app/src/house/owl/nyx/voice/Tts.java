package house.owl.nyx.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Her voice: Kokoro v1.0 (fp32, sherpa-onnx), the user's pick (docs/bakeoff.md, "Nyx's voice"): Heart + Xiaoyi
 * 50/50 (sid 5 in our voices.bin), length scale 0.982, and the 24 kHz output played at 25,920 Hz, which raises it
 * 1.3 semitones and makes the pace 1.10×.
 *
 * Text goes through TextNorm (numbers into words, every word checked against the dictionary: sherpa-onnx 2.x
 * skips unknown words silently), then sentence by sentence through Kokoro on one thread while an AudioTrack plays
 * on another, so she starts talking after the first sentence is made. Playback is USAGE_VOICE_COMMUNICATION on the
 * loudspeaker, so the echo canceller has her voice as its reference (M6).
 *
 * Fillers (the user said yes, 2026-12-10): Kokoro needs ~0.45 s per sentence plus ~0.7 s per second of speech, so
 * a reply whose first sentence is long would start 1-2 s late. She covers that with a short "Mm," (a question) or
 * "Okay," (a request), made once at load and played the moment speak() starts, while Kokoro works on the reply.
 * Not when the reply is short (it'd come almost as fast) or already starts with one ("Sure!", "Okay, ...").
 *
 * Acks (the user asked, 2026-12-10): after "Hey Nyx" with nothing more said, she answers with one of ACKS ("Hi?",
 * "Sup?"..., one word each), also made once at load, never the same one twice running (Conductor decides when).
 *
 * Models in files/models/tts/kokoro/ (native/fetch.sh models): model.fp32.onnx, voices.bin, tokens.txt,
 * lexicon-us-en.txt, lexicon-nyx.txt (tools/grow-lexicon.py). Words the guard had to rewrite go to
 * files/tts-misses.txt, to grow the dictionary.
 */
public final class Tts {
    public static final String TAG = "NyxTts";
    static final String DIR = "models/tts/kokoro";
    static final int SID = 5;
    public static final int PLAY_RATE = 25_920;
    // fp32 on 5 threads: 25-35% faster than the int8 model (which doesn't scale past 1 thread) on the 8 Gen 2
    private volatile int threads = 5;
    private volatile String provider = "cpu", modelFile = "model.fp32.onnx";
    static final float LENGTH_SCALE = 0.982f;
    /** A filler goes first when the reply's first sentence has at least this many words (~1 s or more to make). */
    static final int FILLER_MIN_WORDS = 4;
    /** Silence after a filler, so "Mm," and the reply aren't run together. */
    static final int FILLER_GAP_MS = 120;
    static final String[][] FILLERS = {{"mm", "Mm."}, {"okay", "Okay."}};
    /** What she says when you've called her and wait: "I'm listening". */
    public static final String[] ACKS = {"Hi?", "Huh?", "Yes.", "Sup?", "Here.", "Yeah?"};   // one word each: the user's pick (a flat "Yes." after Mhm?, Uh-hmm?, Uh-huh.)
    /** The only ones when she is the executive officer: "Yes." and "Here." */
    private static final int[] FORMAL_ACKS = {2, 4};
    /** Replies that already open with one of these need no filler. */
    static final Set<String> OPENERS = new HashSet<>(java.util.Arrays.asList("mm", "mmm", "hmm", "mhm", "ok", "okay",
            "sure", "yes", "yeah", "yep", "no", "nope", "oh", "ooh", "oops", "alright", "right", "well", "hey", "hi",
            "hello", "um", "uh", "ah", "aw", "aww", "got", "done", "absolutely", "of", "good", "morning", "night", "thanks"));
    private static final Set<String> QUESTION_WORDS = new HashSet<>(java.util.Arrays.asList("what", "what's", "whats",
            "who", "who's", "whose", "when", "where", "where's", "why", "how", "how's", "which", "is", "are", "am",
            "was", "were", "do", "does", "did", "can", "could", "will", "would", "should", "shall", "have", "has",
            "tell", "any", "anything", "remind"));

    public interface Listener {
        /** Her first sound is playing (ms since speak() was called). */
        default void onStart(long ms) {
        }

        /** A chunk of the reply starts playing now (its normalized text). */
        default void onChunk(String text) {
        }

        /** What can be heard of her changed (her face follows it). Called between writes to the speaker: be quick. */
        default void onVoice(Sounding.Now now) {
        }

        /** She's done (or was stopped). */
        default void onDone(boolean stopped) {
        }
    }

    /** A voice made elsewhere (Site.far), in place of the phone's own while it can be had. */
    public interface Far {
        /** It is chosen and in reach, as far as anyone knows. Quick: asked before every utterance. */
        boolean on();

        /** Has `text` (normalized) made, handing it over at PLAY_RATE as it comes. False: stopped. An exception: it failed. */
        boolean say(String text, java.util.function.Consumer<float[]> to, java.util.function.BooleanSupplier stop) throws java.io.IOException;

        /** One of her short words ("Mm.", "Yes.") in that voice, trimmed; null while there is none. */
        float[] word(String text);
    }

    private volatile Far far;

    /** Another voice speaks for her now, so she can do without her own. */
    public boolean far() {
        Far f = far;
        return f != null && f.on();
    }

    /** One utterance's facts, for the turn log. */
    public static final class Said {
        public volatile long firstChunkMs = -1, firstSoundMs = -1, firstWordMs = -1, totalSynthMs, audioMs;
        public volatile int chunks, misses;
        public volatile boolean stopped;
        public volatile String text = "", spoken = "", filler = "";
        /** The chunk just handed to Kokoro, as written (for her caption), or null to show the spoken form. */
        volatile String shown;

        public String json() {
            return String.format(Locale.US, "{\"first_chunk_ms\":%d,\"first_sound_ms\":%d,\"first_word_ms\":%d,"
                            + "\"filler\":%s,\"synth_ms\":%d,\"audio_ms\":%d,\"rtf\":%.3f,\"chunks\":%d,\"misses\":%d,"
                            + "\"stopped\":%b,\"spoken\":%s}",
                    firstChunkMs, firstSoundMs, firstWordMs, filler.isEmpty() ? "null" : house.owl.nyx.Json.str(filler),
                    totalSynthMs, audioMs, audioMs > 0 ? totalSynthMs / (double) audioMs : 0,
                    chunks, misses, stopped, house.owl.nyx.Json.str(spoken));
        }
    }

    private static volatile Tts instance;

    private final Context ctx;
    private final File dir;
    private volatile OfflineTts tts;
    private volatile Set<String> words = new HashSet<>();
    private volatile String state = "off", error = "";
    private volatile long loadMs, pssBeforeKb, pssAfterKb;
    private volatile int sampleRate = 24_000;
    private volatile long utterances, totalMisses;
    private volatile Said last;
    /** The last utterance as played (for `tts save`: pitch and length checks). */
    private final java.io.ByteArrayOutputStream lastPcm = new java.io.ByteArrayOutputStream();
    private final Object speakLock = new Object();
    private volatile AtomicBoolean stopFlag = new AtomicBoolean();
    private volatile boolean speaking;
    /**
     * A stop asked for by a barge-in: every utterance until the next turn's clearStop() ends at once. A turn can
     * play more than once (the local model picks a tool, then she says how it went), and it may not have started
     * when the stop comes (she was still thinking).
     */
    private volatile boolean stopPending;
    /** When she last went quiet because of a stop (elapsedRealtime ms): barge-in's detection → silence. */
    public volatile long stoppedAtMs;
    private float gain = 1.0f;
    private volatile boolean fillersOn = true;
    /** name → PCM at PLAY_RATE, edge silence trimmed, FILLER_GAP_MS of silence after. */
    private volatile java.util.Map<String, float[]> fillers = new java.util.HashMap<>();
    private volatile float[][] acks = new float[0][];
    private int lastAck = -1, lastAck2 = -1;
    private final java.util.Random random = new java.util.Random();

    private Tts(Context c) {
        ctx = c.getApplicationContext();
        dir = new File(house.owl.nyx.Site.files(ctx), DIR);
        far = house.owl.nyx.Site.far(ctx);
    }

    public static synchronized Tts get(Context c) {
        if (instance == null) instance = new Tts(c);
        return instance;
    }

    public static Tts get() {
        return instance;
    }

    public synchronized void load() {
        if (state.equals("ready") || state.equals("loading")) return;
        state = "loading";
        new Thread(this::doLoad, "nyx-tts-load").start();
    }

    private void doLoad() {
        File model = new File(dir, modelFile), voices = new File(dir, "voices.bin"),
                tokens = new File(dir, "tokens.txt"), lex = new File(dir, "lexicon-us-en.txt"),
                lexNyx = new File(dir, "lexicon-nyx.txt");
        for (File f : new File[]{model, voices, tokens, lex}) {
            if (!f.isFile()) {
                error = "no " + f.getName() + " in files/" + DIR;
                state = "missing";
                Log.w(TAG, error);
                return;
            }
        }
        long t0 = SystemClock.elapsedRealtime();
        pssBeforeKb = Debug.getPss();
        try {
            Set<String> w = new HashSet<>(260_000);
            readWords(lex, w);
            String lexicons = lex.getPath();
            if (lexNyx.isFile()) {
                readWords(lexNyx, w);
                lexicons += "," + lexNyx.getPath();
            }
            File own = new File(ctx.getCacheDir(), "lexicon-sounds.txt");         // ours, made from the app itself
            try {
                java.nio.file.Files.write(own.toPath(), Sounds.lexicon(), StandardCharsets.UTF_8);
                lexicons += "," + own.getPath();
                w.addAll(Sounds.words());
            } catch (java.io.IOException e) {
                Log.w(TAG, "without our own sounds", e);
            }
            OfflineTtsKokoroModelConfig k = OfflineTtsKokoroModelConfig.builder().setModel(model.getPath())
                    .setVoices(voices.getPath()).setTokens(tokens.getPath()).setLexicon(lexicons).setLang("en")
                    .setLengthScale(LENGTH_SCALE).build();
            OfflineTtsModelConfig m = OfflineTtsModelConfig.builder().setKokoro(k).setNumThreads(threads)
                    .setDebug(false).setProvider(provider).build();
            OfflineTts t = new OfflineTts(OfflineTtsConfig.builder().setModel(m).build());
            sampleRate = t.getSampleRate();
            t.generate("Hi.", SID, 1.0f);                    // ONNX Runtime's first-run cost, paid now
            words = w;
            tts = t;
            loadMs = SystemClock.elapsedRealtime() - t0;
            pssAfterKb = Debug.getPss();
            state = "ready";
            error = "";
            Log.i(TAG, "Kokoro ready in " + loadMs + " ms (" + w.size() + " words, " + sampleRate + " Hz), +"
                    + (pssAfterKb - pssBeforeKb) / 1024 + " MB PSS");
            // her fillers and acks, made once now that she can talk (each takes the voice for ~0.5 s)
            long c0 = SystemClock.elapsedRealtime();
            java.util.Map<String, float[]> f = new java.util.HashMap<>();
            for (String[] fl : FILLERS) f.put(fl[0], trimmed(make(t, fl[1]), FILLER_GAP_MS));
            fillers = f;
            float[][] a = new float[ACKS.length][];
            for (int i = 0; i < ACKS.length; i++) a[i] = trimmed(make(t, ACKS[i]), 0);
            acks = a;
            Log.i(TAG, "fillers and acks made in " + (SystemClock.elapsedRealtime() - c0) + " ms");
        } catch (Throwable e) {
            error = String.valueOf(e);
            state = "error";
            Log.e(TAG, "Kokoro didn't load", e);
        }
    }

    private float[] make(OfflineTts t, String text) {
        synchronized (this) {
            if (tts != t) throw new IllegalStateException("reloaded meanwhile");
            return t.generate(text, SID, 1.0f).getSamples();
        }
    }

    /** Cuts the silence Kokoro leaves around a phrase, then adds gapMs of silence. */
    public static float[] trimmed(float[] pcm, int gapMs) {
        float th = 0.01f;
        int a = 0, b = pcm.length;
        while (a < b && Math.abs(pcm[a]) < th) a++;
        while (b > a && Math.abs(pcm[b - 1]) < th) b--;
        a = Math.max(0, a - PLAY_RATE / 200);                 // keep 5 ms before the onset
        b = Math.min(pcm.length, b + PLAY_RATE / 50);         // and 20 ms of the tail
        float[] out = new float[b - a + PLAY_RATE * gapMs / 1000];
        System.arraycopy(pcm, a, out, 0, b - a);
        return out;
    }

    /**
     * Which filler goes before `reply` (null for none): none if they're off, the reply's first sentence is short,
     * or it opens with one already. "Mm," when what she heard was a question (or isn't known), "Okay," for a request.
     */
    String fillerFor(String heard, List<String> chunks) {
        if (!fillersOn || !far() && fillers.isEmpty() || (chunks != null && chunks.isEmpty())) return null;
        if (chunks != null) {      // a reply known up front: none if it comes quickly anyway or opens with one
            String[] first = chunks.get(0).trim().split("\\s+");
            if (first.length < FILLER_MIN_WORDS) return null;
            if (OPENERS.contains(bare(first[0]))) return null;
        }
        String mm = house.owl.nyx.Site.careful(ctx) ? null : "mm";        // the executive officer doesn't hum
        if (heard == null || heard.isBlank()) return mm;
        String h = heard.trim();
        String w0 = bare(h.split("\\s+")[0]);
        if (w0.equals("hey") || w0.equals("nyx")) {          // "Hey Nyx, what's..."
            String[] ws = h.split("\\s+");
            for (String w : ws) if (!bare(w).equals("hey") && !bare(w).equals("nyx")) { w0 = bare(w); break; }
        }
        return h.endsWith("?") || QUESTION_WORDS.contains(w0) ? mm : "okay";
    }

    private static String bare(String w) {
        return w.toLowerCase(Locale.US).replaceAll("[^a-z']", "");
    }

    private static void readWords(File f, Set<String> out) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                if (sp > 0) out.add(line.substring(0, sp).toLowerCase(Locale.US));
            }
        }
    }

    public boolean ready() {
        return tts != null;
    }

    public boolean speaking() {
        return speaking;
    }

    /** Stops what she's saying now (barge-in, or a new turn). */
    public void stop() {
        stopFlag.set(true);
    }

    /** As stop(), and anything more she'd say this turn (she may still be thinking) stops before a sound. */
    public void stopAll() {
        stopPending = true;
        stopFlag.set(true);
    }

    /** A new turn: she may speak again after a stopAll(). */
    public void clearStop() {
        stopPending = false;
    }

    /** Text as Kokoro will get it: normalized and guarded. */
    public String prepare(String text, Said said) {
        String norm = TextNorm.normalize(text);
        Set<String> missed = new java.util.LinkedHashSet<>();
        String out = TextNorm.guard(norm, words, missed::add);
        if (!missed.isEmpty()) {
            if (said != null) said.misses = missed.size();
            totalMisses += missed.size();
            logMisses(missed, text);
        }
        return out;
    }

    private synchronized void logMisses(Set<String> missed, String text) {
        Log.w(TAG, "not in the dictionary: " + missed);
        try (FileWriter w = new FileWriter(new File(ctx.getFilesDir(), "tts-misses.txt"), StandardCharsets.UTF_8, true)) {
            w.write(String.join(" ", missed) + "\t" + text.replace('\n', ' ') + "\n");
        } catch (Exception ignored) {
        }
    }

    /**
     * Says `text`, blocking until she's done or stopped (call it off the main and capture threads). Returns what
     * happened, or null if her voice isn't loaded.
     */
    public Said speak(String text, Listener l) {
        return speak(text, null, l);
    }

    /** As speak(text, l); `heard` is what she's answering (it picks the filler: "Mm," or "Okay,"), or null. */
    public Said speak(String text, String heard, Listener l) {
        boolean f = far();
        if (tts == null && !f) return null;
        Said said = new Said();
        said.text = text;
        String prepared = f ? TextNorm.normalize(text) : prepare(text, said);
        said.spoken = prepared;
        List<String> chunks = TextNorm.sentences(prepared);
        if (chunks.isEmpty()) return said;
        return play(f, said, written(said, text, chunks), fillerFor(heard, chunks), null, l);
    }

    /** As speak(text, l) with no filler: an announcement (a timer going off), not an answer. */
    public Said speakPlain(String text, Listener l) {
        boolean f = far();
        if (tts == null && !f) return null;
        Said said = new Said();
        said.text = text;
        String prepared = f ? TextNorm.normalize(text) : prepare(text, said);
        said.spoken = prepared;
        List<String> chunks = TextNorm.sentences(prepared);
        if (chunks.isEmpty()) return said;
        return play(f, said, written(said, text, chunks), null, null, l);
    }

    /**
     * Says a reply while it is being written (Phase 4): chunks come from `s` as the brain streams them. The
     * filler, if any, is chosen from what she heard alone and plays at once, covering the brain's first words
     * too. A stop() stops the stream as well. Null if her voice isn't loaded.
     */
    public Said speak(SpeechStream s, String heard, Listener l) {
        boolean f = far();
        if (tts == null && !f) {
            s.cancel();
            return null;
        }
        Said said = new Said();
        String filler = fillerFor(heard, null);
        return play(f, said, new Chunks() {
            @Override
            public String next() throws InterruptedException {
                return as(s.next());
            }

            @Override
            public String ready() {
                return as(s.ready());
            }

            private String as(String c) {
                if (c == null) return null;
                boolean opens = said.text.isEmpty();
                said.text = opens ? c : said.text + " " + c;
                if (said.filler != null && !said.filler.isEmpty() && said.chunks == 0 && (opens || !f)) c = dropOpener(c, said.filler);
                said.shown = c.trim();
                String p = f ? TextNorm.normalize(c) : prepare(c, said);
                said.spoken = said.spoken.isEmpty() ? p : said.spoken + " " + p;
                return p;
            }
        }, filler, s, l);
    }

    /** "Okay, sure thing" after her "Okay." filler: the reply's own "Okay," comes off. */
    static String dropOpener(String chunk, String filler) {
        String[] w = chunk.trim().split("\\s+", 2);
        if (w.length == 2 && bare(w[0]).startsWith(filler.equals("mm") ? "m" : filler) && OPENERS.contains(bare(w[0])))
            return Character.toUpperCase(w[1].charAt(0)) + w[1].substring(1);
        return chunk;
    }

    /**
     * The spoken chunks in order, each with its written sentence for the caption when the written text splits into
     * as many sentences ("7:50 AM." on screen, "seven fifty a m" to Kokoro); otherwise the spoken form shows.
     */
    private static Chunks written(Said said, String text, List<String> chunks) {
        List<String> raw = TextNorm.sentences(text.trim());
        boolean same = raw.size() == chunks.size();
        java.util.Iterator<String> it = chunks.iterator(), rit = raw.iterator();
        return new Chunks() {
            @Override
            public String next() {
                return ready();
            }

            @Override
            public String ready() {
                if (!it.hasNext()) return null;
                String c = it.next();
                said.shown = same ? rit.next().trim() : null;
                return c;
            }
        };
    }

    interface Chunks {
        /** The next chunk, normalized, or null at the end. */
        String next() throws InterruptedException;

        /** The next one if there is no wait for it, else null. */
        String ready();
    }

    /** The other voice gets sentences together up to about here: each request costs it a moment, and it flows better. */
    private static final int TOGETHER = 130;

    /** How long the phone's own voice may take to load when the other one fails in the middle of something. */
    private static final int OWN_MS = 8_000;

    /** A sentence in the phone's own voice; null when it hasn't one, or was stopped before it had. */
    private float[] own(String c, boolean raw, AtomicBoolean stop) {
        for (long t0 = SystemClock.elapsedRealtime(); tts == null; SystemClock.sleep(30)) {
            if (stop.get() || SystemClock.elapsedRealtime() - t0 > OWN_MS || !"loading".equals(state)) return null;
        }
        String s = raw ? TextNorm.guard(c, words, w -> {
        }) : c;
        synchronized (this) {
            OfflineTts t = tts;
            return t == null ? null : t.generate(s, SID, 1.0f).getSamples();
        }
    }

    private Said play(boolean elsewhere, Said said, Chunks chunks, String filler, SpeechStream stream, Listener l) {
        synchronized (speakLock) {
            AtomicBoolean stop = new AtomicBoolean();
            stopFlag = stop;
            if (stopPending) stop.set(true);
            long t0 = SystemClock.elapsedRealtime();
            speaking = true;
            synchronized (lastPcm) {
                lastPcm.reset();
            }
            BlockingQueue<float[]> q = new ArrayBlockingQueue<>(64);
            java.util.Queue<String> texts = new java.util.concurrent.ConcurrentLinkedQueue<>();
            float[] end = new float[0];
            Far f = far;
            float[] fpcm = filler == null ? null : elsewhere ? f.word(filler.equals("mm") ? "Mm." : "Okay.") : fillers.get(filler);
            if (fpcm != null) said.filler = filler;     // before the first chunk is made: dropOpener reads it
            Thread synth = new Thread(() -> {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
                try {
                    boolean out = elsewhere;             // until it fails: then the phone's own voice says the rest
                    String kept = null, keptShown = null;    // one that didn't go with the last ones any more
                    while (!stop.get()) {
                        String c = kept;
                        if (c != null) said.shown = keptShown;
                        else c = chunks.next();
                        kept = null;
                        if (c == null) break;
                        if (c.isBlank()) continue;
                        String shows = said.shown;
                        for (String more; out && c.length() < TOGETHER && (more = chunks.ready()) != null; ) {
                            if (more.isBlank()) continue;
                            if (c.length() + more.length() > TOGETHER) {
                                kept = more;
                                keptShown = said.shown;
                                break;
                            }
                            shows = shows == null || said.shown == null ? null : shows + " " + said.shown;
                            c += " " + more;
                        }
                        said.shown = shows;
                        long s0 = SystemClock.elapsedRealtime();
                        if (out) {
                            String shown = said.shown, whole = c;
                            said.shown = null;
                            boolean[] any = {false};
                            try {
                                if (!f.say(whole, pcm -> {
                                    if (!any[0]) {
                                        any[0] = true;
                                        said.chunks++;
                                        if (said.firstChunkMs < 0) said.firstChunkMs = SystemClock.elapsedRealtime() - t0;
                                        texts.add(shown != null && !shown.isEmpty() ? shown : whole);
                                    } else texts.add("");            // more of the same sentence
                                    said.audioMs += pcm.length * 1000L / PLAY_RATE;
                                    try {
                                        q.put(pcm);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                    }
                                }, () -> stop.get() || Thread.currentThread().isInterrupted())) break;
                                said.totalSynthMs += SystemClock.elapsedRealtime() - s0;
                                continue;
                            } catch (java.io.IOException e) {
                                Log.w(TAG, "the other voice failed, so her own: " + e.getMessage());
                                out = false;
                                said.shown = shown;                  // the whole sentence again, also when half of it was heard
                            }
                        }
                        float[] pcm = own(c, elsewhere, stop);
                        if (pcm == null) break;
                        long ms = SystemClock.elapsedRealtime() - s0;
                        said.totalSynthMs += ms;
                        said.chunks++;
                        if (said.firstChunkMs < 0) said.firstChunkMs = SystemClock.elapsedRealtime() - t0;
                        said.audioMs += pcm.length * 1000L / PLAY_RATE;          // as she's heard, sped up
                        Log.i(TAG, String.format(Locale.US, "%d words in %d ms → %.2f s: %s", c.split(" ").length, ms,
                                pcm.length / (double) PLAY_RATE, c));
                        String shown = said.shown;
                        said.shown = null;
                        texts.add(shown != null && !shown.isEmpty() ? shown : c);
                        q.put(pcm);
                    }
                } catch (InterruptedException ignored) {
                } catch (Throwable e) {
                    Log.e(TAG, "synthesis failed", e);
                } finally {
                    try {
                        q.put(end);
                    } catch (InterruptedException ignored) {
                    }
                }
            }, "nyx-tts-synth");
            synth.start();
            AudioTrack track = track();
            track.play();              // started now, while Kokoro works: play() itself takes ~100+ ms
            long written = 0;
            boolean started = false;
            Ear ear = new Ear(track, l);
            if (fpcm != null) {
                started = true;
                said.firstSoundMs = SystemClock.elapsedRealtime() - t0;
                if (l != null) l.onStart(said.firstSoundMs);
                // blocks while it plays (the buffer holds 0.2 s); Kokoro is already making the reply meanwhile
                ear.heard.add(fpcm, filler.equals("mm") ? Sounding.Now.HUM : Sounding.Now.ASIDE);
                written += writeClip(track, fpcm, stop, ear);
            }
            try {
                while (true) {
                    // polled, not take(): a stop mustn't wait for Kokoro to finish the chunk it's making (a second
                    // or two); that chunk's thread finishes on its own, and nothing reads what it makes
                    float[] pcm = q.poll(20, TimeUnit.MILLISECONDS);
                    if (stop.get() || pcm == end) break;
                    if (pcm == null) {
                        ear.look(true);
                        continue;
                    }
                    String said1 = texts.poll();
                    if (l != null && said1 != null && !said1.isEmpty()) l.onChunk(said1);
                    synchronized (lastPcm) {
                        for (float v : pcm) {
                            int x = Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                            lastPcm.write(x & 0xff);
                            lastPcm.write((x >> 8) & 0xff);
                        }
                    }
                    ear.heard.add(pcm, Sounding.Now.TALKING);
                    if (gain != 1f) for (int i = 0; i < pcm.length; i++) pcm[i] *= gain;
                    if (said.firstWordMs < 0) said.firstWordMs = SystemClock.elapsedRealtime() - t0;
                    if (!started) {
                        started = true;
                        said.firstSoundMs = said.firstWordMs;
                        if (l != null) l.onStart(said.firstSoundMs);
                    }
                    for (int off = 0; off < pcm.length && !stop.get(); ) {
                        int n = track.write(pcm, off, Math.min(2048, pcm.length - off), AudioTrack.WRITE_BLOCKING);
                        if (n <= 0) break;
                        off += n;
                        written += n;
                        ear.look(true);
                    }
                }
                if (!stop.get() && started) {
                    // let the buffer play out: wait until the head reaches what we wrote
                    long deadline = SystemClock.elapsedRealtime() + 2000 + said.audioMs;
                    while (!stop.get() && track.getPlaybackHeadPosition() < written - 64
                            && SystemClock.elapsedRealtime() < deadline) {
                        ear.look(false);
                        SystemClock.sleep(20);
                    }
                }
            } catch (InterruptedException ignored) {
            } finally {
                said.stopped = stop.get();
                if (said.stopped) synth.interrupt();
                if (said.stopped) stoppedAtMs = SystemClock.elapsedRealtime();
                if (stream != null) stream.cancel();
                track.pause();
                track.flush();
                track.release();
                speaking = false;
                sounding = null;
                utterances++;
                last = said;
                if (l != null) l.onDone(said.stopped);
            }
            return said;
        }
    }

    /** Tells her face what can be heard of her as she speaks, whenever that changes. */
    private static volatile Sounding sounding;

    /** How loud she is right now, 0..1, or -1 when she isn't speaking. */
    public static float loudness() {
        Sounding s = sounding;
        return s == null ? -1 : s.loud(SystemClock.elapsedRealtime());
    }

    private static final class Ear {
        final Sounding heard = new Sounding(PLAY_RATE);
        private final AudioTrack track;
        private final Listener l;
        private Sounding.Now told = Sounding.Now.WAITING;

        Ear(AudioTrack track, Listener l) {
            this.track = track;
            this.l = l;
            sounding = heard;
        }

        void look(boolean more) {
            if (l == null) return;
            Sounding.Now n = heard.at(track.getPlaybackHeadPosition(), SystemClock.elapsedRealtime(), more);
            if (n == told) return;
            told = n;
            l.onVoice(n);
        }
    }

    /** Writes a pre-made clip (copied, with the gain) to the track, keeping it for `tts save`; returns samples written. */
    private long writeClip(AudioTrack track, float[] clip, AtomicBoolean stop, Ear ear) {
        float[] g = clip.clone();
        synchronized (lastPcm) {
            for (float v : g) {
                int x = Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                lastPcm.write(x & 0xff);
                lastPcm.write((x >> 8) & 0xff);
            }
        }
        if (gain != 1f) for (int i = 0; i < g.length; i++) g[i] *= gain;
        long written = 0;
        for (int off = 0; off < g.length && !stop.get(); ) {
            int n = track.write(g, off, Math.min(2048, g.length - off), AudioTrack.WRITE_BLOCKING);
            if (n <= 0) break;
            off += n;
            written += n;
            ear.look(true);
        }
        return written;
    }

    /**
     * Says one of her acks ("Hm?", "What's up?"...): never the one she said last or the one before. Blocks until it
     * has played out. Null if they aren't made yet.
     */
    public Said ack(Listener l) {
        float[][] a = acks;
        if (far()) {                                         // in the voice she has now, those of them that are made
            Far f = far;
            a = new float[ACKS.length][];
            int have = 0;
            for (int i = 0; i < a.length; i++) if ((a[i] = f.word(ACKS[i])) != null) have++;
            if (have < 3 || a[FORMAL_ACKS[0]] == null || a[FORMAL_ACKS[1]] == null) return null;
        }
        if (a.length == 0) return null;
        synchronized (speakLock) {
            int i;
            if (house.owl.nyx.Site.careful(ctx) && a.length == ACKS.length) i = FORMAL_ACKS[random.nextInt(FORMAL_ACKS.length)];
            else do i = random.nextInt(a.length); while (a[i] == null || a.length > 2 && (i == lastAck || i == lastAck2));
            lastAck2 = lastAck;
            lastAck = i;
            AtomicBoolean stop = new AtomicBoolean();
            stopFlag = stop;
            if (stopPending) stop.set(true);
            Said said = new Said();
            said.text = said.spoken = ACKS[i];
            said.filler = "ack";
            long t0 = SystemClock.elapsedRealtime();
            speaking = true;
            synchronized (lastPcm) {
                lastPcm.reset();
            }
            AudioTrack track = track();
            try {
                track.play();
                said.firstSoundMs = said.firstWordMs = SystemClock.elapsedRealtime() - t0;
                if (l != null) l.onStart(said.firstSoundMs);
                Ear ear = new Ear(track, l);
                ear.heard.add(a[i], Sounding.Now.TALKING);
                long written = writeClip(track, a[i], stop, ear);
                said.audioMs = written * 1000L / PLAY_RATE;
                long deadline = SystemClock.elapsedRealtime() + 1000 + said.audioMs;
                while (!stop.get() && track.getPlaybackHeadPosition() < written - 64
                        && SystemClock.elapsedRealtime() < deadline) {
                    ear.look(false);
                    SystemClock.sleep(10);
                }
            } finally {
                said.stopped = stop.get();
                if (said.stopped) stoppedAtMs = SystemClock.elapsedRealtime();
                track.pause();
                track.flush();
                track.release();
                speaking = false;
                sounding = null;
                utterances++;
                last = said;
                if (l != null) l.onDone(said.stopped);
            }
            return said;
        }
    }

    /**
     * On a phone someone carries (nyx-personal) she plays as an assistant does: at its volume, through the headset or
     * the car if there is one. The bedroom phone leaves this off: loudspeaker, on the echo canceller's path.
     */
    public static volatile boolean carried;

    private AudioTrack track() {
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(carried
                        ? AudioAttributes.USAGE_ASSISTANT : AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(PLAY_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
        int min = AudioTrack.getMinBufferSize(PLAY_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        AudioTrack t = new AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setBufferSizeInBytes(Math.max(min, PLAY_RATE * 4 / 5)).setTransferMode(AudioTrack.MODE_STREAM).build();
        if (carried) return t;
        // voice-communication audio goes to the earpiece unless told otherwise
        AudioManager am = ctx.getSystemService(AudioManager.class);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                t.setPreferredDevice(d);
                break;
            }
        }
        return t;
    }

    /** Gives her voice's memory back (nyx-personal, when she has been quiet a while); load() brings it back. */
    public void unload() {
        synchronized (speakLock) {
            synchronized (this) {
                if (!state.equals("ready")) return;
                OfflineTts old = tts;
                tts = null;
                state = "off";
                fillers = new java.util.HashMap<>();
                acks = new float[0][];
                if (old != null) old.release();          // not while the load thread makes an ack with it
            }
        }
    }

    /** Reloads with n threads (a test: which cores ONNX Runtime lands on matters on the 8 Gen 2). */
    public void setThreads(int n) {
        reconfigure(n, provider, modelFile);
    }

    /** Reloads with other settings (tests): threads, ONNX Runtime provider (cpu, nnapi, xnnpack), model file. */
    public void reconfigure(int n, String prov, String file) {
        synchronized (speakLock) {
            OfflineTts old;
            synchronized (this) {
                threads = Math.max(1, Math.min(8, n));
                provider = prov;
                modelFile = file;
                old = tts;
                tts = null;
                state = "off";
                if (old != null) old.release();          // not while the load thread makes an ack with it
            }
            load();
        }
    }

    /** Writes the last utterance (as played, 25,920 Hz, before gain) to files/test/tts-last.wav. */
    public String saveLast() throws Exception {
        byte[] d;
        synchronized (lastPcm) {
            d = lastPcm.toByteArray();
        }
        return writeWav("test/tts-last.wav", d);
    }

    private String writeWav(String name, byte[] d) throws Exception {
        File f = new File(ctx.getFilesDir(), name);
        f.getParentFile().mkdirs();
        java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes()).putInt(36 + d.length).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(PLAY_RATE).putInt(PLAY_RATE * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes()).putInt(d.length);
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
            o.write(h.array());
            o.write(d);
        }
        return f.getPath();
    }

    public void setFillers(boolean on) {
        fillersOn = on;
    }

    /** Writes each filler as she plays it to files/test/filler-NAME.wav (to hear them). */
    public String saveFillers() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, float[]> e : fillers.entrySet()) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            for (float v : e.getValue()) {
                int x = Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                b.write(x & 0xff);
                b.write((x >> 8) & 0xff);
            }
            sb.append(sb.length() == 0 ? "" : " ").append(writeWav("test/filler-" + e.getKey() + ".wav", b.toByteArray()));
        }
        float[][] a = acks;
        for (int i = 0; i < a.length; i++) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            for (float v : a[i]) {
                int x = Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                b.write(x & 0xff);
                b.write((x >> 8) & 0xff);
            }
            sb.append(' ').append(writeWav(String.format(Locale.US, "test/ack-%d.wav", i), b.toByteArray()));
        }
        return sb.toString();
    }

    public void setGain(float g) {
        gain = Math.max(0.1f, Math.min(4f, g));
    }

    public String status() {
        Said s = last;
        return String.format(Locale.US, "{\"model\":\"kokoro-v1.0\",\"voice\":\"heart+xiaoyi (sid %d)\","
                        + "\"state\":\"%s\",\"error\":%s,\"load_ms\":%d,\"pss_mb\":%d,\"words\":%d,\"play_hz\":%d,"
                        + "\"threads\":%d,\"provider\":\"%s\",\"model_file\":\"%s\",\"length_scale\":%.3f,\"gain\":%.2f,\"fillers\":%s,\"speaking\":%b,\"utterances\":%d,\"misses\":%d,\"last\":%s}",
                SID, state, house.owl.nyx.Json.str(error), loadMs, (pssAfterKb - pssBeforeKb) / 1024, words.size(),
                PLAY_RATE, threads, provider, modelFile, LENGTH_SCALE, gain, fillerStatus(), speaking, utterances, totalMisses, s == null ? "null" : s.json());
    }

    private String fillerStatus() {
        StringBuilder sb = new StringBuilder("{\"on\":" + fillersOn + ",\"min_words\":" + FILLER_MIN_WORDS);
        for (java.util.Map.Entry<String, float[]> e : fillers.entrySet())
            sb.append(",\"").append(e.getKey()).append("_ms\":").append(e.getValue().length * 1000L / PLAY_RATE);
        sb.append(",\"acks\":").append(acks.length);
        return sb.append('}').toString();
    }

    public String brief() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"utterances\":%d}", state, utterances);
    }
}
