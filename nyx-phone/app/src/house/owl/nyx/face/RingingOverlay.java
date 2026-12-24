package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

/**
 * Landscape's full-window alarm/timer ringing card. In portrait FaceView draws this itself; in landscape a
 * half-screen card would be too easy to miss, so this view sits above the split (and above Music Assistant) and
 * forwards every touch to the same AlarmUi. Stop therefore works wherever the user presses.
 */
public final class RingingOverlay extends View {
    private final FaceView face;

    public RingingOverlay(Context c, FaceView face) {
        super(c);
        this.face = face;
        setVisibility(GONE);
    }

    public void sync() {
        AlarmUi a = face.alarmUi();
        boolean on = (face.waistUp() || face.clockShown()) && a != null && a.ringing();
        setVisibility(on ? VISIBLE : GONE);
        if (on) {
            bringToFront();
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        AlarmUi a = face.alarmUi();
        if (a == null || !a.ringing()) {
            setVisibility(GONE);
            return;
        }
        a.drawRingingOnly(c, System.currentTimeMillis() / 1000.0, getWidth(), getHeight());
        postInvalidateOnAnimation();                       // the pulsing ring
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        AlarmUi a = face.alarmUi();
        if (a == null || !a.ringing()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                a.down(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_UP:
                a.up(e.getX(), e.getY(), System.currentTimeMillis() / 1000.0);
                sync();
                return true;
            default:
                return true;
        }
    }
}