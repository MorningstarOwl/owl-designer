package house.owl.nyx;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.PixelCopy;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import house.owl.nyx.face.FaceView;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The home screen and the kiosk. While Nyx is the device owner she runs in lock-task mode: no notification
 * shade, no recents, no other apps. The power menu still works.
 *
 * Way out for a person at the phone: tap the top-left corner 7 times within 4 seconds. That leaves kiosk
 * mode and opens Settings; pressing Home comes back and locks again. From adb: see DevReceiver.
 */
public class HomeActivity extends Activity {
    static final String EXTRA_DEV = "dev";

    private static volatile WeakReference<HomeActivity> shown = new WeakReference<>(null);
    private final Handler h = new Handler(Looper.getMainLooper());
    private FaceView face;
    private long noRelockUntil;
    private int cornerTaps;
    private long cornerStart;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setDecorFitsSystemWindows(false);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        face = new FaceView(this);
        face.onBrightness(this::setBrightness);
        setContentView(face);
        NyxService.start(this);
        Owner.apply(this);
        handleDev(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDev(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        if (SystemClock.uptimeMillis() > noRelockUntil) lock();
        shown = new WeakReference<>(this);
        face.resume();
        NyxService.start(this, NyxService.ACTION_EARS);
    }

    @Override
    protected void onPause() {
        if (shown.get() == this) shown = new WeakReference<>(null);
        face.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        face.release();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            long now = SystemClock.uptimeMillis();
            float corner = getResources().getDisplayMetrics().widthPixels * 0.18f;
            if (e.getX() < corner && e.getY() < corner) {
                if (now - cornerStart > 4000) {
                    cornerStart = now;
                    cornerTaps = 0;
                }
                if (++cornerTaps >= 7) {
                    cornerTaps = 0;
                    handleDev(new Intent().putExtra(EXTRA_DEV, "unlock"));
                }
            }
        }
        return super.dispatchTouchEvent(e);
    }

    /** A PNG of Nyx's window as it is now, or null if she isn't on screen. Call off the main thread. */
    static byte[] capturePng(long timeoutMs) throws InterruptedException {
        HomeActivity a = shown.get();
        if (a == null || a.getWindow() == null) return null;
        android.view.View d = a.getWindow().getDecorView();
        if (d.getWidth() == 0) return null;
        Bitmap bmp = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        int[] result = {PixelCopy.ERROR_UNKNOWN};
        a.h.post(() -> {
            try {
                PixelCopy.request(a.getWindow(), bmp, r -> {
                    result[0] = r;
                    done.countDown();
                }, a.h);
            } catch (RuntimeException e) {
                done.countDown();
            }
        });
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS) || result[0] != PixelCopy.SUCCESS) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        bmp.recycle();
        return out.toByteArray();
    }

    @Override
    public void onBackPressed() {
        // The home screen has nowhere to go back to.
    }

    private void handleDev(Intent i) {
        String cmd = i == null ? null : i.getStringExtra(EXTRA_DEV);
        if (cmd == null) return;
        i.removeExtra(EXTRA_DEV);
        if ("unlock".equals(cmd)) {
            Log.i(Owner.TAG, "leaving kiosk mode for Settings");
            noRelockUntil = SystemClock.uptimeMillis() + 5000;
            try {
                stopLockTask();
            } catch (RuntimeException ignored) {
            }
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if ("lock".equals(cmd)) {
            noRelockUntil = 0;
            lock();
        }
    }

    private void lock() {
        DevicePolicyManager dpm = getSystemService(DevicePolicyManager.class);
        ActivityManager am = getSystemService(ActivityManager.class);
        if (dpm.isLockTaskPermitted(getPackageName())
                && am.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_NONE) {
            try {
                startLockTask();
            } catch (RuntimeException e) {
                Log.w(Owner.TAG, "could not enter lock task", e);
            }
        }
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    /** The face's brightness for the panel: 0..1, or -1 for the system's own (auto) brightness. */
    private void setBrightness(float b) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = b < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : b;
        getWindow().setAttributes(lp);
    }
}
