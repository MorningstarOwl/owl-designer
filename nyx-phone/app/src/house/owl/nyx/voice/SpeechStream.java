package house.owl.nyx.voice;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A reply as it is written, cut into pieces her voice can say while the rest is still coming (Phase 4 B1, the core
 * of Phase 3's M5). The brain add()s text as it streams and end()s it; Tts pulls next() chunks:
 *
 * - the first chunk ends at the first clause break (, ; : and dashes) after 3 or more words, or at the first
 *   sentence end, so her first word comes as early as possible;
 * - later chunks are whole sentences;
 * - after maxSentences sentences it stops and sets cancel(), which tells the brain to stop writing: she says one or
 *   two sentences however much the model wants to say.
 *
 * A sentence ends at . ! or ? (plus closing quotes or brackets) followed by white space, so "3.5" and "1.5x" don't
 * split, and neither do "Dr. Smith", "2 p.m. tomorrow" and "No. 5" (TextNorm.ends; they would count as sentences too, and
 * she'd stop in the middle). No piece ends inside a phone number, an amount or a date. tests/cuts.tsv. What she said goes to spoken().
 */
public final class SpeechStream {
    private final StringBuilder buf = new StringBuilder();
    private final StringBuilder spoken = new StringBuilder();
    private int maxSentences;
    private final AtomicBoolean cancel = new AtomicBoolean();
    private boolean ended, stopped, first = true;
    private int sentences;
    /** A last look at each piece before it is said; what it makes empty is skipped. */
    public volatile java.util.function.UnaryOperator<String> check;

    public SpeechStream(int maxSentences) {
        this.maxSentences = maxSentences;
    }

    /** A whole reply known up front (a reflex line): the same cutting, all at once. */
    public static SpeechStream of(String text, int maxSentences) {
        SpeechStream s = new SpeechStream(maxSentences);
        s.add(text);
        s.end();
        return s;
    }

    /** Room for `more` sentences than it was made with (a line of hers slipped in ahead of the answer). */
    public synchronized void allow(int more) {
        maxSentences += more;
    }

    public synchronized void add(String piece) {
        if (ended || piece == null) return;
        buf.append(piece);
        notifyAll();
    }

    public synchronized void end() {
        ended = true;
        notifyAll();
    }

    /** Set when she has said enough or was stopped: the brain stops writing. */
    public AtomicBoolean cancelFlag() {
        return cancel;
    }

    /** Stops the stream now (barge-in, or her voice failing): next() returns null. */
    public synchronized void cancel() {
        cancel.set(true);
        stopped = ended = true;
        notifyAll();
    }

    public synchronized boolean ended() {
        return ended;
    }

    /** What has been handed to her voice so far. */
    public synchronized String spoken() {
        return spoken.toString().trim();
    }

    /** The next chunk to say (raw text), or null when there is no more. Blocks until one is ready. */
    public synchronized String next() throws InterruptedException {
        return take(true);
    }

    /** The next chunk if it is there already, else null. */
    public synchronized String ready() {
        try {
            return take(false);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);              // it doesn't wait
        }
    }

    private String take(boolean waiting) throws InterruptedException {
        while (true) {
            if (stopped) return null;
            if (sentences >= maxSentences) {
                cancel.set(true);
                return null;
            }
            int cut = findCut();
            String c = null;
            if (cut > 0) {
                c = buf.substring(0, cut).trim();
                buf.delete(0, cut);
            } else if (ended) {
                c = buf.toString().trim();
                buf.setLength(0);
                if (!hasWord(c)) return null;
                sentences++;
            }
            if (c != null) {
                if (!hasWord(c)) continue;
                first = false;
                if (check != null && !hasWord(c = check.apply(c))) continue;
                if (spoken.length() > 0) spoken.append(' ');
                spoken.append(c);
                return c;
            }
            if (!waiting) return null;
            wait();
        }
    }

    /** Where the next chunk ends in buf (exclusive), or -1 if none is complete yet. Counts sentences. */
    private int findCut() {
        int n = buf.length();
        for (int i = 0; i < n; i++) {
            char ch = buf.charAt(i);
            boolean ellipsis = ch == '\u2026' || (ch == '.' && i + 1 < n && buf.charAt(i + 1) == '.');
            if (ellipsis) {          // "Well... I think so" is one sentence, with a pause in it: a clause break
                int j = i;
                while (j + 1 < n && (buf.charAt(j + 1) == '.' || buf.charAt(j + 1) == '\u2026')) j++;
                if (first && j + 1 < n && Character.isWhitespace(buf.charAt(j + 1)) && words(buf.substring(0, i)) >= 3)
                    return j + 1;
                i = j;
                continue;
            }
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                int j = i;
                while (j + 1 < n && ".!?\"')]”’".indexOf(buf.charAt(j + 1)) >= 0) j++;
                if (ch == '\n' || (j + 1 < n && Character.isWhitespace(buf.charAt(j + 1)))) {
                    if (ch == '.' && j == i) {
                        int e = TextNorm.ends(buf, i, ended);
                        if (e < 0) return -1;                       // the next word tells
                        if (e == 0) continue;
                    }
                    if (!hasWord(buf.substring(0, j + 1))) continue;   // a stray "..." or a blank line
                    if (words(buf.substring(0, j + 1)) > 2) sentences++;  // "Oh!" or "Hey, you!" rides free
                    return j + 1;
                }
            } else if (first && (ch == ',' || ch == ';' || ch == ':' || ch == '—' || ch == '–')
                    && i + 1 < n && Character.isWhitespace(buf.charAt(i + 1)) && words(buf.substring(0, i)) >= 3) {
                if (ch == ',' && i > 0 && Character.isDigit(buf.charAt(i - 1))) {      // December 29, 2026
                    int j = i + 1;
                    while (j < n && Character.isWhitespace(buf.charAt(j))) j++;
                    if (j == n && !ended) return -1;
                    if (j < n && Character.isDigit(buf.charAt(j))) continue;
                }
                return i + 1;
            }
        }
        if (first) return longFirstCut();
        return -1;
    }

    /** Words a long first clause can be cut before: "I love coffee | and naps until noon". */
    private static final java.util.Set<String> JOINS = new java.util.HashSet<>(java.util.Arrays.asList("and", "but",
            "so", "or", "because", "until", "when", "then", "while", "with", "if", "since", "though", "although",
            "unless", "after", "before", "which", "who", "where"));
    static final int FIRST_SOFT_WORDS = 7, FIRST_MAX_WORDS = 12;

    /**
     * A first sentence with no early break would keep her silent for its whole synthesis (~0.7 s per second of
     * speech): from the 7th word on it is cut before a joining word, and at the 12th word anyway. Only words
     * followed by white space count (the last one may still be growing). Not after a word with a digit in it, which may be
     * half a phone number or "1.5" of a million, nor after "Dr.": then it is the next word.
     */
    private int longFirstCut() {
        int n = buf.length(), words = 0, i = 0;
        while (i < n) {
            while (i < n && Character.isWhitespace(buf.charAt(i))) i++;
            int start = i;
            while (i < n && !Character.isWhitespace(buf.charAt(i))) i++;
            if (i >= n) return -1;                      // the word may not be finished
            words++;
            String as = buf.substring(start, i), w = as.toLowerCase(java.util.Locale.US).replaceAll("[^a-z']", "");
            if (words >= FIRST_SOFT_WORDS + 1 && JOINS.contains(w)) return start;
            boolean open = as.matches(".*\\d.*");
            if (words >= FIRST_MAX_WORDS && !open && !as.endsWith(".")) return i;
        }
        return -1;
    }

    private static boolean hasWord(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) return true;
        return false;
    }

    private static int words(String s) {
        String t = s.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }
}
