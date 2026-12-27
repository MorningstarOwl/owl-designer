package house.owl.nyx.personal;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

import house.owl.nyx.brain.CastWire;

/**
 * This phone's screen on a room's TV, as HEVC from the phone's own encoder. The picture always lies on its side, as the TV does: Android puts
 * an upright screen in the middle of it. It has the phone's shape, and the TV cuts the sides that a film leaves black (Cast.fill).
 */
final class CastPicture {
    private static final int HEIGHT = 1080, FPS = 60, BITS = 16_000_000;
    private static final long PATIENCE_MS = 30_000;

    private final Context c;
    private final MediaProjection projection;
    private final Cast.Room to;
    private final Consumer<String> end;
    private volatile CastWire wire;
    private volatile boolean over;

    /** `end` is told why, when it ends by itself. */
    CastPicture(Context c, MediaProjection projection, Cast.Room to, Consumer<String> end) {
        this.c = c;
        this.projection = projection;
        this.to = to;
        this.end = end;
        new Thread(this::run, "nyx-cast-picture").start();
    }

    void close() {
        over = true;
        CastWire w = wire;
        if (w != null) new Thread(w::close).start();
    }

    private void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        MediaCodec codec = null;
        VirtualDisplay display = null;
        Surface in = null;
        String why = null;
        try {
            DisplayMetrics m = new DisplayMetrics();
            //noinspection deprecation
            c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
            int wide = Math.max(m.widthPixels, m.heightPixels), tall = Math.min(m.widthPixels, m.heightPixels);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
            MediaCodecInfo.VideoCapabilities can = codec.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).getVideoCapabilities();
            int height = 2 * HEIGHT, width;
            do {                                                                 // the emulator's encoder stops at 512
                height = height / 2 & ~1;
                width = Math.max(height * 16 / 9, Math.round((float) height * wide / tall)) & ~1;
            } while (height > 128 && !can.isSizeSupported(width, height));
            codec.configure(format(width, height), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            in = codec.createInputSurface();
            codec.start();
            display = projection.createVirtualDisplay("nyx-cast", width, height, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, in, null, null);
            Journal.put(c, "cast picture", "size", width + "x" + height, "encoder", codec.getName());
            why = send(codec);
        } catch (IOException | RuntimeException e) {
            Journal.put(c, "cast picture failed", "error", e.getClass().getSimpleName() + " " + e.getMessage());
            why = "The phone stopped giving me the picture.";
        } finally {
            if (display != null) display.release();
            if (codec != null) codec.release();
            if (in != null) in.release();
        }
        if (!over) end.accept(why);
    }

    private static MediaFormat format(int width, int height) {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, BITS);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FPS);                       // the phone draws up to 120
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        f.setInteger(MediaFormat.KEY_LATENCY, 1);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);           // sharpens a still picture
        f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
        f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        return f;
    }

    /** Until it is over, or a reason to stop. While the line is down the encoder goes on and what it makes is thrown away. */
    private String send(MediaCodec codec) {
        byte[] key = Cast.key(c), setup = null;
        if (key == null) return "This phone has no cast key yet. It comes over the cable, from your home computer.";
        MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
        long lost = SystemClock.elapsedRealtime(), tried = 0;
        CastWire w = null;
        boolean wait = true, filled = false;
        try {
            while (!over) {
                try {
                    if (w == null) {
                        long now = SystemClock.elapsedRealtime();
                        if (now - lost > PATIENCE_MS) return "I lost the TV in " + to.name() + ".";
                        if (setup != null && now - tried > 500) {
                            tried = now;
                            w = CastWire.openScreen(to.host(), to.screen(), key);
                            wire = w;
                            w.show('C', 0, ByteBuffer.wrap(setup));
                            w.show('F', 0, fill(filled = Cast.fill));
                            wait = true;
                            fresh(codec);
                            Cast.showing = true;
                            Cast.changed();
                        }
                    }
                    int at = codec.dequeueOutputBuffer(i, 1_000_000);
                    if (w != null && (at == MediaCodec.INFO_TRY_AGAIN_LATER || filled != Cast.fill)) w.show('F', 0, fill(filled = Cast.fill));      // also says that we are still here
                    if (at < 0) continue;
                    try {
                        ByteBuffer b = codec.getOutputBuffer(at);
                        if (b == null || i.size == 0) continue;
                        b.position(i.offset).limit(i.offset + i.size);
                        if ((i.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            setup = new byte[i.size];
                            b.get(setup);
                            if (w != null) w.show('C', 0, ByteBuffer.wrap(setup));
                        } else if (w != null) {
                            boolean whole = (i.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                            if (w.wantsFresh()) fresh(codec);
                            if (whole) wait = false;
                            if (!wait) w.show(whole ? 'K' : 'P', i.presentationTimeUs, b);
                        }
                    } finally {
                        codec.releaseOutputBuffer(at, false);
                    }
                } catch (CastWire.Over e) {
                    return e.why.equals("taken") ? "The TV in " + to.name() + " shows something else now." : to.name() + " didn't accept this phone's cast key.";
                } catch (IOException e) {
                    if (w != null) w.close();
                    w = null;
                    if (Cast.showing) lost = SystemClock.elapsedRealtime();
                    Cast.showing = false;
                    Cast.changed();
                }
            }
            return null;
        } finally {
            if (w != null) w.close();
        }
    }

    private static ByteBuffer fill(boolean on) {
        return ByteBuffer.wrap(new byte[]{(byte) (on ? 1 : 0)});
    }

    private static void fresh(MediaCodec codec) {
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        codec.setParameters(b);
    }
}
