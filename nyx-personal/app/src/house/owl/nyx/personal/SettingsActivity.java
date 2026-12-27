package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Set;

/** Everything about her that you may want to change, by what it is about. What she is connected to has its own page. */
public final class SettingsActivity extends Page {
    @Override
    String title() {
        return "Settings";
    }

    @Override
    void fill() {
        String mode = WakeService.mode(this), why = WakeService.why(this);
        java.time.LocalTime t = Rundown.at(this);
        int bad = Health.problems(this);
        head("Nyx");
        row(R.drawable.ui_face, "Look", Face.look(this).equals(Face.GOTH) ? "Gothic" : "Colorful", null, false, this::look);
        row(R.drawable.ui_mic, "“Hey Nyx”", mode.equals(WakeService.OFF) ? "Off" : WakeService.listening() ? "Listening now" : "Waiting: " + (why == null ? "starting" : why), null, false, this::heyNyx);
        row(R.drawable.ui_brain, "Model", Hermes.ready(this) ? Models.now(this).name() + (Models.now(this).home() ? ", on WiseOwl" : ", in the cloud") : "Connect Hermes first", null, false,
                () -> startActivity(new Intent(this, ModelsActivity.class)));
        head("Every day");
        row(R.drawable.ui_sun, "Morning rundown", t == null ? "Off" : !Rundown.allowed(this) ? "Notifications are off" : "Around " + house.owl.nyx.brain.Say.clock(t), null, false, this::rundown);
        row(R.drawable.ui_cards, "Cards on Today", Today.hidden(this).isEmpty() ? "All of them, when they matter" : Today.hidden(this).size() + " hidden", null, false, this::cards);
        row(R.drawable.ui_cast, "Cast this phone to a room", Cast.room == null ? null : "Now in " + Cast.room.name(), null, false, () -> startActivity(new Intent(this, CastActivity.class)));
        head("Connections");
        row(R.drawable.ui_plug, "Setup and connections", bad == 0 ? "All working" : bad == 1 ? "1 thing needs attention" : bad + " things need attention", null, false, () -> startActivity(new Intent(this, ConnectActivity.class)));
        head("Privacy and help");
        row(R.drawable.ui_list, "What went to Hermes", null, null, false, this::sent);
        row(R.drawable.ui_warn, "What she got wrong", null, null, false, this::mistakes);
        row(R.drawable.ui_help, "What she can do", null, null, false, () -> startActivity(new Intent(this, HelpActivity.class)));
        try {
            say("Nyx " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            // she is running, so she is there
        }
    }

    private void cards() {
        List<String> kinds = Today.order(this);
        Set<String> hidden = Today.hidden(this);
        String[] names = new String[kinds.size()];
        boolean[] on = new boolean[kinds.size()];
        for (int n = 0; n < names.length; n++) {
            names[n] = Today.name(kinds.get(n));
            on[n] = !hidden.contains(kinds.get(n));
        }
        new AlertDialog.Builder(this).setTitle("Cards on Today").setMultiChoiceItems(names, on, (d, n, yes) -> Today.hide(this, kinds.get(n), !yes))
                .setPositiveButton("Done", null).setOnDismissListener(d -> draw()).show();
    }

    private void look() {
        LinearLayout row = new LinearLayout(this);
        int p = Math.round(12 * getResources().getDisplayMetrics().density);
        row.setPadding(p, p, p, 0);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Her look").setView(row).setNegativeButton("Close", null).create();
        for (String set : new String[]{Face.NYX, Face.GOTH}) {
            android.widget.Button b = new android.widget.Button(this);
            boolean on = set.equals(Face.look(this));
            android.graphics.drawable.BitmapDrawable pic = new android.graphics.drawable.BitmapDrawable(getResources(), Face.portrait(this, set));
            pic.setBounds(0, 0, 11 * p, 11 * p);
            b.setCompoundDrawables(null, pic, null, null);
            b.setAllCaps(false);
            b.setText((on ? "✓ " : "") + (set.equals(Face.NYX) ? "Colorful" : "Gothic"));
            b.setOnClickListener(v -> {
                Face.look(this, set);
                d.dismiss();
                onResume();
            });
            row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        d.show();
    }

    // ------------------------------------------------------------------ "Hey Nyx" and her mistakes

    private void heyNyx() {
        String[] modes = {WakeService.OFF, WakeService.CHARGING, WakeService.OUT};
        String[] names = {"Off", "While charging", "While charging, or with a car or headset"};
        String with = Drain.line(this, true), without = Drain.line(this, false);
        TextView t = new TextView(this);
        int p = Math.round(24 * getResources().getDisplayMetrics().density);
        t.setPadding(p, p / 2, p, 0);
        t.setText("Say “Hey Nyx” and your request in one go. She uses the phone's own microphone, so a phone in a pocket hears badly.\n\nWhile she listens, Android shows its green microphone dot. Sound is checked on the phone and dropped; "
                + "nothing is saved or sent.\n\nOff the charger she stops at 20% battery and when power saving is on."
                + (with == null && without == null ? "" : "\n\nBattery with the screen off:" + (with == null ? "" : "\nlistening: " + with) + (without == null ? "" : "\nnot listening: " + without)));
        int now = java.util.Arrays.asList(modes).indexOf(WakeService.mode(this));
        new AlertDialog.Builder(this).setTitle("“Hey Nyx”").setView(t).setSingleChoiceItems(names, now, (d, w) -> {
            WakeService.set(this, modes[w]);
            if (w > 0 && !Rundown.allowed(this)) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4);
            d.dismiss();
            list.postDelayed(this::draw, 500);
        }).setNegativeButton("Close", null).show();
    }

    private void mistakes() {
        org.json.JSONArray all = Mistakes.all(this);
        StringBuilder s = new StringBuilder();
        for (int k = all.length() - 1; k >= 0; k--) {
            org.json.JSONObject o = all.optJSONObject(k);
            s.append(o.optString("at").replace('T', ' ')).append("\n“").append(o.optString("heard")).append("”\n→ ").append(o.optString("did")).append("\n\n");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("What she got wrong")
                .setMessage(s.length() == 0 ? "Nothing noted. When she gets something wrong, say “that was wrong”, and she keeps what she heard, on this phone only." : s.toString().strip()).setPositiveButton("Close", null);
        if (s.length() > 0) b.setNegativeButton("Delete all", (d, w) -> Mistakes.forget(this));
        b.show();
    }

    private void rundown() {
        java.time.LocalTime t = Rundown.at(this);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Morning rundown")
                .setMessage((t == null ? "It's off." : "It's on, around " + house.owl.nyx.brain.Say.clock(t) + " every day.") + " At that time you get a quiet notification that says nothing about your day. Tap it and she reads you the weather, your calendar, new texts and the email that matters.\n\nYou can also just say “good morning” or “give me my rundown”.")
                .setPositiveButton("Set the time", (d, w) -> {
                    java.time.LocalTime at = t == null ? java.time.LocalTime.of(7, 30) : t;
                    new android.app.TimePickerDialog(this, (v, h, m) -> {
                        Rundown.set(this, java.time.LocalTime.of(h, m));
                        if (!Rundown.allowed(this)) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4);
                        draw();
                    }, at.getHour(), at.getMinute(), android.text.format.DateFormat.is24HourFormat(this)).show();
                }).setNegativeButton("Close", null);
        if (t != null) b.setNeutralButton("Turn it off", (d, w) -> {
            Rundown.set(this, null);
            draw();
        });
        b.show();
    }

    private void sent() {
        String all = Hermes.sent(this, 100);
        new AlertDialog.Builder(this).setTitle("What went to Hermes").setMessage(all.isEmpty() ? "Nothing yet." : all).setPositiveButton("Close", null)
                .setNeutralButton("Clear this list", (d, w) -> Hermes.clearSent(this)).show();
    }
}
