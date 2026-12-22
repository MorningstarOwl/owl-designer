package house.owl.nyx.face;

import android.content.Context;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** The night's multiply over the whole landscape window, so the native right panel dims with her face. */
public final class NightOverlay extends View {
    private final Paint paint = new Paint();
    private float dim;

    public NightOverlay(Context c) {
        super(c);
        paint.setBlendMode(BlendMode.MULTIPLY);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setVisibility(GONE);
    }

    public void setDim(float k) {
        if (Math.abs(k - dim) < 0.005f) return;
        dim = k;
        if (k <= 0.005f) {
            setVisibility(GONE);
            return;
        }
        paint.setColor(Fx.rgb((int) (255 - k * 195), (int) (255 - k * 192), (int) (255 - k * 160)));
        setVisibility(VISIBLE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (dim > 0.005f) c.drawRect(0, 0, getWidth(), getHeight(), paint);
    }
}