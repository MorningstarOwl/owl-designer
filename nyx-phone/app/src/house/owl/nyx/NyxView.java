package house.owl.nyx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Random;

/**
 * Phase 0's face: Nyx standing calm at the bottom of the screen, blinking, with the clock above her.
 * The whole picture drifts a few pixels every minute so nothing sits still on the AMOLED.
 * Phase 2 replaces this with the full port of owl-avatar.
 */
final class NyxView extends View {
    private static final int BG = 0xFF313E4E;        // the frames' own background colour
    private static final int DRIFT = 10;             // px each way

    private final Bitmap calm;
    private final Bitmap blink;
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint clock = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private final RectF dst = new RectF();

    private boolean closed;
    private boolean running;
    private int dx;
    private int dy;
    private String time = "";
    private String status = "";

    private final Runnable shut = () -> {
        closed = true;
        invalidate();
        postDelayed(this::open, 140);
    };

    NyxView(Context c) {
        super(c);
        calm = BitmapFactory.decodeResource(getResources(), R.drawable.nyx_calm);
        blink = BitmapFactory.decodeResource(getResources(), R.drawable.nyx_blink);
        clock.setColor(0xFFF6D3E1);
        clock.setTextAlign(Paint.Align.CENTER);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        small.setColor(0xFFBFD3E6);
        small.setTextAlign(Paint.Align.CENTER);
        small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    private void open() {
        closed = false;
        invalidate();
        if (running) postDelayed(shut, 2500 + rnd.nextInt(4000));
    }

    void resume() {
        if (running) return;
        running = true;
        postDelayed(shut, 2000);
    }

    void pause() {
        running = false;
        removeCallbacks(shut);
    }

    /** A new spot for everything, a few pixels away. */
    void drift() {
        dx = rnd.nextInt(2 * DRIFT + 1) - DRIFT;
        dy = rnd.nextInt(DRIFT + 1);
        invalidate();
    }

    void setText(String time, String status) {
        if (time.equals(this.time) && status.equals(this.status)) return;
        this.time = time;
        this.status = status;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        c.drawColor(BG);

        // Her frame, 3:4, as wide as the screen plus the drift margin, standing on the bottom edge.
        float fw = w + 2f * DRIFT;
        float fh = fw * calm.getHeight() / calm.getWidth();
        float left = -DRIFT + dx;
        float top = h - fh + dy;
        dst.set(left, top, left + fw, top + fh);
        c.drawBitmap(closed ? blink : calm, null, dst, bmp);

        // The clock and a status line in the space above her.
        float room = Math.max(top, h * 0.2f);
        clock.setTextSize(w * 0.17f);
        small.setTextSize(w * 0.036f);
        c.drawText(time, w / 2f + dx, room * 0.55f + dy, clock);
        c.drawText(status, w / 2f + dx, room * 0.55f + w * 0.09f + dy, small);
    }
}
