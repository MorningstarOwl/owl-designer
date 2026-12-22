package house.owl.nyx.face;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import house.owl.nyx.R;
import house.owl.nyx.voice.Conductor;
import house.owl.nyx.voice.Transcript;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The right half of landscape mode. Native controls, so touches, scrolling and text behave like Android rather
 * than like another canvas-drawn menu.
 *
 * Pages: home (Menu / Chat transcript), menu, emotes, transcript, clock. The clock is the same AlarmUi the
 * portrait face uses; the transcript is the conductor's completed turns. The panel keeps its state when it is
 * detached for portrait, so rotating back does not lose a page or a scroll position.
 */
public final class LandscapePanel extends FrameLayout {
    public interface Actions {
        void music(boolean open);
    }

    private static final int INK = 0xFF3A3150, SOFT = 0xFF8A7F99, CARD = 0xFFFFFFFF,
            PINK = 0xFFE07AB0, PALE = 0xFFF3E8F4, WHITE = 0xFFFFFFFF, BG = 0xFFFFF4FA;

    private static final int[] BUBBLE_COLORS = {0xFFF29BC0, 0xFFB9A0E3, 0xFFFFAB82,
            0xFF7FC9BB, 0xFF80B9E8, 0xFFE78CAD, 0xFFB49AE2, 0xFFF2A3C0};

    private final FaceView face;
    private final Actions actions;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final FrameLayout host = new FrameLayout(getContext());
    private final List<Transcript.Entry> entries = new ArrayList<>();
    private final Set<String> entryIds = new HashSet<>();
    private final Transcript.Listener turnListener = this::appendEntry;

    private TextView captionView;
    private final List<TextView> statusViews = new ArrayList<>();
    private View homePage, menuPage, emotePage, transcriptPage;
    private View musicPage;
    private android.webkit.WebView musicWebView;
    private View musicControlsPage, musicBrowsePage;
    private TextView musicControlsTab, musicBrowseTab, musicStatus, playerPicker;
    private TextView musicTitle, musicArtist, musicState, musicElapsed, musicDuration, volumeLabel, playButton, powerButton;
    private ImageView albumArt;
    private ProgressBar trackProgress;
    private SeekBar volume;
    private final ExecutorService musicExec = Executors.newSingleThreadExecutor();
    private final ExecutorService musicArtExec = Executors.newSingleThreadExecutor();
    private final AtomicBoolean musicRefreshing = new AtomicBoolean();
    private final List<MusicPlayer> musicPlayers = new ArrayList<>();
    private String selectedPlayer;
    private String loadedArt = "";
    private boolean musicPolling, volumeDragging;

    private final Runnable musicTick = new Runnable() {
        @Override
        public void run() {
            if (!musicPolling) return;
            refreshMusic();
            h.postDelayed(this, 2000);
        }
    };

    private static final class MusicPlayer {
        String id, name, state, title, artist, image, activeSource = "", syncedTo = "";
        int volume;
        boolean powered, muted;
        double elapsed, duration;
        final List<String> groupMembers = new ArrayList<>();
        int groupSize = 1;
    }

    private interface PlayerCall {
        void run(String playerId) throws Exception;
    }
    private LinearLayout transcriptList;
    private ScrollView transcriptScroll;
    private ClockView clockView;
    private String page = "home";
    private boolean transcriptLoaded;

    public LandscapePanel(Context c, FaceView face, Actions actions) {
        super(c);
        this.face = face;
        this.actions = actions;
        setBackgroundColor(BG);
        addView(host, new FrameLayout.LayoutParams(-1, -1));
        homePage = buildHome();
        menuPage = buildMenu();
        emotePage = buildEmotes();
        transcriptPage = buildTranscript();
        show(homePage, "home");
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif" + (bold ? "-medium" : ""),
                bold ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** A soft press scale for the launcher bubbles; clicks still go to the normal listener. */
    private void press(View v) {
        v.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            }
            return false;
        });
    }

    /** An app-launcher bubble: pastel squircle card, round coloured icon, label and a little caption. */
    private View appBubble(int iconRes, String label, String subtitle, int color, OnClickListener click) {
        LinearLayout b = new LinearLayout(getContext());
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        b.setPadding((int) dp(8), (int) dp(10), (int) dp(8), (int) dp(10));
        GradientDrawable card = rounded(CARD, 24);
        card.setStroke((int) dp(1), 0xFFF0DFEC);
        b.setBackground(card);
        b.setClipToOutline(true);
        b.setForeground(new RippleDrawable(ColorStateList.valueOf(0x22E07AB0), null, card));
        b.setElevation(dp(1));
        b.setOnClickListener(click);
        b.setContentDescription(label + ". " + subtitle);
        press(b);

        FrameLayout bubble = new FrameLayout(getContext());
        bubble.setBackground(oval(color));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams((int) dp(64), (int) dp(64));
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        b.addView(bubble, bp);
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        bubble.addView(icon, new FrameLayout.LayoutParams((int) dp(38), (int) dp(38), Gravity.CENTER));

        TextView name = text(label, 14, INK, true);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, (int) dp(7), 0, 0);
        b.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = text(subtitle, 11, SOFT, false);
        sub.setGravity(Gravity.CENTER);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        b.addView(sub, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private void addBubbleRow(LinearLayout parent, View... bubbles) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : bubbles) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins((int) dp(5), (int) dp(5), (int) dp(5), (int) dp(5));
            row.addView(v, lp);
        }
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView button(String label, OnClickListener click) {
        TextView b = text(label, 17, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight((int) dp(54));
        b.setPadding((int) dp(16), (int) dp(12), (int) dp(16), (int) dp(12));
        GradientDrawable bg = rounded(CARD, 18);
        bg.setStroke((int) dp(1), 0xFFF0DFEC);
        b.setBackground(bg);
        b.setForeground(new RippleDrawable(ColorStateList.valueOf(0x22E07AB0), null, bg));
        b.setOnClickListener(click);
        b.setClickable(true);
        press(b);
        return b;
    }

    private TextView smallButton(String label, OnClickListener click) {
        TextView b = button(label, click);
        b.setTextSize(13);
        b.setMinHeight((int) dp(38));
        b.setPadding((int) dp(10), (int) dp(6), (int) dp(10), (int) dp(6));
        return b;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins((int) dp(12), (int) dp(6), (int) dp(12), (int) dp(6));
        return lp;
    }

    private View header(String title, String backLabel, Runnable back) {
        LinearLayout bar = new LinearLayout(getContext());
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) dp(12), (int) dp(10), (int) dp(12), (int) dp(6));
        if (back != null) {
            TextView b = text("‹ " + backLabel, 16, PINK, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding((int) dp(12), (int) dp(8), (int) dp(16), (int) dp(8));
            b.setBackground(rounded(PALE, 20));
            b.setOnClickListener(v -> back.run());
            bar.addView(b, new LinearLayout.LayoutParams(-2, -2));
        }
        TextView t = text(title, 22, INK, true);
        t.setPadding((int) dp(10), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView status = text("", 12, SOFT, false);
        status.setGravity(Gravity.END);
        status.setMaxLines(1);
        status.setEllipsize(TextUtils.TruncateAt.END);
        statusViews.add(status);
        bar.addView(status, new LinearLayout.LayoutParams(-2, -2));
        return bar;
    }

    private View buildHome() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Nyx ♡", null, null));
        captionView = text("Tap Nyx to talk, or open the chat.", 18, INK, false);
        captionView.setPadding((int) dp(18), (int) dp(16), (int) dp(18), (int) dp(16));
        captionView.setMaxLines(5);
        captionView.setEllipsize(TextUtils.TruncateAt.END);
        GradientDrawable card = rounded(CARD, 22);
        card.setStroke((int) dp(1), 0xFFF0DFEC);
        captionView.setBackground(card);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, 0, 1f);
        cp.setMargins((int) dp(14), (int) dp(8), (int) dp(14), (int) dp(8));
        page.addView(captionView, cp);

        View menu = appBubble(R.drawable.ic_nyx_menu, "Menu", "all the little things",
                BUBBLE_COLORS[6], v -> show(menuPage, "menu"));
        View chat = appBubble(R.drawable.ic_nyx_chat, "Chat", "our conversation",
                BUBBLE_COLORS[5], v -> showTranscript());
        addBubbleRow(page, menu, chat);
        return page;
    }

    private View buildMenu() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Menu", "Nyx", () -> show(homePage, "home")));
        LinearLayout items = new LinearLayout(getContext());
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding((int) dp(6), (int) dp(4), (int) dp(6), (int) dp(10));
        addBubbleRow(items,
                appBubble(R.drawable.ic_nyx_emotes, "Emotes", "faces & poses",
                        BUBBLE_COLORS[0], v -> showEmotes()),
                appBubble(R.drawable.ic_nyx_music, "Music Assistant", "listen together",
                        BUBBLE_COLORS[1], v -> actions.music(true)),
                appBubble(R.drawable.ic_nyx_alarm, "Alarms", "wake up gently",
                        BUBBLE_COLORS[2], v -> openClock(AlarmUi.ALARMS)));
        addBubbleRow(items,
                appBubble(R.drawable.ic_nyx_timer, "Timers", "count it down",
                        BUBBLE_COLORS[3], v -> openClock(AlarmUi.TIMERS)),
                appBubble(R.drawable.ic_nyx_stopwatch, "Stopwatch", "lap the moment",
                        BUBBLE_COLORS[4], v -> openClock(AlarmUi.STOPWATCH)),
                appBubble(R.drawable.ic_nyx_chat, "Chat", "our conversation",
                        BUBBLE_COLORS[5], v -> showTranscript()));
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.addView(items);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private View buildEmotes() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Emotes", "Menu", () -> show(menuPage, "menu")));
        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("list");
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void showEmotes() {
        show(emotePage, "emotes");
        LinearLayout list = (LinearLayout) emotePage.findViewWithTag("list");
        if (list == null) return;
        list.removeAllViews();
        String playing = face.playingEmote();
        if (!playing.isEmpty()) {
            list.addView(button("Stop: " + playing, v -> {
                face.stopEmote();
                showEmotes();
            }), buttonParams());
        }
        for (String[] e : face.emoteChoices()) {
            String scene = e[0], label = e.length > 1 ? e[1] : e[0];
            TextView b = button((scene.equals(playing) ? "♪ " : "") + label, v -> {
                face.playEmote(scene);
                showEmotes();
            });
            list.addView(b, buttonParams());
        }
        if (list.getChildCount() == 0) {
            TextView empty = text("No emotes are available in this outfit.", 17, SOFT, false);
            empty.setPadding((int) dp(18), (int) dp(18), (int) dp(18), (int) dp(18));
            list.addView(empty);
        }
    }

    private View buildTranscript() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Chat transcript", "Nyx", () -> show(homePage, "home")));
        transcriptList = new LinearLayout(getContext());
        transcriptList.setOrientation(LinearLayout.VERTICAL);
        transcriptList.setPadding((int) dp(10), (int) dp(4), (int) dp(10), (int) dp(16));
        transcriptScroll = new ScrollView(getContext());
        transcriptScroll.setFillViewport(true);
        transcriptScroll.addView(transcriptList);
        page.addView(transcriptScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void showTranscript() {
        show(transcriptPage, "transcript");
        Conductor c = Conductor.get();
        if (c != null) c.addTranscriptListener(turnListener);
        if (!transcriptLoaded || (entries.isEmpty() && c != null)) {
            transcriptLoaded = true;
            Thread t = new Thread(this::loadTranscript, "nyx-transcript");
            t.setDaemon(true);
            t.start();
        } else {
            renderTranscript();
        }
    }

    private void loadTranscript() {
        Conductor c = Conductor.get();
        if (c == null) {
            h.post(() -> transcriptLoaded = false);
            return;
        }
        List<Transcript.Entry> loaded = Transcript.parseTurns(c.recentTurns(100));
        h.post(() -> {
            for (Transcript.Entry e : loaded) addEntry(e, false);
            renderTranscript();
        });
    }

    private void appendEntry(Transcript.Entry e) {
        h.post(() -> {
            addEntry(e, true);
            if ("transcript".equals(page)) renderTranscript(false);
        });
    }

    private void addEntry(Transcript.Entry e, boolean live) {
        if (e == null || e.empty() || entryIds.contains(e.id())) return;
        entryIds.add(e.id());
        entries.add(e);
        // The file is a bounded log; keep the panel bounded too.
        while (entries.size() > 120) {
            Transcript.Entry gone = entries.remove(0);
            entryIds.remove(gone.id());
        }
    }

    private void renderTranscript() {
        renderTranscript(true);
    }

    private void renderTranscript(boolean follow) {
        int oldY = transcriptScroll == null ? 0 : transcriptScroll.getScrollY();
        boolean atBottom = transcriptScroll == null || !transcriptScroll.canScrollVertically(1);
        transcriptList.removeAllViews();
        if (entries.isEmpty()) {
            TextView empty = text("No conversation yet. Say “Hey Nyx” or tap her to talk.",
                    17, SOFT, false);
            empty.setPadding((int) dp(18), (int) dp(22), (int) dp(18), (int) dp(22));
            transcriptList.addView(empty);
            return;
        }
        DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
        for (Transcript.Entry e : entries) {
            if (!e.user.isEmpty()) bubble(e.user, "text".equals(e.why) ? "You (typed)" : "You", e.at, true, time);
            if (!e.nyx.isEmpty()) bubble(e.nyx, "Nyx", e.at, false, time);
        }
        transcriptScroll.post(() -> {
            if (follow || atBottom) scrollToBottom();
            else transcriptScroll.scrollTo(0, oldY);
        });
    }

    private void scrollToBottom() {
        if (transcriptScroll == null) return;
        transcriptScroll.post(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN));
        transcriptScroll.postDelayed(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN), 120);
    }

    private void bubble(String words, String who, long at, boolean user, DateFormat time) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) dp(14), (int) dp(10), (int) dp(14), (int) dp(10));
        box.setBackground(rounded(user ? PALE : CARD, 16));
        TextView meta = text(who + " · " + time.format(new Date(at)), 12, SOFT, false);
        TextView body = text(words, 17, INK, false);
        body.setPadding(0, (int) dp(3), 0, 0);
        box.addView(meta);
        box.addView(body);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(user ? (int) dp(34) : 0, (int) dp(5), user ? 0 : (int) dp(34), (int) dp(5));
        transcriptList.addView(box, lp);
    }

    // ------------------------------------------------------------------ live face state

    public void setCaption(String heard, String caption) {
        if (captionView == null) return;
        String text = heard == null || heard.isEmpty() ? "" : "You: " + heard;
        if (caption != null && !caption.isEmpty()) {
            if (!text.isEmpty()) text += "\n";
            text += "Nyx: " + caption;
        }
        captionView.setText(text.isEmpty() ? "Tap Nyx to talk, or open the chat." : text);
    }

    public void setStatus(String clock, String weather, String mood, boolean night) {
        String s = clock == null ? "" : clock;
        if (weather != null && !weather.isEmpty()) s += "  " + weather;
        if (mood != null && !mood.isEmpty()) s += "  ·  " + mood;
        for (TextView v : statusViews) v.setText(s);
    }

    public void alarmsChanged() {
        h.post(() -> {
            if ("clock".equals(page) && (face.alarmUi() == null || !face.alarmUi().open)) {
                show(homePage, "home");
            } else if (clockView != null) {
                clockView.invalidate();
            }
        });
    }

    // ------------------------------------------------------------------ clock page

    private void openClock(String tab) {
        AlarmUi alarms = face.alarmUi();
        if (alarms == null) return;
        alarms.show(tab, System.currentTimeMillis() / 1000.0);
        if (clockView == null) clockView = new ClockView(getContext(), face);
        show(clockView, "clock");
    }

    /** AlarmUi's drawing and touches, hosted in this panel instead of in the portrait face. */
    private static final class ClockView extends View {
        private final FaceView face;

        ClockView(Context c, FaceView face) {
            super(c);
            this.face = face;
            setBackgroundColor(BG);
            setClickable(true);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            AlarmUi a = face.alarmUi();
            if (a == null) return;
            a.drawScreenOnly(c, System.currentTimeMillis() / 1000.0, getWidth(), getHeight(), 0);
            postInvalidateDelayed(250);                        // countdown, stopwatch and auto-close
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            AlarmUi a = face.alarmUi();
            if (a == null) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    a.down(e.getX(), e.getY());
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    a.up(e.getX(), e.getY(), System.currentTimeMillis() / 1000.0);
                    postInvalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    // ------------------------------------------------------------------ Music Assistant page

    private TextView musicTab(String label, OnClickListener click) {
        TextView t = text(label, 14, INK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding((int) dp(10), (int) dp(8), (int) dp(10), (int) dp(8));
        t.setOnClickListener(click);
        return t;
    }

    private void styleMusicTab(TextView tab, boolean selected) {
        tab.setBackground(selected ? rounded(PINK, 16) : null);
        tab.setTextColor(selected ? WHITE : INK);
    }

    private void showMusicTab(boolean controls) {
        if (musicControlsPage == null || musicBrowsePage == null) return;
        musicControlsPage.setVisibility(controls ? VISIBLE : GONE);
        musicBrowsePage.setVisibility(controls ? GONE : VISIBLE);
        styleMusicTab(musicControlsTab, controls);
        styleMusicTab(musicBrowseTab, !controls);
        if (controls) startMusicPolling();
        else stopMusicPolling();
    }

    private View buildMusicBrowse(android.webkit.WebView webView) {
        FrameLayout card = new FrameLayout(getContext());
        card.setBackground(rounded(0xFF181818, 24));
        card.setClipToOutline(true);
        if (webView.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) webView.getParent()).removeView(webView);
        }
        card.addView(webView, new FrameLayout.LayoutParams(-1, -1));
        return card;
    }

    private TextView roundControl(String glyph, float sizeDp, int bg, int fg, float sp,
                                  OnClickListener click) {
        TextView b = text(glyph, sp, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(oval(bg));
        b.setOnClickListener(click);
        b.setContentDescription(glyph);
        press(b);
        return b;
    }

    private View buildMusicControls() {
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) dp(12), (int) dp(6), (int) dp(12), (int) dp(8));
        scroll.addView(box, new FrameLayout.LayoutParams(-1, -2));

        musicStatus = text("Connecting to Music Assistant…", 13, SOFT, false);
        musicStatus.setPadding(0, 0, 0, (int) dp(6));
        box.addView(musicStatus);
        playerPicker = text("Choose a player ▾", 15, INK, true);
        playerPicker.setGravity(Gravity.CENTER);
        playerPicker.setPadding((int) dp(12), (int) dp(8), (int) dp(12), (int) dp(8));
        playerPicker.setBackground(rounded(PALE, 18));
        playerPicker.setOnClickListener(v -> cyclePlayer());
        LinearLayout playerRow = new LinearLayout(getContext());
        playerRow.setOrientation(LinearLayout.HORIZONTAL);
        playerRow.setGravity(Gravity.CENTER_VERTICAL);
        playerRow.addView(playerPicker, new LinearLayout.LayoutParams(0, -2, 1f));
        powerButton = smallButton("Power", v -> {
            MusicPlayer p = selected();
            if (p != null) sendPlayer(id -> MusicAssistant.power(id, !p.powered));
        });
        TextView refresh = smallButton("↻", v -> refreshMusic());
        LinearLayout.LayoutParams powerLp = new LinearLayout.LayoutParams(-2, -2);
        powerLp.setMargins((int) dp(6), 0, 0, 0);
        playerRow.addView(powerButton, powerLp);
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(-2, -2);
        refreshLp.setMargins((int) dp(6), 0, 0, 0);
        playerRow.addView(refresh, refreshLp);
        box.addView(playerRow, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding((int) dp(10), (int) dp(10), (int) dp(10), (int) dp(10));
        GradientDrawable cardBg = rounded(CARD, 24);
        cardBg.setStroke((int) dp(1), 0xFFF0DFEC);
        card.setBackground(cardBg);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.setMargins(0, (int) dp(8), 0, 0);
        box.addView(card, cp);

        LinearLayout now = new LinearLayout(getContext());
        now.setOrientation(LinearLayout.HORIZONTAL);
        now.setGravity(Gravity.CENTER_VERTICAL);
        albumArt = new ImageView(getContext());
        albumArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        albumArt.setBackground(rounded(PALE, 18));
        albumArt.setClipToOutline(true);
        now.addView(albumArt, new LinearLayout.LayoutParams((int) dp(52), (int) dp(52)));
        LinearLayout names = new LinearLayout(getContext());
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding((int) dp(10), 0, 0, 0);
        musicTitle = text("Nothing playing", 15, INK, true);
        musicTitle.setMaxLines(2);
        musicTitle.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(musicTitle);
        musicArtist = text("", 13, SOFT, false);
        musicArtist.setMaxLines(1);
        musicArtist.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(musicArtist);
        musicState = text("", 11, PINK, true);
        musicState.setPadding(0, (int) dp(2), 0, 0);
        names.addView(musicState);
        now.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(now);

        trackProgress = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        trackProgress.setMax(1000);
        trackProgress.setProgressTintList(ColorStateList.valueOf(PINK));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, (int) dp(6));
        pp.setMargins(0, (int) dp(8), 0, 0);
        card.addView(trackProgress, pp);
        LinearLayout times = new LinearLayout(getContext());
        times.setOrientation(LinearLayout.HORIZONTAL);
        musicElapsed = text("0:00", 11, SOFT, false);
        musicDuration = text("0:00", 11, SOFT, false);
        musicDuration.setGravity(Gravity.END);
        times.addView(musicElapsed, new LinearLayout.LayoutParams(0, -2, 1f));
        times.addView(musicDuration, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(times);

        LinearLayout controls = new LinearLayout(getContext());
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, (int) dp(8), 0, (int) dp(6));
        TextView previous = roundControl("⏮", 44, PALE, INK, 17,
                v -> sendPlayer(id -> MusicAssistant.previous(id)));
        playButton = roundControl("▶", 56, PINK, WHITE, 24,
                v -> sendPlayer(id -> MusicAssistant.playPause(id)));
        playButton.setContentDescription("Play or pause");
        TextView next = roundControl("⏭", 44, PALE, INK, 17,
                v -> sendPlayer(id -> MusicAssistant.next(id)));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams((int) dp(44), (int) dp(44));
        prevLp.setMargins(0, 0, (int) dp(12), 0);
        controls.addView(previous, prevLp);
        controls.addView(playButton, new LinearLayout.LayoutParams((int) dp(56), (int) dp(56)));
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams((int) dp(44), (int) dp(44));
        nextLp.setMargins((int) dp(12), 0, 0, 0);
        controls.addView(next, nextLp);
        box.addView(controls);

        LinearLayout volCard = new LinearLayout(getContext());
        volCard.setOrientation(LinearLayout.VERTICAL);
        volCard.setPadding((int) dp(14), (int) dp(10), (int) dp(14), (int) dp(10));
        volCard.setBackground(rounded(CARD, 22));
        LinearLayout volHead = new LinearLayout(getContext());
        volHead.setOrientation(LinearLayout.HORIZONTAL);
        TextView volName = text("Volume", 14, INK, true);
        volumeLabel = text("—", 14, SOFT, false);
        volumeLabel.setGravity(Gravity.END);
        volHead.addView(volName, new LinearLayout.LayoutParams(0, -2, 1f));
        volHead.addView(volumeLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        volCard.addView(volHead);
        volume = new SeekBar(getContext());
        volume.setMax(100);
        volume.setProgressTintList(ColorStateList.valueOf(PINK));
        volume.setThumbTintList(ColorStateList.valueOf(PINK));
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                volumeLabel.setText(progress + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                volumeDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                volumeDragging = false;
                int level = seekBar.getProgress();
                sendPlayer(id -> MusicAssistant.volume(id, level));
            }
        });
        volCard.addView(volume);
        box.addView(volCard);
        return scroll;
    }

    /** Host the same Music Assistant WebView in the panel, leaving Nyx visible in the other half. */
    public void showMusicPage(android.webkit.WebView webView, Runnable close) {
        if (musicWebView != webView) {
            musicWebView = webView;
            LinearLayout page = new LinearLayout(getContext());
            page.setOrientation(LinearLayout.VERTICAL);
            page.addView(header("Music Assistant", "Nyx", close));
            LinearLayout tabs = new LinearLayout(getContext());
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setPadding((int) dp(4), (int) dp(4), (int) dp(4), (int) dp(4));
            tabs.setBackground(rounded(PALE, 20));
            musicControlsTab = musicTab("Controls", v -> showMusicTab(true));
            musicBrowseTab = musicTab("Browse", v -> showMusicTab(false));
            tabs.addView(musicControlsTab, new LinearLayout.LayoutParams(0, -2, 1f));
            tabs.addView(musicBrowseTab, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.setMargins((int) dp(12), (int) dp(4), (int) dp(12), (int) dp(4));
            page.addView(tabs, tp);

            FrameLayout content = new FrameLayout(getContext());
            musicControlsPage = buildMusicControls();
            musicBrowsePage = buildMusicBrowse(webView);
            content.addView(musicControlsPage, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-1, -1);
            bp.setMargins((int) dp(8), (int) dp(4), (int) dp(8), (int) dp(10));
            content.addView(musicBrowsePage, bp);
            page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
            musicPage = page;
            loadedArt = "";
            showMusicTab(true);
        }
        show(musicPage, "music");
        if (MusicAssistant.ready()) startMusicPolling();
    }

    public void musicReady() {
        h.post(() -> {
            if (musicStatus != null) {
                musicStatus.setText("Connected to Music Assistant");
                musicStatus.setVisibility(GONE);
            }
            if ("music".equals(page)) startMusicPolling();
        });
    }

    public boolean hasMusicPage() {
        return musicPage != null;
    }

    /** Remove and return the WebView, e.g. so it can be reused full-screen after a rotation. */
    public android.webkit.WebView detachMusicPage() {
        stopMusicPolling();
        android.webkit.WebView w = musicWebView;
        if (w != null && w.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) w.getParent()).removeView(w);
        }
        if (musicPage != null && musicPage.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) musicPage.getParent()).removeView(musicPage);
        }
        musicPage = null;
        musicWebView = null;
        if ("music".equals(page)) show(homePage, "home");
        return w;
    }

    public void closeMusicPage() {
        detachMusicPage();
    }

    // ------------------------------------------------------------------ music controls

    private void startMusicPolling() {
        if (musicControlsPage == null || musicControlsPage.getVisibility() != VISIBLE) return;
        if (musicPolling) return;
        musicPolling = true;
        h.removeCallbacks(musicTick);
        h.post(musicTick);
    }

    private void stopMusicPolling() {
        musicPolling = false;
        h.removeCallbacks(musicTick);
    }

    private MusicPlayer selected() {
        for (MusicPlayer p : musicPlayers) if (p.id.equals(selectedPlayer)) return p;
        return null;
    }

    private void cyclePlayer() {
        if (musicPlayers.isEmpty()) return;
        int at = 0;
        for (int i = 0; i < musicPlayers.size(); i++) {
            if (musicPlayers.get(i).id.equals(selectedPlayer)) {
                at = (i + 1) % musicPlayers.size();
                break;
            }
        }
        selectedPlayer = musicPlayers.get(at).id;
        loadedArt = "";
        refreshMusic();
    }

    private void refreshMusic() {
        if (!MusicAssistant.ready()) {
            if (musicStatus != null) {
                musicStatus.setVisibility(VISIBLE);
                musicStatus.setText("Open Browse and sign in to Music Assistant.");
            }
            return;
        }
        if (!musicRefreshing.compareAndSet(false, true)) return;
        musicExec.execute(() -> {
            try {
                org.json.JSONArray arr = MusicAssistant.players();
                List<MusicPlayer> all = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject p = arr.optJSONObject(i);
                    if (p == null || !p.optBoolean("available", false)
                            || p.optBoolean("hide_in_ui", false)) continue;
                    String state = p.optString("state", "idle");
                    if (p.isNull("volume_control") && !state.equals("playing")) continue;
                    MusicPlayer m = new MusicPlayer();
                    m.id = p.optString("player_id");
                    m.name = p.optString("display_name", p.optString("name", "Player"));
                    m.state = state;
                    m.activeSource = p.optString("active_source", m.id);
                    m.syncedTo = p.optString("synced_to", "");
                    m.volume = p.isNull("volume_level") ? 0 : p.optInt("volume_level", 0);
                    m.muted = p.optBoolean("volume_muted", false);
                    m.powered = p.optBoolean("powered", true);
                    org.json.JSONArray gm = p.optJSONArray("group_members");
                    if (gm != null) {
                        for (int j = 0; j < gm.length(); j++) {
                            String id = gm.optString(j, "");
                            if (!id.isEmpty()) m.groupMembers.add(id);
                        }
                    }
                    m.groupSize = Math.max(1, m.groupMembers.size());
                    org.json.JSONObject media = p.optJSONObject("current_media");
                    m.title = media == null ? "" : media.optString("title", "");
                    m.artist = media == null ? "" : media.optString("artist", "");
                    m.image = media == null ? "" : media.optString("image_url", "");
                    m.duration = media == null ? 0 : media.optDouble("duration", 0);
                    m.elapsed = p.optDouble("elapsed_time",
                            media == null ? 0 : media.optDouble("elapsed_time", 0));
                    if (m.title.isEmpty()) m.title = "Nothing playing";
                    all.add(m);
                }
                List<MusicPlayer> list = new ArrayList<>();
                for (MusicPlayer m : all) {
                    boolean member = false;
                    for (MusicPlayer leader : all) {
                        if (!leader.id.equals(m.id) && leader.groupMembers.contains(m.id)) {
                            member = true;
                            break;
                        }
                        boolean routed = !m.activeSource.isEmpty() && !m.activeSource.equals(m.id)
                                && leader.id.equals(m.activeSource);
                        boolean synced = !m.syncedTo.isEmpty() && !m.syncedTo.equals(m.id)
                                && leader.id.equals(m.syncedTo);
                        if (routed || synced) member = true;
                    }
                    // A grouped member must not receive its own volume/power/transport commands:
                    // MA treats those as a request to leave the group and play its own queue.
                    if (!member) list.add(m);
                }
                h.post(() -> {
                    musicRefreshing.set(false);
                    updateMusicPlayers(list);
                });
            } catch (Exception e) {
                h.post(() -> {
                    musicRefreshing.set(false);
                    if (musicStatus != null) {
                        musicStatus.setVisibility(VISIBLE);
                        musicStatus.setText("Can't reach Music Assistant.");
                    }
                });
            }
        });
    }

    private void updateMusicPlayers(List<MusicPlayer> list) {
        musicPlayers.clear();
        musicPlayers.addAll(list);
        if (musicPlayers.isEmpty()) {
            if (playerPicker != null) playerPicker.setText("No players available");
            if (musicStatus != null) {
                musicStatus.setVisibility(VISIBLE);
                musicStatus.setText("No Music Assistant players found.");
            }
            return;
        }
        MusicPlayer p = selected();
        if (p == null) {
            for (MusicPlayer m : musicPlayers) if ("playing".equals(m.state)) { p = m; break; }
        }
        if (p == null) {
            for (MusicPlayer m : musicPlayers) if ("Master Bedroom".equals(m.name)) { p = m; break; }
        }
        if (p == null) p = musicPlayers.get(0);
        selectedPlayer = p.id;
        if (playerPicker != null) playerPicker.setText(p.name + (p.groupSize > 1 ? " + " + (p.groupSize - 1) : "") + "  ▾");
        if (musicStatus != null) {
            musicStatus.setText("Connected to Music Assistant");
            musicStatus.setVisibility(GONE);
        }
        if (musicTitle != null) musicTitle.setText(p.title);
        if (musicArtist != null) musicArtist.setText(p.artist);
        if (musicState != null) {
            String state = "playing".equals(p.state) ? "Playing" : "paused".equals(p.state) ? "Paused" : "Ready";
            musicState.setText(state + " · " + p.name
                    + (p.groupSize > 1 ? " (" + p.groupSize + " speakers)" : ""));
        }
        if (playButton != null) playButton.setText("playing".equals(p.state) ? "❚❚" : "▶");
        if (powerButton != null) powerButton.setText(p.powered ? "Power off" : "Power on");
        if (volume != null && !volumeDragging) volume.setProgress(p.volume);
        if (volumeLabel != null) volumeLabel.setText(p.volume + "%");
        if (trackProgress != null) {
            trackProgress.setProgress(p.duration > 0
                    ? (int) Math.max(0, Math.min(1000, p.elapsed * 1000 / p.duration)) : 0);
        }
        if (musicElapsed != null) musicElapsed.setText(clockTime(p.elapsed));
        if (musicDuration != null) musicDuration.setText(clockTime(p.duration));
        loadArt(p.image);
    }

    private static String clockTime(double seconds) {
        long s = Math.max(0, (long) seconds);
        return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void loadArt(String url) {
        if (url == null) url = "";
        if (url.equals(loadedArt)) return;
        loadedArt = url;
        if (url.isEmpty()) {
            if (albumArt != null) albumArt.setImageDrawable(null);
            return;
        }
        final String wanted = url;
        musicArtExec.execute(() -> {
            try {
                android.graphics.Bitmap b = MusicAssistant.image(wanted);
                h.post(() -> {
                    if (wanted.equals(loadedArt) && albumArt != null) albumArt.setImageBitmap(b);
                });
            } catch (Exception ignored) {
            }
        });
    }

    private void sendPlayer(PlayerCall call) {
        String id = selectedPlayer;
        if (id == null) return;
        if (musicStatus != null) {
            musicStatus.setVisibility(VISIBLE);
            musicStatus.setText("Working…");
        }
        musicExec.execute(() -> {
            try {
                call.run(id);
                h.post(this::refreshMusic);
            } catch (Exception e) {
                h.post(() -> {
                    if (musicStatus != null) musicStatus.setText("Music command failed.");
                });
            }
        });
    }

    public void showHomePage() {
        show(homePage, "home");
    }

    public void showMenuPage() {
        show(menuPage, "menu");
    }

    public void showTranscriptPage() {
        showTranscript();
    }

    public void showEmotesPage() {
        showEmotes();
    }

    public void openClockPage(String tab) {
        openClock(tab);
    }

    public String pageName() {
        return page;
    }

    private void show(View view, String name) {
        page = name;
        host.removeAllViews();
        host.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Conductor c = Conductor.get();
        if (c != null) c.addTranscriptListener(turnListener);
        // Turns may have happened while the panel was detached in portrait.
        transcriptLoaded = false;
        if ("transcript".equals(page)) showTranscript();
        if ("music".equals(page) && MusicAssistant.ready()) startMusicPolling();
    }

    @Override
    protected void onDetachedFromWindow() {
        Conductor c = Conductor.get();
        if (c != null) c.removeTranscriptListener(turnListener);
        stopMusicPolling();
        super.onDetachedFromWindow();
    }
}