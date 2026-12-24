package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/**
 * Her glittery "I'm listening" edge round the whole window in clock mode: over the clock, and over the menu or Music
 * Assistant beside it. It draws itself from the moment she wakes, not on the clock's slow tick, so the flash isn't
 * missed; touches go through it.
 */
public final class NeonOverlay extends View {
    private final FaceView face;

    public NeonOverlay(Context c, FaceView face) {
        super(c);
        this.face = face;
        setClickable(false);
        setFocusable(false);
        setVisibility(GONE);
    }

    /** She's listening: from this frame until the edge has faded. */
    public void show() {
        setVisibility(VISIBLE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        double now = System.currentTimeMillis() / 1000.0;
        if (!face.clockShown() || !face.neonActive(now)) {
            post(() -> setVisibility(GONE));
            return;
        }
        face.drawNeon(c, now, getWidth(), getHeight());
        postInvalidateDelayed(16);
    }
}
