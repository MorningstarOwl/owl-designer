package house.owl.nyx.personal;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import house.owl.nyx.Owner;
import house.owl.nyx.brain.Timers;

/** Kiosk mode for a phone that stays in one place: setting it up, what it is set to, and the ways out of it. */
public final class StayActivity extends Page {
    private static final long IDLE_MS = 180_000;
    private final Handler main = new Handler(Looper.getMainLooper());

    static Intent leaving(Context c) {
        return new Intent(c, StayActivity.class).putExtra("leave", true);
    }

    private boolean leaving() {
        return getIntent().getBooleanExtra("leave", false) && Stay.on(this);
    }

    @Override
    String title() {
        return leaving() ? "Leave kiosk mode?" : "Kiosk mode";
    }

    @Override
    void fill() {
        if (leaving()) ways();
        else if (Stay.on(this)) running();
        else if (Stay.owner(this)) ready();
        else cable();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        draw();
    }

    /** Left open at the bedside it would shine all night. */
    @Override
    protected void onResume() {
        super.onResume();
        onUserInteraction();
    }

    @Override
    public void onUserInteraction() {
        main.removeCallbacksAndMessages(null);
        if (Stay.on(this)) main.postDelayed(this::finish, IDLE_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacksAndMessages(null);
    }

    // ------------------------------------------------------------------ before

    private void about() {
        say("For a phone that stays in one place. The whole phone is Nyx's then: her scenes, a small bar for the next alarm, music and lights, alarms of her own that ring without Wi-Fi, and she always listens for “Hey Nyx”.");
        say("Your email, texts, calls, contacts, history and front door aren't on a phone like that, because anyone in the room can use it.");
    }

    private void cable() {
        about();
        head("It needs a computer, once");
        say("Android only gives a phone to one app altogether when a computer on the cable says so. The phone must have no accounts on it, or be Nyx's bedroom phone already. On the computer, run nyx-personal/tools/stay setup, then come back here.");
        row(R.drawable.ui_plug, "Look again", null, null, false, this::draw);
    }

    private void ready() {
        about();
        head("Before you start");
        connections();
        head("");
        row(R.drawable.ui_check, "Start kiosk mode", "You can leave it at any time: hold the owl for two seconds", null, true, this::begin);
        row(R.drawable.ui_phone, "Give the phone back altogether", "This app no longer has a say over the phone. Kiosk mode then needs the computer again.", null, false, () ->
                sure("Give the phone back?", "Kiosk mode will need a computer again before it can start.", "Give it back", () -> {
                    Owner.release(this);
                    Owner.adminOn(this, false);
                    draw();
                }));
    }

    private void connections() {
        boolean house = House.ready(this), room = house && RoomPanel.useful(this);
        row(R.drawable.ui_plug, "Home Assistant", room ? RoomPanel.chosen(this) : "For music, lights and the weather", house ? WORKING : NOT_YET, !house, () -> startActivity(HouseActivity.page(this, null)));
        boolean h = Stay.hermes(this);
        row(R.drawable.ui_brain, "Her agent at home", h ? "Hermes, as “" + Stay.agent(this) + "”" : "The Hermes agent for this room, for everything she can't do by herself", h ? "Set" : NOT_YET, false, this::agent);
        boolean v = Fetch.there(this, Fetch.VOICE), m = Fetch.there(this, Fetch.MIND);
        row(R.drawable.ui_wave, "Her voice and mind", "Files on this phone. The computer copies them over the cable.", v && m ? "Here" : NOT_YET, !(v && m), this::draw);
    }

    private void begin() {
        if (Stay.yours(this)) {
            sure("Remove what is yours first?", "This phone still has things from when you carried it: keys to your email, Hermes or the front door, or your history. They are deleted from this phone, and your conversations from Hermes too. This can't be undone.",
                    "Delete them and start", () -> Stay.forgetYours(this, this::go));
        } else go();
    }

    private void go() {
        if (Stay.begin(this)) finish();
        else tell("She doesn't have the phone. Connect the computer once more.");
    }

    // ------------------------------------------------------------------ while it is on

    private void running() {
        head("Connections");
        connections();
        head("At night");
        say("The clock takes over by itself, dim and quiet. When it comes and goes is in its own menu: tap the clock, then the line “Automatic clock”.");
        head("From the computer");
        boolean on = Stay.tools(this);
        flip("Wi-Fi tools", "Your computer can look after this phone over Wi-Fi: updates, screenshots, files and commands. It needs the key it got over the cable.", on, () -> {
            Stay.prefs(this).edit().putBoolean("tools", !on).commit();
            house.owl.nyx.NyxService.tools(this);
            draw();
        });
        head("Leaving");
        row(R.drawable.ui_close, "Leave kiosk mode", "For an hour, or altogether", null, false, () -> startActivity(leaving(this)));
        say("Quicker: hold the owl for two seconds, or say “leave kiosk mode”.");
    }

    // ------------------------------------------------------------------ the ways out

    private void ways() {
        row(R.drawable.ui_back, "Stay in kiosk mode", null, null, true, this::finish);
        row(R.drawable.ui_phone, "Take a break", "An ordinary phone for an hour, then Nyx comes back by herself. Her alarms still ring.", null, false, () -> {
            Stay.rest(this);
            finish();
        });
        row(R.drawable.ui_home, "Stop using this phone as a kiosk", "Your own home screen, lock screen and updates come back. She stops listening.", null, false, this::stop);
    }

    private void stop() {
        List<Timers.Item> set = new ArrayList<>();
        for (Timers.Item i : Timers.get(this).alarms()) if (!i.off && !i.snooze) set.add(i);
        if (set.isEmpty()) {
            sure("Stop kiosk mode?", "No alarms are set. You can start it again in Nyx's settings.", "Stop", () -> Stay.end(getApplicationContext()));
            return;
        }
        StringBuilder s = new StringBuilder(set.size() == 1 ? "This alarm won't ring here any more:\n" : "These alarms won't ring here any more:\n");
        for (Timers.Item i : set) s.append("\n• ").append(Kiosk.clock(LocalTime.of(i.minute / 60, i.minute % 60), android.text.format.DateFormat.is24HourFormat(this))).append(i.days == 0 ? "" : ", " + days(i.days));
        new AlertDialog.Builder(this).setTitle("What about her alarms?").setMessage(s)
                .setPositiveButton("Move them to the phone's clock", (d, w) -> move(set))
                .setNegativeButton("Turn them off", (d, w) -> sure("Turn off her alarms?", "Nothing will wake you from this phone.", "Turn off and stop", () -> {
                    for (Timers.Item i : set) Timers.get(this).setOn(i.id, false);
                    Stay.end(getApplicationContext());
                })).setNeutralButton("Cancel", null).show();
    }

    /** Monday is the lowest of the seven, as in AlarmTimes. */
    private static String days(int days) {
        if (days == 127) return "every day";
        if (days == 31) return "on weekdays";
        StringBuilder s = new StringBuilder();
        for (DayOfWeek d : DayOfWeek.values()) if ((days >> d.getValue() - 1 & 1) == 1) s.append(s.length() == 0 ? "" : " ").append(d.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US));
        return s.toString();
    }

    /** One after the other: the clock app takes each as a page of its own. Then its list opens, for you to look. */
    private void move(List<Timers.Item> set) {
        Context app = getApplicationContext();
        if (new Intent(AlarmClock.ACTION_SET_ALARM).resolveActivity(getPackageManager()) == null) {
            tell("This phone has no clock app that takes them, so nothing changed.");
            return;
        }
        Owner.undo(app);                                          // out of the lock, or the clock app can't open
        Handler h = new Handler(Looper.getMainLooper());
        for (int n = 0; n < set.size(); n++) {
            Timers.Item i = set.get(n);
            h.postDelayed(() -> {
                Intent x = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, i.minute / 60).putExtra(AlarmClock.EXTRA_MINUTES, i.minute % 60).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, i.label.isEmpty() ? "Nyx" : i.label).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (i.days != 0) {
                    ArrayList<Integer> on = new ArrayList<>();
                    for (DayOfWeek d : DayOfWeek.values()) if ((i.days >> d.getValue() - 1 & 1) == 1) on.add(d == DayOfWeek.SUNDAY ? Calendar.SUNDAY : d.getValue() + 1);
                    x.putExtra(AlarmClock.EXTRA_DAYS, on);
                }
                app.startActivity(x);
                Timers.get(app).setOn(i.id, false);
            }, 500 + n * 900L);
        }
        h.postDelayed(() -> {
            Stay.end(app);
            android.widget.Toast.makeText(app, "Check them in the clock app before you count on them.", android.widget.Toast.LENGTH_LONG).show();
        }, 700 + set.size() * 900L);
    }

    // ------------------------------------------------------------------ her agent

    private void agent() {
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(dp(24), dp(4), dp(24), 0);
        EditText at = new EditText(this), key = new EditText(this);
        at.setHint("192.168.1.10:8642/p/bedroom");
        at.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        key.setHint("Its key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        String was = Keys.get(this, Stay.HERMES);
        if (was != null) at.setText(was);
        for (EditText e : new EditText[]{at, key}) {
            e.setSingleLine();
            e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            in.addView(e, new LinearLayout.LayoutParams(-1, -2));
        }
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Her agent at home").setMessage("The address and key of the Hermes agent for this room. An address without https is only used inside your home.").setView(in)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).setNeutralButton(was == null ? null : "Remove", (x, w) -> {
                    Keys.forget(this, Stay.HERMES);
                    Keys.forget(this, Stay.HERMES_KEY);
                    draw();
                }).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String[] p = Stay.agentAt(at.getText().toString());
            String s = key.getText().toString().strip();
            if (p == null) at.setError("That isn't an address");
            else if (s.isEmpty() && (was == null || !was.equals(p[0] + p[1]))) key.setError("Its key is needed");
            else if (!s.isEmpty() && !s.matches("[!-~]{8,500}")) key.setError("That isn't a key");
            else {
                d.dismiss();
                if (!Keys.put(this, Stay.HERMES, p[0] + p[1]) || !s.isEmpty() && !Keys.put(this, Stay.HERMES_KEY, s)) tell("This phone wouldn't store it safely, so I didn't keep it.");
                draw();
            }
        });
    }

    private void tell(String s) {
        new AlertDialog.Builder(this).setMessage(s).setPositiveButton("OK", null).show();
    }

    private void sure(String title, String detail, String yes, Runnable r) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton(yes, (d, w) -> r.run()).setNegativeButton("Cancel", null).show();
    }
}
