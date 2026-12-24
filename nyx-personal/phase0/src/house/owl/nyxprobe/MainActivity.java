package house.owl.nyxprobe;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** One button per test, in the order of the proposal's nine questions. */
public final class MainActivity extends Activity {
    private LinearLayout list;
    private TextView say;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        list.setPadding(p, p, p, p);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        scroll.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return in;
        });
        setContentView(scroll);

        say = text("", 16);
        say.setTextIsSelectable(true);

        head("Set up");
        button("Allow microphone, texts, contacts and location", () -> requestPermissions(new String[]{
                Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS}, 1));
        button("Choose the assistant", () -> startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));

        head("1 and 6. Side button and speed");
        text("Hold the side button in a few apps, then with the phone locked. Try: “Set a timer for five minutes”, “Read my latest message”, “Find tacos near me”, “Take me to the airport”.", 14);

        head("2. Read your chats");
        button("Read recent messages", () -> tell(Messages.read(this)));

        head("3. Send a text");
        button("Send one test text…", this::askToSend);

        head("4. Samsung clock");
        button("Set an alarm 3 minutes from now", () -> Clock.setAlarm(this, this::tell));
        button("Dismiss that alarm", () -> Clock.dismissAlarm(this, this::tell));
        button("Set a 1-minute timer", () -> Clock.setTimer(this, this::tell));

        head("7. “Hey Nyx” battery use");
        button("Start or stop listening", this::toggleListening);
        button("Start or stop the same test without listening", this::toggleBaseline);

        head("9. Google Maps");
        button("Find tacos near me", () -> Maps.search(this, "tacos", this::startActivity, this::tell));
        button("Navigate to the airport", () -> Maps.navigate(this, "airport", this::startActivity, this::tell));

        head("Results");
        button("Show the latest", () -> tell(Log0.tail(this, 25)));

        logExits();
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean role = getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_ASSISTANT);
        boolean sms = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        Log0.put(this, 1, "app opened", "is_assistant", role, "can_read_sms", sms);
        tell("Assistant: " + (role ? "Nyx Phase 0" : "not this app yet")
                + (ListenService.running ? "\nListening for “Hey Nyx”." : "")
                + (prefs().contains("at") ? "\nBattery test without listening is running." : ""));
    }

    /** Question 8: why Android ended this app since last time, if it did. */
    private void logExits() {
        // Android can hand over records from before this app was installed (another app had its number): skip those
        long installed = 0;
        try {
            installed = getPackageManager().getPackageInfo(getPackageName(), 0).firstInstallTime;
        } catch (PackageManager.NameNotFoundException ignored) {
            // it is this app
        }
        long last = Math.max(installed, prefs().getLong("exit", 0)), newest = last;
        for (ApplicationExitInfo e : getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 16)) {
            if (e.getTimestamp() <= last) continue;
            newest = Math.max(newest, e.getTimestamp());
            Log0.put(this, 8, "was closed", "when_ms", e.getTimestamp(), "reason", e.getReason(), "importance", e.getImportance());
        }
        prefs().edit().putLong("exit", newest).apply();
    }

    private void askToSend() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        EditText to = new EditText(this), words = new EditText(this);
        to.setHint("Phone number of someone who uses RCS");
        to.setInputType(InputType.TYPE_CLASS_PHONE);
        words.setText("Testing my new phone assistant. You can ignore this.");
        f.addView(to);
        f.addView(words);
        new AlertDialog.Builder(this).setTitle("Send one text").setView(f).setNegativeButton("Cancel", null)
                .setPositiveButton("Review", (d, w) -> {
                    String n = to.getText().toString().trim(), t = words.getText().toString().trim();
                    if (n.isEmpty() || t.isEmpty()) {
                        tell("Needs a number and some words.");
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle("Send to " + n + "?").setMessage(t)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Send", (d2, w2) -> Messages.send(this, n, t, this::tell)).show();
                }).show();
    }

    private void toggleListening() {
        Intent i = new Intent(this, ListenService.class);
        if (ListenService.running) {
            stopService(i);
            tell("Stopped. The result is under Results.");
        } else if (prefs().contains("at")) {
            tell("Stop the test without listening first.");
        } else {
            startForegroundService(i);
            tell("Listening. Unplug the phone, leave it a few hours, then stop it here.");
        }
    }

    /** The comparison: nothing runs, the battery is only read at both ends. */
    private void toggleBaseline() {
        SharedPreferences s = prefs();
        ListenService.Battery b = ListenService.Battery.now(this);
        if (s.contains("at")) {
            ListenService.Battery.report(this, "without listening", s.getLong("at", 0), s.getLong("uah", 0),
                    s.getInt("pct", 0), s.getBoolean("charging", false), b);
            s.edit().remove("at").remove("uah").remove("pct").remove("charging").apply();
            tell("Stopped. The result is under Results.");
        } else if (ListenService.running) {
            tell("Stop listening first.");
        } else {
            s.edit().putLong("at", b.at).putLong("uah", b.uah).putInt("pct", b.pct).putBoolean("charging", b.charging).apply();
            tell("Started. Unplug the phone, leave it as long as the listening test, then stop it here.");
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("probe", MODE_PRIVATE);
    }

    private void tell(String s) {
        say.setText(s);
    }

    private void head(String s) {
        TextView t = text(s, 18);
        t.setPadding(0, dp(20), 0, dp(4));
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        list.addView(t);
        return t;
    }

    private void button(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(v -> {
            r.run();
            ((ScrollView) list.getParent()).smoothScrollTo(0, 0);
        });
        list.addView(b);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
