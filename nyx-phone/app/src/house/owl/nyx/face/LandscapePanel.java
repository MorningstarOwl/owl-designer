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
import android.widget.ScrollView;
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

        /** Clock mode on (the clock instead of her) or off. */
        void clock(boolean on);

        /** When the clock comes on by itself; tell scheduleChanged after changing it. */
        ClockSchedule schedule();

        void scheduleChanged();

        /** The way out of the kiosk, where the app has one of its own; else null. */
        default Runnable leave() {
            return null;
        }
    }

    private final Skin skin;
    /** Beside the clock: its own menu, no home page and no emotes (she isn't on screen). */
    private final boolean besideClock;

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
    private View homePage, menuPage, emotePage, transcriptPage, autoPage;
    private View musicPage;
    private android.webkit.WebView musicWebView;
    private LinearLayout transcriptList;
    private ScrollView transcriptScroll;
    private ClockView clockView;
    private String page = "home";
    private String lastStatus = "";
    private boolean transcriptLoaded;
    private TextView alarmsSub, timersSub, watchSub;            // the clock menu's live lines

    public LandscapePanel(Context c, FaceView face, Actions actions) {
        this(c, face, actions, false);
    }

    /** `besideClock`: the same pages in the clock's dark colours and font, with the clock's menu as its home. */
    public LandscapePanel(Context c, FaceView face, Actions actions, boolean besideClock) {
        super(c);
        this.besideClock = besideClock;
        skin = besideClock ? Skin.DARK : Skin.LIGHT;
        this.face = face;
        this.actions = actions;
        setBackgroundColor(skin.bg);
        addView(host, new FrameLayout.LayoutParams(-1, -1));
        if (besideClock) {
            homePage = menuPage = buildClockMenu();
        } else {
            homePage = buildHome();
            menuPage = buildMenu();
            emotePage = buildEmotes();
        }
        transcriptPage = buildTranscript();
        home();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(besideClock ? Skin.fredoka(getContext(), bold)
                : Typeface.create("sans-serif" + (bold ? "-medium" : ""), bold ? Typeface.BOLD : Typeface.NORMAL));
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
        GradientDrawable card = rounded(skin.card, 24);
        card.setStroke((int) dp(1), skin.edge);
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

        TextView name = text(label, 14, skin.ink, true);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, (int) dp(7), 0, 0);
        b.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = text(subtitle, 11, skin.soft, false);
        sub.setTag("sub");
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
        TextView b = text(label, 17, skin.ink, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight((int) dp(54));
        b.setPadding((int) dp(16), (int) dp(12), (int) dp(16), (int) dp(12));
        GradientDrawable bg = rounded(skin.card, 18);
        bg.setStroke((int) dp(1), skin.edge);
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
            TextView b = text("‹ " + backLabel, 16, skin.pink, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding((int) dp(12), (int) dp(8), (int) dp(16), (int) dp(8));
            b.setBackground(rounded(skin.pale, 20));
            b.setOnClickListener(v -> back.run());
            bar.addView(b, new LinearLayout.LayoutParams(-2, -2));
        }
        TextView t = text(title, 22, skin.ink, true);
        t.setPadding((int) dp(10), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView status = text(lastStatus, 12, skin.soft, false);
        status.setGravity(Gravity.END);
        status.setMaxLines(1);
        status.setEllipsize(TextUtils.TruncateAt.END);
        statusViews.add(status);
        bar.addView(status, new LinearLayout.LayoutParams(-2, -2));
        return bar;
    }

    /** The app has a menu of its own: the way back from a page leads there. */
    public void setHome(Runnable r) {
        out = r;
    }

    private Runnable out;

    /** Where "back" ends: the home page, or the clock's menu. */
    private void home() {
        if (out != null) {
            out.run();
            return;
        }
        show(homePage, besideClock ? "menu" : "home");
    }

    /** What the way back is called on the pages one step from home. */
    private String homeName() {
        return besideClock ? "Menu" : "Nyx";
    }

    /** The menu beside the clock: two rows that fit without scrolling, with what's set under each name. */
    private View buildClockMenu() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_VERTICAL);
        page.setPadding((int) dp(8), 0, (int) dp(14), 0);
        View alarms = appBubble(R.drawable.ic_nyx_alarm, "Alarms", "none set", BUBBLE_COLORS[2],
                v -> openClock(AlarmUi.ALARMS));
        View timers = appBubble(R.drawable.ic_nyx_timer, "Timers", "none running", BUBBLE_COLORS[3],
                v -> openClock(AlarmUi.TIMERS));
        View watch = appBubble(R.drawable.ic_nyx_stopwatch, "Stopwatch", "lap the moment", BUBBLE_COLORS[4],
                v -> openClock(AlarmUi.STOPWATCH));
        alarmsSub = alarms.findViewWithTag("sub");
        timersSub = timers.findViewWithTag("sub");
        watchSub = watch.findViewWithTag("sub");
        addBubbleRow(page, alarms, timers,
                appBubble(R.drawable.ic_nyx_music, "Music", "listen together", BUBBLE_COLORS[1],
                        v -> actions.music(true)));
        addBubbleRow(page, watch,
                appBubble(R.drawable.ic_nyx_chat, "Chat", "our conversation", BUBBLE_COLORS[5],
                        v -> showTranscript()),
                appBubble(R.drawable.ic_nyx_heart, "Nyx", "bring her back", BUBBLE_COLORS[0],
                        v -> actions.clock(false)));
        page.addView(autoStrip(), autoParams());
        if (actions.leave() != null) {
            TextView b = smallButton("Leave kiosk mode", v -> actions.leave().run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.topMargin = (int) dp(10);
            page.addView(b, lp);
        }
        return page;
    }

    // ------------------------------------------------------------------ when the clock comes on by itself

    private final List<TextView> autoLines = new ArrayList<>();
    private TextView autoSwitch, autoFrom, autoTo, autoNever, autoNote;
    private View autoTimes;
    private boolean autoPicking;

    /** The strip under a menu's bubbles: what the automatic clock is set to; a tap opens its page. */
    private View autoStrip() {
        TextView b = smallButton("", v -> showAuto());
        b.setTextSize(14);
        b.setMinHeight((int) dp(44));
        autoLines.add(b);
        refreshAuto();
        return b;
    }

    private LinearLayout.LayoutParams autoParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins((int) dp(5), (int) dp(6), (int) dp(5), (int) dp(4));
        return lp;
    }

    public void showAuto() {
        if (autoPage == null) autoPage = buildAuto();
        refreshAuto();
        show(autoPage, "auto");
    }

    /** Its time picker (a window of its own) is up. */
    public boolean held() {
        return autoPicking;
    }

    private View buildAuto() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Auto clock", "Menu", () -> show(menuPage, "menu")));
        autoSwitch = pill(v -> {
            actions.schedule().on ^= true;
            actions.scheduleChanged();
        });
        page.addView(row("Come on by itself", autoSwitch), buttonParams());
        LinearLayout times = new LinearLayout(getContext());
        times.setOrientation(LinearLayout.VERTICAL);
        autoFrom = pill(v -> pickAuto(true));
        times.addView(row("The clock comes on", autoFrom), buttonParams());
        autoNever = pill(v -> {
            ClockSchedule s = actions.schedule();
            s.to = s.to == ClockSchedule.NEVER ? 7 * 60 : ClockSchedule.NEVER;
            actions.scheduleChanged();
        });
        autoTo = pill(v -> pickAuto(false));
        times.addView(row("Nyx comes back", autoNever, autoTo), buttonParams());
        autoTimes = times;
        page.addView(times, new LinearLayout.LayoutParams(-1, -2));
        autoNote = text("", 14, skin.soft, false);
        autoNote.setPadding((int) dp(26), (int) dp(8), (int) dp(26), 0);
        page.addView(autoNote, new LinearLayout.LayoutParams(-1, -2));
        return page;
    }

    private View row(String label, View... right) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding((int) dp(16), (int) dp(8), (int) dp(10), (int) dp(8));
        GradientDrawable bg = rounded(skin.card, 20);
        bg.setStroke((int) dp(1), skin.edge);
        r.setBackground(bg);
        r.addView(text(label, 16, skin.ink, true), new LinearLayout.LayoutParams(0, -2, 1f));
        for (View v : right) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, (int) dp(44));
            lp.leftMargin = (int) dp(8);
            r.addView(v, lp);
        }
        return r;
    }

    private TextView pill(OnClickListener click) {
        TextView b = text("", 16, skin.ink, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding((int) dp(18), 0, (int) dp(18), 0);
        b.setMinWidth((int) dp(64));
        b.setOnClickListener(click);
        press(b);
        return b;
    }

    private void paint(TextView pill, String s, boolean on) {
        pill.setText(s);
        pill.setTextColor(on ? skin.white : skin.ink);
        pill.setBackground(rounded(on ? skin.pink : skin.pale, 22));
    }

    /** The strips and the page, from the schedule as it is now. */
    public void refreshAuto() {
        ClockSchedule s = actions.schedule();
        boolean stays = s.to == ClockSchedule.NEVER;
        String line = !s.on ? "Automatic clock: off  ›" : "Automatic clock: " + clock(s.from)
                + (stays ? "" : " to " + clock(s.to)) + "  ›";
        for (TextView v : autoLines) v.setText(line);
        if (autoPage == null) return;
        paint(autoSwitch, s.on ? "On" : "Off", s.on);
        paint(autoFrom, clock(s.from), false);
        paint(autoNever, "Never", stays);
        paint(autoTo, clock(stays ? 7 * 60 : s.to), false);
        autoTo.setVisibility(stays ? GONE : VISIBLE);
        autoTimes.setAlpha(s.on ? 1f : 0.4f);
        for (View v : new View[]{autoFrom, autoNever, autoTo}) v.setEnabled(s.on);
        autoNote.setText(!s.on ? "The clock only comes on when you choose it."
                : s.from == s.to ? "Those are the same time, so nothing happens."
                : stays ? "Every day. The clock stays until you bring her back."
                : "Every day. If you're using the phone just then, it waits until you're done.");
    }

    private String clock(int minute) {
        return java.time.LocalTime.of(minute / 60, minute % 60).format(java.time.format.DateTimeFormatter
                .ofPattern(face.clock24() ? "H:mm" : "h:mm a", java.util.Locale.US));
    }

    private void pickAuto(boolean from) {
        ClockSchedule s = actions.schedule();
        int now = from ? s.from : s.to;
        android.app.TimePickerDialog d = new android.app.TimePickerDialog(getContext(), skin.dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                (v, hh, mm) -> {
                    if (from) s.from = hh * 60 + mm;
                    else s.to = hh * 60 + mm;
                    actions.scheduleChanged();
                }, now / 60, now % 60, face.clock24());
        d.setTitle(from ? "The clock comes on" : "Nyx comes back");
        d.setOnDismissListener(x -> autoPicking = false);
        autoPicking = true;
        d.show();
    }

    /** What's set, under the clock menu's names (HomeActivity's tick). */
    public void refreshClockMenu(double now) {
        AlarmUi a = face.alarmUi();
        if (alarmsSub == null || a == null) return;
        String next = a.nextAlarm(), timer = a.nextTimer(now), watch = a.stopwatch(now);
        set(alarmsSub, next == null ? "none set" : (a.snoozing() ? "snoozing to " : "next ") + next);
        set(timersSub, timer == null ? "none running" : timer);
        set(watchSub, watch == null ? "lap the moment" : watch);
    }

    private static void set(TextView v, String s) {
        if (!s.contentEquals(v.getText())) v.setText(s);
    }

    private View buildHome() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Nyx ♡", null, null));
        captionView = text("Tap Nyx to talk, or open the chat.", 18, skin.ink, false);
        captionView.setPadding((int) dp(18), (int) dp(16), (int) dp(18), (int) dp(16));
        captionView.setMaxLines(5);
        captionView.setEllipsize(TextUtils.TruncateAt.END);
        GradientDrawable card = rounded(skin.card, 22);
        card.setStroke((int) dp(1), skin.edge);
        captionView.setBackground(card);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, 0, 1f);
        cp.setMargins((int) dp(14), (int) dp(8), (int) dp(14), (int) dp(8));
        page.addView(captionView, cp);

        View menu = appBubble(R.drawable.ic_nyx_menu, "Menu", "all the little things",
                BUBBLE_COLORS[6], v -> show(menuPage, "menu"));
        View chat = appBubble(R.drawable.ic_nyx_chat, "Chat", "our conversation",
                BUBBLE_COLORS[5], v -> showTranscript());
        View clock = appBubble(R.drawable.ic_nyx_owl, "Clock", "just the time",
                BUBBLE_COLORS[4], v -> actions.clock(true));
        if (FaceView.clockAllowed) addBubbleRow(page, menu, clock, chat);
        else addBubbleRow(page, menu, chat);
        return page;
    }

    private View buildMenu() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Menu", "Nyx", () -> home()));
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
        if (FaceView.clockAllowed) items.addView(autoStrip(), autoParams());
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.addView(items);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private View buildEmotes() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Emotes", "Menu", () -> {
            if (out != null) out.run();
            else show(menuPage, "menu");
        }));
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
        if (face.twoLooks()) {
            list.addView(button(face.lookLabel(), v -> {
                face.look(!face.goth());
                showEmotes();
            }), buttonParams());
        }
        if (list.getChildCount() == 0) {
            TextView empty = text("No emotes are available in this outfit.", 17, skin.soft, false);
            empty.setPadding((int) dp(18), (int) dp(18), (int) dp(18), (int) dp(18));
            list.addView(empty);
        }
    }

    private View buildTranscript() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(header("Chat transcript", homeName(), () -> home()));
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
            TextView empty = text(besideClock ? "No conversation yet. Say “Hey Nyx”."
                    : "No conversation yet. Say “Hey Nyx” or tap her to talk.",
                    17, skin.soft, false);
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
        box.setBackground(rounded(user ? skin.pale : skin.card, 16));
        TextView meta = text(who + " · " + time.format(new Date(at)), 12, skin.soft, false);
        TextView body = text(words, 17, skin.ink, false);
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
        lastStatus = s;
        for (TextView v : statusViews) v.setText(s);
    }

    public void alarmsChanged() {
        h.post(() -> {
            if ("clock".equals(page) && (face.alarmUi() == null || !face.alarmUi().open)) {
                home();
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
        if (clockView == null) clockView = new ClockView(getContext(), face, skin.bg);
        show(clockView, "clock");
    }

    /** AlarmUi's drawing and touches, hosted in this panel instead of in the portrait face. */
    private static final class ClockView extends View {
        private final FaceView face;

        ClockView(Context c, FaceView face, int bg) {
            super(c);
            this.face = face;
            setBackgroundColor(bg);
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

    /** Host Music Assistant's own web UI in the whole right-hand panel; Nyx stays visible beside it. */
    public void showMusicPage(android.webkit.WebView webView, Runnable close) {
        if (musicWebView != webView) {
            musicWebView = webView;
            LinearLayout page = new LinearLayout(getContext());
            page.setOrientation(LinearLayout.VERTICAL);
            page.setBackgroundColor(0xFF181818);
            page.addView(header("Music Assistant", homeName(), close));
            if (webView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent()).removeView(webView);
            }
            page.addView(webView, new LinearLayout.LayoutParams(-1, 0, 1f));
            musicPage = page;
        }
        show(musicPage, "music");
    }

    public boolean hasMusicPage() {
        return musicPage != null;
    }

    /** Remove and return the WebView, e.g. so it can be reused full-screen after a rotation. */
    public android.webkit.WebView detachMusicPage() {
        android.webkit.WebView w = musicWebView;
        if (w != null && w.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) w.getParent()).removeView(w);
        }
        if (musicPage != null && musicPage.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) musicPage.getParent()).removeView(musicPage);
        }
        musicPage = null;
        musicWebView = null;
        if ("music".equals(page)) home();
        return w;
    }

    public void closeMusicPage() {
        detachMusicPage();
    }

    public void showHomePage() {
        home();
    }

    public void showMenuPage() {
        show(menuPage, "menu");
    }

    public void showTranscriptPage() {
        showTranscript();
    }

    public void showEmotesPage() {
        if (emotePage != null) showEmotes();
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
    }

    @Override
    protected void onDetachedFromWindow() {
        Conductor c = Conductor.get();
        if (c != null) c.removeTranscriptListener(turnListener);
        super.onDetachedFromWindow();
    }
}