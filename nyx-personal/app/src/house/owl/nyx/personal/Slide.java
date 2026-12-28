package house.owl.nyx.personal;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.SeekBar;

import house.owl.nyx.brain.RoomPick;

/** A slider for the dark: dragging moves it from where it stands, and a tap only a small step, so a finger that lands wrong can't make it loud. */
final class Slide extends SeekBar {
    interface Moved {
        void to(int value, boolean done);
    }

    private final Moved moved;
    private final int slop;
    private float down;
    private int from;
    private boolean drags;

    Slide(Context c, String says, Moved moved) {
        super(c);
        this.moved = moved;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setMax(100);
        setContentDescription(says);
        GradientDrawable back = Skin.box(c, 0xFF3A2C36, 0, 7), front = Skin.box(c, 0xFFFFC6DE, 0, 7);
        LayerDrawable l = new LayerDrawable(new Drawable[]{back, new ClipDrawable(front, Gravity.START, ClipDrawable.HORIZONTAL)});
        l.setId(0, android.R.id.background);
        l.setId(1, android.R.id.progress);
        setProgressDrawable(l);
        setMinHeight(Skin.dp(c, 10));
        setMaxHeight(Skin.dp(c, 10));
        GradientDrawable t = new GradientDrawable();
        t.setShape(GradientDrawable.OVAL);
        t.setColor(0xFFFFE3EF);
        t.setSize(Skin.dp(c, 22), Skin.dp(c, 22));
        setThumb(t);
        setSplitTrack(false);
        setPadding(Skin.dp(c, 13), Skin.dp(c, 13), Skin.dp(c, 13), Skin.dp(c, 13));
        setBackgroundTintList(ColorStateList.valueOf(0));
        // a screen reader's steps, and keys
        setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) Slide.this.moved.to(v, true);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
    }

    boolean dragged() {
        return drags;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        float wide = getWidth() - getPaddingLeft() - getPaddingRight();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                down = e.getX();
                from = getProgress();
                drags = false;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!drags && Math.abs(e.getX() - down) > slop) {
                    drags = true;
                    down = e.getX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (drags) go(RoomPick.drag(from, e.getX() - down, wide), false);
            }
            case MotionEvent.ACTION_UP -> {
                boolean was = drags;
                drags = false;
                if (was) moved.to(getProgress(), true);
                else go(RoomPick.tap(getProgress(), Math.round(100 * (e.getX() - getPaddingLeft()) / Math.max(1, wide))), true);
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (drags) moved.to(getProgress(), true);
                drags = false;
            }
            default -> {
            }
        }
        return true;
    }

    private void go(int v, boolean done) {
        if (v == getProgress() && !done) return;
        setProgress(v);
        moved.to(v, done);
    }
}
