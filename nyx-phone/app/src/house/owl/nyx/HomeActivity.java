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
    private android.widget.FrameLayout root;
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
        root = new android.widget.FrameLayout(this);
        root.addView(face);
        setContentView(root);
        FaceView.labHook = this::lab;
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
        if (labView == null) face.resume();
        else labView.onResume();
        NyxService.start(this, NyxService.ACTION_EARS);
    }

    @Override
    protected void onPause() {
        if (shown.get() == this) shown = new WeakReference<>(null);
        face.pause();
        if (labView != null) labView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeLab();
        FaceView.labHook = null;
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

    // ------------------------------------------------------------------ the 3D lab (a test, 2026-12-12)
    /*
     * A sample 3D character (three.js + three-vrm in a web view, nyx-phone/lab3d/, in the APK only when built with
     * LAB3D=1) over her face, to see how a rigged 3D Nyx would look and cost on this screen: `nyx face lab on [QUERY]`,
     * `lab off`, `lab stats`, or a command for the page (demo, idle, dance, dance-long, soft, walk, twirl,
     * headphones, hud). The face is paused while it shows; taps go to the page (the escape corner still works).
     */
    private static final String LAB_HOST = "appassets.androidplatform.net";
    private android.webkit.WebView labView;
    private volatile String labStats = "{}";

    /** Runs on the main thread (FaceView.command). */
    private String lab(String arg) {
        String a = arg.trim();
        if (a.equals("on") || a.startsWith("on ")) {
            if (labView != null) closeLab();
            try {
                getAssets().open("lab3d/index.html").close();
            } catch (java.io.IOException e) {
                return "{\"error\":\"this build has no lab (build with LAB3D=1)\"}";
            }
            openLab(a.substring(2).trim());
            return "{\"ok\":true,\"lab\":\"on\"}";
        }
        if (a.equals("off")) {
            closeLab();
            return "{\"ok\":true,\"lab\":\"off\"}";
        }
        if (labView == null) return "{\"error\":\"the lab is off (lab on)\"}";
        if (!a.isEmpty() && !a.equals("stats")) {
            labView.evaluateJavascript("window.lab && window.lab(" + org.json.JSONObject.quote(a) + ")", null);
        }
        return "{\"ok\":true,\"stats\":" + labStats + "}";
    }

    @android.annotation.SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    private void openLab(String query) {
        android.webkit.WebView w = new android.webkit.WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.setBackgroundColor(0xFF333F4F);
        w.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView v,
                                                                             android.webkit.WebResourceRequest r) {
                android.net.Uri u = r.getUrl();
                if (!LAB_HOST.equals(u.getHost())) return null;
                String path = u.getPath() == null ? "/" : u.getPath();
                try {
                    java.io.InputStream in = getAssets().open(path.substring(1));
                    return new android.webkit.WebResourceResponse(mime(path), "utf-8", in);
                } catch (java.io.IOException e) {
                    Log.w("NyxLab", "no asset " + path);
                    return new android.webkit.WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                            java.util.Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
                }
            }
        });
        w.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                Log.i("NyxLab", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        w.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void stats(String s) {
                labStats = s;
            }
        }, "NyxLab");
        labStats = "{}";
        root.addView(w, new android.widget.FrameLayout.LayoutParams(-1, -1));
        labView = w;
        face.pause();
        w.loadUrl("https://" + LAB_HOST + "/lab3d/index.html" + (query.isEmpty() ? "" : "?" + query.replace(' ', '&')));
        Log.i("NyxLab", "lab on " + query);
    }

    private void closeLab() {
        if (labView == null) return;
        root.removeView(labView);
        labView.destroy();
        labView = null;
        Log.i("NyxLab", "lab off");
        if (shown.get() == this) face.resume();
    }

    private static String mime(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "text/javascript";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".bvh")) return "text/plain";
        return "application/octet-stream";
    }

    /** The face's brightness for the panel: 0..1, or -1 for the system's own (auto) brightness. */
    private void setBrightness(float b) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = b < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : b;
        getWindow().setAttributes(lp);
    }
}
