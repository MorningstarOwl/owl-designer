package house.owl.nyx.net;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.util.Log;

/**
 * The phone as an audio node of the house's Nyx: one connection, one turn.
 *
 * <p>When the phone is docked, the house's Nyx in this room can hear through this phone and answer through it, with the
 * hub doing the work (its graph has the echo canceller, the wake word was the phone's own, and the room is the phone's
 * room by virtue of the block it is wired into). This class is only the wire: microphone up, her voice down.
 *
 * <p><b>One turn at a time, and only while the local engine is not using the microphone.</b> A turn exists from
 * {@link #start()} until the socket closes — a phone on Wi-Fi streaming 48 kHz stereo for an hour would be ~340 MB, so
 * the hub holds a silence source and a drained sink when nobody is connected. Also: {@code AudioRecord} is exclusive on
 * this phone, so the caller must not start a turn while the local voice loop holds the mic (a turn while it does will
 * report "could not open the microphone"); the reverse is the same, so a turn must end before a local wake word is
 * listened for again.
 *
 * <p>What crosses the wire is documented in {@link Link}; what is played is exactly what the hub sends (48 kHz stereo,
 * S16LE), never resampled here.
 */
public final class AudioLink implements java.io.Closeable {
    public static final String TAG = "NyxLink";
    /** The microphone rate this app sends. 16 kHz is speech, and half the bytes of 48 kHz. */
    public static final int MIC_RATE = 16000;

    public interface Listener {
        /** "connecting", "live", "idle" — and the reason, when it ends early. */
        void onState(String state, String detail);
        /** The reply's peak since the last call (0..32767), about 20 times a second, for a level meter. */
        void onLevel(int peak);
    }

    private final Context ctx;
    private final String host;
    private final int port;
    private final Listener listener;

    private volatile boolean running;
    private volatile String state = "idle";
    private Link link;
    private Thread turn;
    private volatile long upBytes, downBytes;
    private volatile long liveSince;

    private AudioLink(Context ctx, String host, int port, Listener l) {
        this.ctx = ctx.getApplicationContext();
        this.host = host;
        this.port = port;
        this.listener = l;
    }

    public static AudioLink with(Context ctx, String host, int port, Listener l) {
        return new AudioLink(ctx, host, port, l);
    }

    public String state() { return state; }

    public boolean isRunning() { return running; }

    public long bytesUp() { return upBytes; }

    public long bytesDown() { return downBytes; }

    /** Seconds since the hub said OK, or 0 when no turn is up. */
    public long liveSeconds() { return running ? (System.currentTimeMillis() - liveSince) / 1000 : 0; }

    /** Take the mic and the speaker and open the turn. Safe to call twice: the second call is a no-op. */
    public synchronized void start() {
        if (running) return;
        running = true;
        upBytes = downBytes = 0;
        turn = new Thread(this::turn, "nyx-link");
        turn.setDaemon(true);
        turn.start();
    }

    /** End the turn now: closing the socket is what makes the pump threads finish. */
    public synchronized void stop() {
        running = false;
        Link l = link;
        if (l != null) l.close();
        Thread t = turn;
        if (t != null) {
            try { t.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        say("idle", "turn ended");
    }

    @Override public void close() { stop(); }

    // ------------------------------------------------------------------ the turn
    private void turn() {
        String key = LinkKey.get(ctx);
        if (key == null) {
            running = false;
            say("idle", "no link key: this phone has never been given the hub's phone.key");
            return;
        }
        try {
            say("connecting", host + ":" + port);
            Link l = Link.open(host, port, key, MIC_RATE, 1, 4000);
            link = l;
            liveSince = System.currentTimeMillis();
            say("live", MIC_RATE + " Hz up, 48 kHz stereo down");
            Thread mic = new Thread(() -> pumpMic(l), "nyx-link-mic");
            Thread spk = new Thread(() -> pumpSpeaker(l), "nyx-link-spk");
            mic.setDaemon(true);
            spk.setDaemon(true);
            mic.start();
            spk.start();
            spk.join();                      // the turn ends when the hub stops talking (or the socket dies)
            running = false;
            mic.join(500);
            l.close();
            say("idle", String.format("sent %d KB, heard %d KB", upBytes / 1024, downBytes / 1024));
        } catch (Exception e) {
            running = false;
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            Log.w(TAG, "turn failed: " + m);      // the message never carries the key: Link does not put it in errors
            say("idle", m);
        } finally {
            link = null;
        }
    }

    /** The microphone, up. VOICE_COMMUNICATION is the source this app already uses: it engages the platform's canceller. */
    private void pumpMic(Link l) {
        AudioRecord rec = null;
        try {
            int frame = MIC_RATE / 50;                                  // 20 ms
            int min = AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(min, frame * 2 * 8);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MIC_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                say("live", "could not open the microphone (something else holds it)");
                return;
            }
            byte[] pcm = new byte[frame * 2];
            rec.startRecording();
            while (running && l.isOpen()) {
                int n = rec.read(pcm, 0, pcm.length);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_DEAD_OBJECT) break;
                    continue;
                }
                l.write(pcm, 0, n);
                upBytes += n;
            }
        } catch (Exception e) {
            Log.w(TAG, "mic ended: " + e.getMessage());
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) { }
                rec.release();
            }
            Link x = link;
            if (x != null) x.close();            // a turn with no microphone is not a turn: end it
        }
    }

    /** Her voice, down: 48 kHz stereo, played as it lands. */
    private void pumpSpeaker(Link l) {
        AudioTrack track = null;
        try {
            int min = AudioTrack.getMinBufferSize(Link.DOWN_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(Link.DOWN_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(Math.max(min, 8192 * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
            byte[] buf = new byte[8192];
            long sinceReport = 0;
            int n;
            while (running && (n = l.read(buf)) > 0) {
                downBytes += n;
                int peak = 0;
                for (int i = 0; i + 1 < n; i += 2) {
                    int s = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
                    int a = Math.abs(s);
                    if (a > peak) peak = a;
                }
                track.write(buf, 0, n);
                long now = System.currentTimeMillis();
                if (now - sinceReport > 50 && listener != null) {
                    sinceReport = now;
                    listener.onLevel(peak);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "speaker ended: " + e.getMessage());
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Exception ignored) { }
                track.release();
            }
            Link x = link;
            if (x != null) x.close();
        }
    }

    private void say(String s, String detail) {
        state = s;
        if (listener != null) {
            try { listener.onState(s, detail); } catch (Exception ignored) { }
        }
    }
}
