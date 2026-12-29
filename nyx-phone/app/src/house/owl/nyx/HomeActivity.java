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
    private final java.util.function.Function<String, String> labHook = this::lab, musicHook = this::music;
    private final java.util.function.Function<String, String> layoutHook = this::layout;
    private final java.util.function.Function<String, String> panelHook = this::panel;
    private FaceView face;
    private android.widget.FrameLayout root;
    private android.widget.FrameLayout modeHost;
    private house.owl.nyx.face.LandscapePanel landscapePanel;
    private house.owl.nyx.face.NightOverlay nightOverlay;
    private house.owl.nyx.face.RingingOverlay ringingOverlay;
    private house.owl.nyx.face.PostureSensor postureSensor;
    private house.owl.nyx.face.AmbientSensor ambientSensor;
    private house.owl.nyx.face.Posture.Pose currentPose = house.owl.nyx.face.Posture.Pose.PORTRAIT;
    private boolean autoPosture = true;
    private boolean landscapeNow;
    /** Alarm clock mode (0.8.50): the clock instead of her in landscape, and the clock's own dark panel. */
    private final house.owl.nyx.face.ClockMode clock = new house.owl.nyx.face.ClockMode();
    private house.owl.nyx.face.ClockFace clockFace;
    private house.owl.nyx.face.LandscapePanel clockPanel;
    private final java.util.function.Function<String, String> clockHook = this::clock;
    private house.owl.nyx.face.NeonOverlay neonOverlay;
    private final house.owl.nyx.face.ClockSchedule schedule = new house.owl.nyx.face.ClockSchedule();
    private final Runnable scheduleTick = this::scheduleTick;
    private String lastPostureReason = "startup";
    /** The app's own bar over her (Site), or null: the corner buttons and the side menu. */
    private Site.Front front;
    /** One page of the side menu, upright, over her; null when there is none. */
    private android.widget.FrameLayout sheet;
    private long noRelockUntil;
    private int cornerTaps;
    private long cornerStart;

    private final FaceView.PanelBridge panelBridge = new FaceView.PanelBridge() {
        @Override
        public void night(float dim) {
            if (nightOverlay != null) nightOverlay.setDim(landscapeNow ? dim : 0);
            if (front != null) front.night(landscapeNow ? 0 : dim);
        }

        @Override
        public void caption(String heard, String caption) {
            if (panelNow() != null) panelNow().setCaption(heard, caption);
        }

        @Override
        public void status(String clock, String weather, String mood, boolean night) {
            if (panelNow() != null) panelNow().setStatus(clock, weather, mood, night);
        }

        @Override
        public void alarmsChanged() {
            if (panelNow() != null) panelNow().alarmsChanged();
            syncAlarmOverlay();
        }

        @Override
        public void listening() {
            neonOverlay.show();
        }

        @Override
        public void clockTick(double now) {
            if (clockPanel == null) return;
            clockPanel.refreshClockMenu(now);
            boolean held = face.alarmsHeld() || clockPanel.held();
            if (clock.tick(SystemClock.uptimeMillis(), clockPanel.pageName(), held)) {
                Log.i("NyxClock", "left alone: the full clock");
                syncClock();
            }
        }
    };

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
        face.setPanelBridge(panelBridge);
        root = new android.widget.FrameLayout(this);
        modeHost = new android.widget.FrameLayout(this);
        root.addView(modeHost, new android.widget.FrameLayout.LayoutParams(-1, -1));
        front = Site.front(this, new Site.Home() {
            @Override
            public void alarms(String tab) {
                page(p -> p.openClockPage(tab));
            }

            @Override
            public void clock(boolean on) {
                setClock(on);
            }

            @Override
            public void chat() {
                page(house.owl.nyx.face.LandscapePanel::showTranscriptPage);
            }

            @Override
            public void emotes() {
                page(house.owl.nyx.face.LandscapePanel::showEmotesPage);
            }

            @Override
            public String otherLook() {
                return face.twoLooks() ? face.lookLabel() : null;
            }

            @Override
            public void changeLook() {
                face.look(!face.goth());
            }
        });
        if (front != null) {
            face.setBar(front.height());
            root.addView(front.view(), new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        nightOverlay = new house.owl.nyx.face.NightOverlay(this);
        root.addView(nightOverlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        neonOverlay = new house.owl.nyx.face.NeonOverlay(this, face);
        root.addView(neonOverlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ringingOverlay = new house.owl.nyx.face.RingingOverlay(this, face);
        root.addView(ringingOverlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        FaceView.labHook = labHook;
        FaceView.musicHook = musicHook;
        FaceView.layoutHook = layoutHook;
        FaceView.panelHook = panelHook;
        FaceView.clockHook = clockHook;
        postureSensor = new house.owl.nyx.face.PostureSensor(this, this::onPosture);
        // the room's light (files/face.json {"ambient": false} leaves her dimming to the clock alone)
        house.owl.nyx.face.Ambient roomLight = face.ambient();
        ambientSensor = roomLight == null ? null : new house.owl.nyx.face.AmbientSensor(this, roomLight);
        if (ambientSensor != null && !ambientSensor.present()) {
            Log.w("NyxFace", "no light sensor on this device: night hours only");
        }
        schedule.on = prefs().getBoolean("auto_on", Site.AUTO_CLOCK);
        schedule.from = prefs().getInt("auto_from", schedule.from);
        schedule.to = prefs().getInt("auto_to", schedule.to);
        schedule.handled = prefs().getLong("auto_handled", 0);
        if (FaceView.clockAllowed && FaceView.landscapeAllowed && prefs().getBoolean("clock", false)) {
            // she was a clock: a restart at night must not light up the room. If the phone is upright after all, the
            // accelerometer turns it in half a second.
            clock.turn(true);
            if (Site.UPRIGHT_CLOCK) showPortrait();
            else {
                postureSensor.posture().reset(house.owl.nyx.face.Posture.Pose.LANDSCAPE);
                setPose(house.owl.nyx.face.Posture.Pose.LANDSCAPE, "startup in clock mode");
            }
        } else {
            showPortrait();
        }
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
        if (SystemClock.uptimeMillis() > noRelockUntil && System.currentTimeMillis() > Site.breakUntil(this)) lock();
        if (front != null) front.resume();
        shown = new WeakReference<>(this);
        if (labView == null && (musicView == null || musicHalf)) face.resume();
        if (labView != null) labView.onResume();
        if (musicView != null) musicView.onResume();
        NyxService.start(this, NyxService.ACTION_EARS);
        postureSensor.start();
        if (ambientSensor != null) ambientSensor.start();
        h.removeCallbacks(scheduleTick);
        h.postDelayed(scheduleTick, 2000);
        syncAlarmOverlay();
    }

    static boolean isShown() {
        return shown.get() != null;
    }

    @Override
    protected void onPause() {
        if (shown.get() == this) shown = new WeakReference<>(null);
        if (front != null) front.pause();
        face.pause();
        h.removeCallbacks(scheduleTick);
        postureSensor.stop();
        if (ambientSensor != null) ambientSensor.stop();
        if (labView != null) labView.onPause();
        if (musicView != null) musicView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeLab();
        closeMusic();
        // only ours: after an update the new window can open before the old one goes
        if (FaceView.labHook == labHook) FaceView.labHook = null;
        if (FaceView.musicHook == musicHook) FaceView.musicHook = null;
        if (FaceView.layoutHook == layoutHook) FaceView.layoutHook = null;
        if (FaceView.panelHook == panelHook) FaceView.panelHook = null;
        if (FaceView.clockHook == clockHook) FaceView.clockHook = null;
        face.release();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideBars();
        syncAlarmOverlay();
        if (face != null) face.invalidate();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            long now = SystemClock.uptimeMillis();
            musicTouched = touched = now;
            clock.touch(now);
            float corner = getResources().getDisplayMetrics().widthPixels * 0.18f;
            if (e.getX() < corner && e.getY() < corner) {
                if (now - cornerStart > 4000) {
                    cornerStart = now;
                    cornerTaps = 0;
                }
                if (++cornerTaps >= 7) {
                    cornerTaps = 0;
                    handleDev(new Intent().putExtra(EXTRA_DEV, "unlock").putExtra("hand", true));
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
        if (sheet != null) {
            closeSheet();
            return;
        }
        if (front != null && front.busy()) {
            front.clear();
            return;
        }
        // The home screen has nowhere to go back to; Music Assistant goes back through its pages, then closes.
        if (musicView == null) return;
        if (musicView.canGoBack()) musicView.goBack();
        else closeMusic();
    }

    private void handleDev(Intent i) {
        String cmd = i == null ? null : i.getStringExtra(EXTRA_DEV);
        if (cmd == null) return;
        i.removeExtra(EXTRA_DEV);
        if ("unlock".equals(cmd) && i.getBooleanExtra("hand", false) && Site.leave(this)) return;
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
            closeMusic();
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
        if (shown.get() == this && (musicView == null || musicHalf)) face.resume();
    }

    // ------------------------------------------------------------------ Music Assistant (0.8.37)
    /*
     * The music button on her face opens Music Assistant's own web UI (the HA add-on, direct port) full screen over
     * her face, under a bar with "‹ Nyx" that brings her back (so does Back from MA's first page). It signs in once
     * (an MA account or "Sign in with Home Assistant", by a person at the phone); the page keeps the sign-in in its
     * localStorage. Only the house's own server (and HA's sign-in page) opens in it. Her face is paused meanwhile; a conversation, a ringing
     * alarm or MUSIC_IDLE_MS without a touch closes it. From the PC: `nyx face music open|close|status|js CODE|result`.
     */
    private static final long MUSIC_IDLE_MS = 5 * 60_000;
    /** Compact overrides for MA's own web UI when it lives in the narrow landscape pane. */
    private static final String MUSIC_COMPACT_CSS = """
            .fullscreen-player-card { overflow-y:auto !important; }
            .fullscreen-player-card .main { display:flex !important; flex-direction:row !important;
                align-items:center !important; height:auto !important; min-height:80px !important; }
            .fullscreen-player-card .main-media-details { flex:1 1 auto !important; min-width:0 !important; }
            .fullscreen-player-card .main-media-details-track-info { height:auto !important;
                min-height:80px !important; display:flex !important; flex-direction:column !important;
                justify-content:center !important; }
            .fullscreen-player-card .main-queue-items { flex:0 0 80px !important; width:80px !important; }
            .fullscreen-player-card .main-media-details-image { width:80px !important; height:80px !important; }
            .fullscreen-player-card .main-media-details-image .v-responsive { width:80px !important; height:80px !important; }
            .fullscreen-player-card .v-card-title { font-size:20px !important; line-height:1.2 !important; }
            .fullscreen-player-card .v-card-subtitle { font-size:15px !important; line-height:1.25 !important; }
            .fullscreen-player-card .fullscreen-header-controls { gap:4px !important; }
            .fullscreen-player-card .fullscreen-header-controls button { min-width:38px !important; min-height:38px !important; }
            .fullscreen-player-card .media-controls { min-height:72px !important; }
            .fullscreen-player-card .media-controls-item { min-width:48px !important; }
            .fullscreen-player-card .media-controls-item > button { width:48px !important; height:48px !important; }
            .fullscreen-player-card .play-btn-wrapper { width:64px !important; height:64px !important; }
            .fullscreen-player-card .play-btn-wrapper > button { width:64px !important; height:64px !important; }
            .fullscreen-player-card .player-volume-wrapper { min-height:40px !important; }
            .fullscreen-player-card .volume-icon-btn { width:40px !important; height:40px !important; }
            .fullscreen-player-card .volume-level-text { font-size:14px !important; }
            .mediacontrols-player-float .player-track-details { min-width:0 !important; }
            .mediacontrols-player-float .v-list-item-title { font-size:15px !important; }
            .mediacontrols-player-float .v-list-item-subtitle { font-size:13px !important; }
            .mediacontrols-player-float .player-controls,
            .mediacontrols-player-float .player-controls button { min-width:44px !important; min-height:44px !important; }
            .mediacontrols-player-float .volume-icon-btn { width:38px !important; height:38px !important; }
            .mediacontrols-player-float .volume-level-text { font-size:14px !important; }
            .v-dialog .v-list-item { min-height:48px !important; }
            .v-dialog .v-list-item-title { font-size:16px !important; }
            .fullscreen-player-card [data-slot='slider'],
            .mediacontrols-player-float [data-slot='slider'] {
                height:28px !important; min-height:28px !important; align-items:center !important; }
            .fullscreen-player-card [data-slot='slider-track'],
            .mediacontrols-player-float [data-slot='slider-track'] { height:10px !important; }
            .fullscreen-player-card [data-slot='slider-track']::before,
            .mediacontrols-player-float [data-slot='slider-track']::before { height:10px !important; }
            .fullscreen-player-card [data-slot='slider-range'],
            .mediacontrols-player-float [data-slot='slider-range'] { height:10px !important; }
            .fullscreen-player-card [data-slot='slider-thumb'],
            .mediacontrols-player-float [data-slot='slider-thumb'] {
                width:44px !important; height:44px !important; }
            .fullscreen-player-card [data-slot='slider-thumb']::before,
            .mediacontrols-player-float [data-slot='slider-thumb']::before {
                width:18px !important; height:18px !important; }
            """;
    private android.widget.LinearLayout musicBox;
    private android.webkit.WebView musicView;
    private boolean musicHalf;
    private boolean musicWantsPanel;
    private long musicTouched;
    private volatile String musicJs = "null";
    private final Runnable musicIdle = this::musicIdle;

    /** Runs on the main thread (FaceView). */
    private String music(String arg) {
        String a = arg.trim();
        if (front != null) {                                // the app's own player
            if (a.equals("open")) return "{\"ok\":" + front.room(true) + ",\"music\":\"open\",\"half\":false}";
            if (a.equals("close")) front.room(false);
            return "{\"ok\":true,\"open\":false,\"half\":false}";
        }
        if (a.equals("open")) {
            if (musicView == null) openMusic();
            else if (landscapeNow && !musicHalf) {
                musicWantsPanel = true;
                syncMusicForLayout();
            } else if (musicHalf && panelNow() != null) {
                panelNow().showMusicPage(musicView, this::closeMusic);
            }
            return "{\"ok\":true,\"music\":\"open\",\"half\":" + musicHalf + "}";
        }
        if (a.equals("close")) {
            closeMusic();
            return "{\"ok\":true,\"music\":\"closed\"}";
        }
        if (a.equals("status")) {
            return "{\"ok\":true,\"open\":" + (musicView != null) + ",\"half\":" + musicHalf
                    + ",\"url\":" + house.owl.nyx.Json.str(musicView == null ? "" : String.valueOf(musicView.getUrl())) + "}";
        }
        if (a.startsWith("js ")) {                          // a test: runs in the page; `result` gives its answer
            if (musicView == null) return "{\"error\":\"music is closed\"}";
            musicJs = "null";
            musicView.evaluateJavascript(a.substring(3), r -> musicJs = r);
            return "{\"ok\":true}";
        }
        if (a.equals("result")) return "{\"ok\":true,\"result\":" + musicJs + "}";
        return "{\"error\":\"music open|close|status|js CODE|result\"}";
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private android.webkit.WebView newMusicWebView() {
        android.webkit.WebView w = new android.webkit.WebView(this);
        android.webkit.WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);                      // MA keeps its sign-in in localStorage
        ws.setDatabaseEnabled(true);
        w.setBackgroundColor(0xFF181818);
        android.webkit.CookieManager.getInstance().setAcceptCookie(true);
        w.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                if (Site.MUSIC_HOSTS.contains(r.getUrl().getHost())) return false;
                Log.i("NyxMusic", "not opening " + r.getUrl());               // the kiosk is not a browser
                return true;
            }

            @Override
            public void onPageFinished(android.webkit.WebView v, String url) {
                if (url != null && url.startsWith(Site.MUSIC_URL)) syncMusicCompactStyle();
            }
        });
        w.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                    Log.w("NyxMusic", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                }
                return true;
            }
        });
        return w;
    }

    /** Apply the compact MA layout only while the page is in the landscape right pane. */
    private void syncMusicCompactStyle() {
        android.webkit.WebView w = musicView;
        if (w == null) return;
        String js;
        if (musicHalf) {
            js = "(function(){var s=document.getElementById('nyx-compact-css');"
                    + "if(!s){s=document.createElement('style');s.id='nyx-compact-css';"
                    + "document.head.appendChild(s);}s.textContent=" + org.json.JSONObject.quote(MUSIC_COMPACT_CSS) + ";})()";
        } else {
            js = "(function(){var s=document.getElementById('nyx-compact-css');if(s)s.remove();})()";
        }
        w.evaluateJavascript(js, null);
    }

    /** Portrait/full-screen frame, with the bar back to Nyx. */
    private android.widget.LinearLayout musicFrame(android.webkit.WebView w) {
        float dp = getResources().getDisplayMetrics().density;
        android.view.WindowInsets wi = root.getRootWindowInsets();
        android.view.DisplayCutout dc = wi == null ? null : wi.getDisplayCutout();
        int top = dc == null ? 0 : dc.getSafeInsetTop();

        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF181818);                 // Music Assistant's own dark background

        android.widget.FrameLayout bar = new android.widget.FrameLayout(this);
        bar.setPadding((int) (14 * dp), top + (int) (6 * dp), (int) (14 * dp), (int) (6 * dp));
        android.widget.TextView back = new android.widget.TextView(this);
        back.setText("‹  Nyx");
        back.setTextColor(0xFF3A3150);
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
        back.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        back.setGravity(android.view.Gravity.CENTER);
        back.setPadding((int) (18 * dp), 0, (int) (22 * dp), 0);
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setColor(0xFFFFF4FA);
        pill.setCornerRadius(22 * dp);
        pill.setStroke((int) (2 * dp), 0xFFE07AB0);
        back.setBackground(pill);
        back.setContentDescription("Back to Nyx");
        back.setOnClickListener(v -> closeMusic());
        bar.addView(back, new android.widget.FrameLayout.LayoutParams(-2, (int) (44 * dp),
                android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        box.addView(bar, new android.widget.LinearLayout.LayoutParams(-1, -2));
        if (w.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) w.getParent()).removeView(w);
        }
        box.addView(w, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
        return box;
    }

    private void openMusic() {
        closeLab();
        if (landscapeNow && clock.on() && clock.show() != house.owl.nyx.face.ClockMode.Show.SPLIT) {
            clock.split(true, SystemClock.uptimeMillis());          // it lives in the panel
            syncClock();
        }
        android.webkit.WebView w = newMusicWebView();
        musicView = w;
        musicHalf = landscapeNow && panelNow() != null;
        musicWantsPanel = musicHalf;
        if (musicHalf) {
            panelNow().showMusicPage(w, this::closeMusic);
        } else {
            musicBox = musicFrame(w);
            root.addView(musicBox, new android.widget.FrameLayout.LayoutParams(-1, -1));
            face.pause();
        }
        musicTouched = SystemClock.uptimeMillis();
        w.loadUrl(Site.MUSIC_URL);
        h.postDelayed(musicIdle, 30_000);
        Log.i("NyxMusic", musicHalf ? "music open in panel" : "music open full screen");
    }

    /** Keep Music Assistant usable across rotation: panel in landscape, full screen in portrait. */
    private void syncMusicForLayout() {
        if (musicView == null) return;
        if (landscapeNow && panelNow() != null) {
            if (musicHalf || !musicWantsPanel) return;
            if (musicBox != null) {
                root.removeView(musicBox);
                musicBox = null;
            }
            detach(musicView);
            musicHalf = true;
            panelNow().showMusicPage(musicView, this::closeMusic);
            syncMusicCompactStyle();
            if (shown.get() == this && labView == null) face.resume();
            Log.i("NyxMusic", "music moved to panel");
        } else if (musicHalf) {
            android.webkit.WebView w = panelNow() == null ? musicView : panelNow().detachMusicPage();
            if (w == null) w = musicView;
            musicHalf = false;
            musicBox = musicFrame(w);
            root.addView(musicBox, new android.widget.FrameLayout.LayoutParams(-1, -1));
            syncMusicCompactStyle();
            face.pause();
            Log.i("NyxMusic", "music moved full screen");
        }
    }

    private void closeMusic() {
        if (musicView == null && musicBox == null) return;
        h.removeCallbacks(musicIdle);
        android.webkit.CookieManager.getInstance().flush();
        if (panelNow() != null) panelNow().closeMusicPage();
        if (musicBox != null) {
            root.removeView(musicBox);
            musicBox = null;
        }
        if (musicView != null) {
            detach(musicView);
            musicView.destroy();
            musicView = null;
        }
        musicHalf = false;
        musicWantsPanel = false;
        hideBars();
        Log.i("NyxMusic", "music closed");
        if (shown.get() == this && labView == null) face.resume();
    }

    /** Left open and untouched: her face comes back (and her night dimming with it). */
    private void musicIdle() {
        if (musicView == null) return;
        if (SystemClock.uptimeMillis() - musicTouched > MUSIC_IDLE_MS) {
            Log.i("NyxMusic", "untouched for " + MUSIC_IDLE_MS / 60_000 + " min");
            closeMusic();
        } else {
            h.postDelayed(musicIdle, 30_000);
        }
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

    /** Orientation and panel test hook: force the activity's layout without restarting it. */
    private String layout(String arg) {
        String a = arg.trim();
        face.reloadLandscapeAllowed();
        if (a.equals("auto") || a.equals("on")) {
            autoPosture = true;
            postureSensor.posture().reset(currentPose);
            if (!FaceView.landscapeAllowed) setPose(house.owl.nyx.face.Posture.Pose.PORTRAIT, "landscape disabled");
        } else if (a.equals("off")) {
            autoPosture = false;
            setPose(house.owl.nyx.face.Posture.Pose.PORTRAIT, "layout off");
        } else if (a.equals("portrait")) {
            autoPosture = false;
            setPose(house.owl.nyx.face.Posture.Pose.PORTRAIT, "command");
        } else if (a.equals("landscape")) {
            autoPosture = false;
            setPose(house.owl.nyx.face.Posture.Pose.LANDSCAPE, "command");
        } else if (!a.equals("status") && !a.isEmpty()) {
            return "{\"error\":\"layout auto|on|off|portrait|landscape|status\"}";
        }
        return layoutStatus();
    }

    private String layoutStatus() {
        return "{\"ok\":true,\"auto\":" + autoPosture
                + ",\"landscape_allowed\":" + FaceView.landscapeAllowed
                + ",\"current\":" + house.owl.nyx.Json.str(currentPose.name())
                + ",\"landscape_view\":" + landscapeNow
                + ",\"sensor_present\":" + postureSensor.present()
                + ",\"posture\":" + house.owl.nyx.Json.str(postureSensor.posture().describe())
                + ",\"last\":" + house.owl.nyx.Json.str(lastPostureReason) + "}";
    }

    /** Test hook: open a landscape panel page without needing a physical tap. */
    private String panel(String arg) {
        house.owl.nyx.face.LandscapePanel p = panelNow();
        if (p == null || !landscapeNow) return "{\"error\":\"not in landscape\"}";
        String a = arg.trim();
        if (a.equals("status")) {
            return "{\"ok\":true,\"page\":" + house.owl.nyx.Json.str(p.pageName()) + "}";
        }
        if (clock.on()) {
            clock.split(true, SystemClock.uptimeMillis());
            syncClock();
        }
        if (a.equals("home")) p.showHomePage();
        else if (a.equals("menu")) p.showMenuPage();
        else if (a.equals("emotes")) p.showEmotesPage();
        else if (a.equals("transcript") || a.equals("chat")) p.showTranscriptPage();
        else if (a.equals("clock") || a.startsWith("clock ")) {
            String tab = a.equals("clock") ? "alarms" : a.substring(6).trim();
            if (!tab.equals("alarms") && !tab.equals("timers") && !tab.equals("stopwatch")) {
                return "{\"error\":\"clock alarms|timers|stopwatch\"}";
            }
            p.openClockPage(tab);
        } else if (a.equals("auto")) p.showAuto();
        else return "{\"error\":\"panel home|auto|menu|emotes|transcript|clock [alarms|timers|stopwatch]\"}";
        return "{\"ok\":true,\"page\":" + house.owl.nyx.Json.str(p.pageName()) + "}";
    }

    private void onPosture(house.owl.nyx.face.Posture.Pose pose, String why) {
        lastPostureReason = why;
        Log.i(Owner.TAG, "posture: " + why);
        if (autoPosture && FaceView.landscapeAllowed) setPose(pose, why);
    }

    private void setPose(house.owl.nyx.face.Posture.Pose pose, String why) {
        if (pose == house.owl.nyx.face.Posture.Pose.LANDSCAPE && !FaceView.landscapeAllowed) return;
        if (pose == currentPose && landscapeNow == (pose == house.owl.nyx.face.Posture.Pose.LANDSCAPE)) return;
        currentPose = pose;
        lastPostureReason = why;
        if (pose == house.owl.nyx.face.Posture.Pose.LANDSCAPE) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            try {
                showLandscape();
            } catch (RuntimeException e) {
                Log.e(Owner.TAG, "showLandscape failed", e);
                throw e;
            }
        } else {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            try {
                showPortrait();
            } catch (RuntimeException e) {
                Log.e(Owner.TAG, "showPortrait failed", e);
                throw e;
            }
        }
        Log.i(Owner.TAG, "layout: " + pose + " (" + why + ")");
    }

    // ------------------------------------------------------------------ alarm clock mode (0.8.50)
    /*
     * The clock (face/ClockFace) instead of her, in landscape: the whole screen, or the left half with its own dark
     * panel beside it after a tap (face/ClockMode decides; docs/alarm-clock-plan.md). FaceView is off screen meanwhile
     * but keeps ticking. The choice is saved, so a restart comes back to it. `nyx face clock on|off|full|split|"tap X Y"|status`.
     */
    private android.content.SharedPreferences prefs() {
        return getSharedPreferences("home", MODE_PRIVATE);
    }

    /** The panel in use: the clock's own in clock mode, else hers. */
    private house.owl.nyx.face.LandscapePanel panelNow() {
        return clock.on() ? clockPanel : landscapePanel;
    }

    private void setClock(boolean on) {
        if (on && (!FaceView.clockAllowed || !FaceView.landscapeAllowed)) return;
        if (on == clock.on()) return;
        closeMusic();
        clock.turn(on);
        prefs().edit().putBoolean("clock", on).apply();
        Log.i("NyxClock", on ? "clock mode" : "Nyx is back");
        if (!on) face.greet();
        if (landscapeNow) showLandscape();
        else if (Site.UPRIGHT_CLOCK) showPortrait();
    }

    // when it comes on by itself (ClockSchedule; the "Automatic clock" page under both menus)

    /** Every few seconds while she's on screen: the schedule's latest moment, once nobody is using the phone. */
    private void scheduleTick() {
        h.postDelayed(scheduleTick, 3000);
        if (!FaceView.clockAllowed || !FaceView.landscapeAllowed) return;
        long now = System.currentTimeMillis();
        Boolean want = schedule.due(now, java.time.ZoneId.systemDefault());
        if (want == null) return;
        if (want != clock.on()) {
            boolean busy = face.engaged() || front != null && front.busy() || musicView != null || labView != null
                    || panelNow() != null && panelNow().held()
                    || SystemClock.uptimeMillis() - musicTouched < SCHEDULE_QUIET_MS && musicTouched > 0;
            if (busy) return;                              // it stays due
            Log.i("NyxClock", "by the schedule: " + (want ? "the clock" : "Nyx"));
            setClock(want);
        }
        schedule.changed(now);
        saveSchedule();
    }

    private static final long SCHEDULE_QUIET_MS = 30_000;

    private void saveSchedule() {
        prefs().edit().putBoolean("auto_on", schedule.on).putInt("auto_from", schedule.from)
                .putInt("auto_to", schedule.to).putLong("auto_handled", schedule.handled).apply();
    }

    private void scheduleChanged() {
        schedule.changed(System.currentTimeMillis());
        saveSchedule();
        if (landscapePanel != null) landscapePanel.refreshAuto();
        if (clockPanel != null) clockPanel.refreshAuto();
    }

    /** The panel beside the clock, there or not, as ClockMode says. */
    private void syncClock() {
        if (clockPanel == null) return;
        boolean split = clock.show() == house.owl.nyx.face.ClockMode.Show.SPLIT;
        boolean was = clockPanel.getVisibility() == android.view.View.VISIBLE;
        if (split == was) return;
        if (!split && musicView != null) closeMusic();
        if (split) {
            clockPanel.showHomePage();                      // always from its menu
            clockPanel.refreshClockMenu(System.currentTimeMillis() / 1000.0);
            clockPanel.setAlpha(0f);
            clockPanel.animate().alpha(1f).setDuration(180).start();
        }
        clockPanel.setVisibility(split ? android.view.View.VISIBLE : android.view.View.GONE);
        face.setClockMenu(split);
    }

    private String clock(String arg) {
        String a = arg.trim();
        long now = SystemClock.uptimeMillis();
        if (a.equals("on") || a.equals("off")) setClock(a.equals("on"));
        else if (a.equals("full") || a.equals("split")) {
            if (clock.show() == house.owl.nyx.face.ClockMode.Show.OFF) return "{\"error\":\"the clock isn't on screen\"}";
            clock.split(a.equals("split"), now);
            syncClock();
        } else if (a.startsWith("auto ")) {                 // auto off | auto HH:MM HH:MM|never
            String[] t = a.substring(5).trim().split("\\s+");
            schedule.on = !t[0].equals("off");
            if (schedule.on) {
                schedule.from = minutes(t[0]);
                schedule.to = t.length < 2 || t[1].equals("never") ? house.owl.nyx.face.ClockSchedule.NEVER : minutes(t[1]);
            }
            scheduleChanged();
        } else if (a.startsWith("tap ")) {                  // tap X Y: a touch on the window there, the way a finger's goes
            String[] xy = a.substring(4).trim().split("\\s+");
            float x = Float.parseFloat(xy[0]), y = Float.parseFloat(xy[1]);
            for (int act : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent e = MotionEvent.obtain(now, now + (act == MotionEvent.ACTION_UP ? 60 : 0), act, x, y, 0);
                dispatchTouchEvent(e);
                e.recycle();
            }
        } else if (!a.isEmpty() && !a.equals("status")) return "{\"error\":\"clock on|off|full|split|auto off|auto HH:MM HH:MM|tap X Y|status\"}";
        return "{\"ok\":true,\"on\":" + clock.on() + ",\"show\":" + house.owl.nyx.Json.str(clock.show().name())
                + ",\"allowed\":" + FaceView.clockAllowed
                + ",\"page\":" + house.owl.nyx.Json.str(clockPanel == null ? "" : clockPanel.pageName())
                + ",\"auto\":" + schedule.on + ",\"auto_from\":" + schedule.from + ",\"auto_to\":" + schedule.to
                + ",\"held\":" + face.alarmsHeld() + ",\"ringing\":" + (ringingOverlay.getVisibility() == android.view.View.VISIBLE)
                + ",\"window_brightness\":" + getWindow().getAttributes().screenBrightness + "}";
    }

    private static int minutes(String hhmm) {
        java.time.LocalTime t = java.time.LocalTime.parse(hhmm);
        return t.getHour() * 60 + t.getMinute();
    }

    private void showClock() {
        if (clockFace == null) {
            clockFace = new house.owl.nyx.face.ClockFace(this, face, () -> {
                clock.tap(SystemClock.uptimeMillis());
                syncClock();
            });
            clockPanel = new house.owl.nyx.face.LandscapePanel(this, face, landscapeActions, true);
        }
        detach(clockFace);
        detach(clockPanel);
        modeHost.removeAllViews();
        clockPanel.setVisibility(android.view.View.GONE);
        android.widget.LinearLayout split = new android.widget.LinearLayout(this);
        split.setOrientation(landscapeNow ? android.widget.LinearLayout.HORIZONTAL : android.widget.LinearLayout.VERTICAL);
        split.setBackgroundColor(0xFF000000);
        split.addView(clockFace, half());
        split.addView(clockPanel, half());
        modeHost.addView(split, new android.widget.FrameLayout.LayoutParams(-1, -1));
        face.setWaistUp(false);
        face.setClock(clockFace);
        face.setClockMenu(false);
        if (nightOverlay != null) nightOverlay.setDim(0);
        if (musicView != null && musicWantsPanel) {         // it began in the panel: back beside the clock
            clock.split(true, SystemClock.uptimeMillis());
            syncClock();
        }
        syncMusicForLayout();
        syncAlarmOverlay();
        hideBars();
    }

    private final house.owl.nyx.face.LandscapePanel.Actions landscapeActions =
            new house.owl.nyx.face.LandscapePanel.Actions() {
                @Override
                public void music(boolean open) {
                    HomeActivity.this.music(open ? "open" : "close");
                }

                @Override
                public void clock(boolean on) {
                    setClock(on);
                }

                @Override
                public house.owl.nyx.face.ClockSchedule schedule() {
                    return schedule;
                }

                @Override
                public Runnable leave() {
                    return front == null ? null : () -> Site.leave(HomeActivity.this);
                }

                @Override
                public void scheduleChanged() {
                    HomeActivity.this.scheduleChanged();
                }
            };

    private void showPortrait() {
        landscapeNow = false;
        closeSheet();
        clock.rotate(Site.UPRIGHT_CLOCK);
        if (front != null) front.arrange(false, clock.on());
        if (Site.UPRIGHT_CLOCK && clock.on()) {
            detach(face);
            showClock();
            return;
        }
        face.setClock(null);
        face.setWaistUp(false);
        detach(face);
        modeHost.removeAllViews();
        modeHost.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
        if (nightOverlay != null) nightOverlay.setDim(0);
        syncMusicForLayout();
        syncAlarmOverlay();
        hideBars();
    }

    private void showLandscape() {
        landscapeNow = true;
        closeSheet();
        clock.rotate(true);
        if (front != null) front.arrange(true, clock.on());
        detach(face);
        if (clock.on()) {
            showClock();
            return;
        }
        face.setClock(null);
        if (landscapePanel != null) detach(landscapePanel);
        modeHost.removeAllViews();
        android.widget.LinearLayout split = new android.widget.LinearLayout(this);
        split.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        android.widget.FrameLayout left = new android.widget.FrameLayout(this);
        left.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
        split.addView(left, new android.widget.LinearLayout.LayoutParams(0, -1, 1f));
        if (front != null) {
            split.setBackgroundColor(0xFF1F1830);
            split.addView(new android.view.View(this), new android.widget.LinearLayout.LayoutParams(0, -1, 1f));
        } else {
            if (landscapePanel == null) {
                landscapePanel = new house.owl.nyx.face.LandscapePanel(this, face, landscapeActions);
            }
            split.addView(landscapePanel, new android.widget.LinearLayout.LayoutParams(0, -1, 1f));
        }
        modeHost.addView(split, new android.widget.FrameLayout.LayoutParams(-1, -1));
        face.setWaistUp(true);
        if (nightOverlay != null) nightOverlay.setDim(0);
        syncMusicForLayout();
        syncAlarmOverlay();
        hideBars();
    }

    /** Half of the clock and its menu: side by side, or the one above the other. */
    private android.widget.LinearLayout.LayoutParams half() {
        return landscapeNow ? new android.widget.LinearLayout.LayoutParams(0, -1, 1f) : new android.widget.LinearLayout.LayoutParams(-1, 0, 1f);
    }

    /** One page of her side menu for the app's bar: on the right beside her, or over her when the phone is upright. */
    private void page(java.util.function.Consumer<house.owl.nyx.face.LandscapePanel> open) {
        if (landscapePanel == null) landscapePanel = new house.owl.nyx.face.LandscapePanel(this, face, landscapeActions);
        closeSheet();
        detach(landscapePanel);
        landscapePanel.setHome(this::closeSheet);
        sheet = new android.widget.FrameLayout(this);
        sheet.setClickable(true);
        sheet.setBackgroundColor(landscapeNow ? 0 : 0x99140F20);
        sheet.setOnClickListener(v -> closeSheet());
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        sheet.addView(landscapePanel, landscapeNow ? new android.widget.FrameLayout.LayoutParams(m.widthPixels / 2, -1, android.view.Gravity.END)
                : new android.widget.FrameLayout.LayoutParams(-1, m.heightPixels * 3 / 5, android.view.Gravity.BOTTOM));
        root.addView(sheet, root.indexOfChild(front.view()) + 1, new android.widget.FrameLayout.LayoutParams(-1, -1));
        open.accept(landscapePanel);
        touched = SystemClock.uptimeMillis();
        h.postDelayed(sheetIdle, 5000);
    }

    private long touched;
    private final Runnable sheetIdle = this::sheetIdle;

    /** Left open and untouched it goes, as the clock's menu does. */
    private void sheetIdle() {
        if (sheet == null) return;
        if (!landscapePanel.held() && SystemClock.uptimeMillis() - touched > 45_000) closeSheet();
        else h.postDelayed(sheetIdle, 5000);
    }

    private void closeSheet() {
        h.removeCallbacks(sheetIdle);
        if (sheet == null) return;
        root.removeView(sheet);
        sheet.removeAllViews();
        sheet = null;
        face.closeAlarms();
    }

    private static void detach(android.view.View v) {
        if (v != null && v.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) v.getParent()).removeView(v);
        }
    }

    private void syncAlarmOverlay() {
        if (ringingOverlay != null) ringingOverlay.sync();
        if (front != null && ringingOverlay != null && ringingOverlay.getVisibility() == android.view.View.VISIBLE) {
            front.clear();
            closeSheet();
        }
    }
}
