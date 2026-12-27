package house.owl.nyx.personal;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What you talked about, by day; one conversation when it is opened with its name. Never over the lock screen. */
public final class HistoryActivity extends Page {
    private static final int MOST = 300;
    private String talk, find = "";
    private View box;
    private List<History.Entry> all;

    private static Intent talk(Context c, String talk) {
        return new Intent(c, HistoryActivity.class).putExtra("talk", talk).setIdentifier(talk);
    }

    @Override
    void start() {
        talk = getIntent().getStringExtra("talk");
        setRecentsScreenshotEnabled(false);                 // no picture of it among the open apps
    }

    @Override
    String title() {
        return talk == null ? "History" : "Conversation";
    }

    @Override
    void fill() {
        if (talk == null) {
            if (box == null) box = search("Search your history", s -> {
                find = s;
                rest();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(4);
            list.addView(box, p);
        }
        if (all != null) rest();
        History.all(this, found -> {
            if (isDestroyed()) return;
            if (found.equals(all)) return;
            all = found;
            rest();
        });
    }

    /** Everything below the box, which keeps its place and the keyboard. */
    private void rest() {
        if (all == null) return;
        int from = talk == null ? 1 : 0;
        list.removeViews(from, list.getChildCount() - from);
        if (talk != null) one();
        else days();
    }

    private static String day(LocalDate d) {
        LocalDate now = LocalDate.now();
        return d.equals(now) ? "Today" : d.equals(now.minusDays(1)) ? "Yesterday" : d.format(DateTimeFormatter.ofPattern(d.getYear() == now.getYear() ? "EEEE, MMMM d" : "MMMM d, yyyy", Locale.US));
    }

    private static String time(long at) {
        return Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US));
    }

    private static boolean has(History.Entry e, String[] words) {
        String s = (e.asked() + "\n" + (e.said() == null ? "" : e.said())).toLowerCase(Locale.US);
        for (String w : words) if (!s.contains(w)) return false;
        return true;
    }

    private void days() {
        String[] words = find.toLowerCase(Locale.US).strip().split("\\s+");
        // a conversation that went on another day is shown on the day it last did
        Map<String, List<History.Entry>> talks = new LinkedHashMap<>();
        for (int n = all.size() - 1; n >= 0; n--) talks.computeIfAbsent(all.get(n).talk(), t -> new ArrayList<>()).add(0, all.get(n));
        LocalDate last = null;
        int shown = 0;
        for (List<History.Entry> t : talks.values()) {
            History.Entry hit = null;
            for (History.Entry e : t) if (hit == null && has(e, words)) hit = e;
            if (hit == null) continue;
            if (++shown > MOST) {
                say("There is more. Search for it above.");
                break;
            }
            LocalDate d = t.get(t.size() - 1).day();
            if (!d.equals(last)) heading(last = d);
            String id = t.get(0).talk();
            row(R.drawable.ui_text, find.isBlank() ? t.get(0).asked() : hit.asked(), time(t.get(t.size() - 1).at()) + (t.size() > 1 ? " · " + t.size() + " questions" : ""), null, false, () -> startActivity(talk(this, id)));
        }
        if (shown == 0) say(!find.isBlank() ? "Nothing with those words." : History.days(this) == 0 ? "History is off, so nothing is kept." : "Nothing here yet. What you ask from now on shows up here.");
        if (find.isBlank()) {
            int days = History.days(this);
            say((days == 0 ? "" : days < 0 ? "Kept on this phone until you delete it. " : "Kept on this phone for " + days + " days. ") + "Never the words of texts or emails, codes, phone numbers or street addresses.");
            row(R.drawable.ui_settings, "Privacy and history", "How long it stays, private chat, delete all", null, false, () -> startActivity(OptionsActivity.page(this, OptionsActivity.PRIVACY)));
        }
    }

    private void heading(LocalDate d) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = k.text(this, day(d), 14, k.accent(), true);
        t.setAccessibilityHeading(true);
        t.setPadding(dp(4), dp(14), 0, dp(4));
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (find.isBlank()) l.addView(small("Delete day", "Delete everything from " + day(d), () -> sure("Delete everything from " + (d.equals(LocalDate.now()) ? "today" : d.equals(LocalDate.now().minusDays(1)) ? "yesterday" : day(d)) + "?", () -> {
            History.delete(this, e -> e.day().equals(d), this::draw);
        })));
        list.addView(l);
    }

    private TextView small(String s, String says, Runnable r) {
        TextView t = k.text(this, s, 14, k.quiet(), false);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        t.setPadding(dp(12), 0, dp(8), 0);
        Skin.button(t, says, r);
        return t;
    }

    private void sure(String title, Runnable r) {
        new AlertDialog.Builder(this).setTitle(title).setMessage("It can't be brought back. Hermes deletes its copy too, with the rest of that conversation.")
                .setPositiveButton("Delete", (d, w) -> r.run()).setNegativeButton("Cancel", null).show();
    }

    private void one() {
        List<History.Entry> t = new ArrayList<>();
        for (History.Entry e : all) if (e.talk().equals(talk)) t.add(e);
        if (t.isEmpty()) {
            finish();
            return;
        }
        if (Hermes.ready(this)) row(R.drawable.ui_next, "Carry on", "Ask the next question where you stopped", null, true, () -> {
            HomeActivity.onward = t;
            startActivity(new Intent(this, HomeActivity.class).putExtra("onward", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
        });
        LocalDate last = null;
        for (History.Entry e : t) {
            if (!e.day().equals(last)) head(day(last = e.day()));
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView when = k.text(this, time(e.at()) + (e.by() == null ? "" : " · " + e.by()), 13, k.quiet(), false);
            when.setPadding(dp(4), 0, 0, 0);
            top.addView(when, new LinearLayout.LayoutParams(0, -2, 1));
            top.addView(small("Delete", "Delete “" + e.asked() + "”", () -> sure("Delete this one?", () -> History.delete(this, x -> x.id().equals(e.id()), this::draw))));
            list.addView(top);
            TextView a = k.text(this, e.asked(), 17, k.ink(), false);
            a.setPadding(dp(16), dp(10), dp(16), dp(10));
            a.setBackground(Skin.box(this, k.card(), k.line(), 18));
            a.setTextIsSelectable(true);
            list.addView(a, new LinearLayout.LayoutParams(-2, -2));
            if (e.said() == null) continue;
            TextView b = k.text(this, e.said(), 17, k.ink(), false);
            b.setPadding(dp(4), dp(10), dp(4), dp(6));
            b.setTextIsSelectable(true);
            list.addView(b);
        }
        head("This conversation");
        row(R.drawable.ui_warn, "Delete this conversation", null, null, false, () -> sure("Delete this conversation?", () -> History.delete(this, x -> x.talk().equals(talk), this::finish)));
    }
}
