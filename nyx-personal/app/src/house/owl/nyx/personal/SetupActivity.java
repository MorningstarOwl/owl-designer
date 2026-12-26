package house.owl.nyx.personal;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/** The app itself: what she needs from you, and whether she has it. */
public final class SetupActivity extends Activity {
    private static final String[] NEEDS = {Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
    private TextView status;
    private Face face;

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);          // it lay over her head
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Math.round(24 * getResources().getDisplayMetrics().density);
        l.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(p, i.top + p, p, i.bottom + p);
            return in;
        });
        face = new Face(this);
        face.setOnClickListener(v -> face.show());             // tap her to see her think
        l.addView(face, new LinearLayout.LayoutParams(8 * p, 8 * p));
        status = new TextView(this);
        status.setTextSize(17);
        status.setPadding(0, p, 0, p);
        l.addView(status);
        button(l, "1. Let her use what she needs", () -> requestPermissions(NEEDS, 1));
        button(l, "2. Make her this phone's assistant", () -> startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        button(l, "Talk to Nyx", () -> {
            if (!Assistant.ask("what time is it")) status.setText("Do step 2 first: pick Nyx as the digital assistant app.");
        });
        button(l, "3. Give her a Google Maps key", this::key);
        button(l, "4. Connect her to Hermes", this::hermes);
        button(l, "5. Choose her model", () -> startActivity(new Intent(this, ModelsActivity.class)));
        button(l, "6. Front door with your fingerprint", this::door);
        button(l, "7. Connect your Gmail", this::gmail);
        button(l, "8. Morning rundown", this::rundown);
        button(l, "9. “Hey Nyx”", this::heyNyx);
        button(l, "10. Your two weeks", this::weeks);
        button(l, "11. Her look", this::look);
        button(l, "Put her on your home screen", () -> {
            if (!Widget.pin(this)) android.widget.Toast.makeText(this, "Hold an empty spot on your home screen, then Widgets, then Nyx.", android.widget.Toast.LENGTH_LONG).show();
        });
        button(l, "Put her bar on your home screen", () -> {
            if (!Bar.pin(this)) android.widget.Toast.makeText(this, "Hold an empty spot on your home screen, then Widgets, then Nyx.", android.widget.Toast.LENGTH_LONG).show();
        });
        button(l, "What went to Hermes", this::sent);
        ScrollView s = new ScrollView(this);
        s.addView(l);
        setContentView(s);
    }

    /** Pasted here by you: it is encrypted on this phone, and she tries it once. */
    private void key() {
        EditText e = new EditText(this);
        e.setHint("Paste the key");
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Google Maps key").setView(e)
                .setMessage("With this she can tell you about places out loud. Your search words and rough location go to Google.\n\nTo limit the key to this app:\n" + getPackageName() + "\n" + Places.fingerprint(this, ":"))
                .setPositiveButton("Save and try it", (d, w) -> {
                    String k = e.getText().toString().strip();
                    if (k.isEmpty()) return;
                    if (!Keys.put(this, Places.KEY, k)) {
                        status.setText("This phone wouldn't store the key safely, so I didn't keep it.");
                        return;
                    }
                    status.setText("Trying the key…");
                    Places.search(this, "coffee in Phoenix", false, false, null, f -> status.setText(f.error() == null ? "✓ The key works. Ask her to find you some tacos."
                            : f.error().equals("key") ? "Google didn't take that key. Check that it was copied whole, that Places API (New) is on for it, and that any app limit matches. A new key can need a few minutes."
                            : f.error().equals("offline") ? "I couldn't reach Google. The key is saved; try asking for a place when you're online."
                            : f.error().equals("limit") ? "Today's searches are used up. The key is saved for tomorrow." : "Google answered with an error. The key is saved; try again in a few minutes."));
                }).setNegativeButton("Cancel", null);
        if (Keys.has(this, Places.KEY)) b.setNeutralButton("Remove the key", (d, w) -> {
            Keys.forget(this, Places.KEY);
            onResume();
        });
        AlertDialog d = b.create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
    }

    // ------------------------------------------------------------------ Hermes

    /** The file with her key and pass, made on WiseOwl: you pick it, she reads it once, encrypts what is in it and deletes it. */
    private void hermes() {
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Connect to Hermes")
                .setMessage("Pick the file nyx-hermes.json in Downloads. It holds her own key and the pass for nyx.schumannmedia.net. I keep them encrypted on this phone, and delete the file.\n\n"
                        + "What goes to Hermes: the words you say when a question is beyond the phone, with the date and time. Never your messages, contacts, calendar or location.")
                .setPositiveButton("Pick the file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 2)).setNegativeButton("Cancel", null);
        if (Hermes.ready(this)) b.setNeutralButton("Disconnect", (d, w) -> {
            for (String k : new String[]{Hermes.KEY, Hermes.PASS, Hermes.PASS_ID}) Keys.forget(this, k);
            onResume();
        });
        b.show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent i) {
        if (request == 3 && result == RESULT_OK && i != null && i.getData() != null) mailFile(i.getData());
        if (request != 2 || result != RESULT_OK || i == null || i.getData() == null) return;
        android.net.Uri u = i.getData();
        String key, id, pass;
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            org.json.JSONObject o = new org.json.JSONObject(new String(in.readNBytes(10_000), java.nio.charset.StandardCharsets.UTF_8));
            key = o.getString("key");
            id = o.getString("pass_id");
            pass = o.getString("pass");
        } catch (java.io.IOException | org.json.JSONException | RuntimeException e) {
            note = "That isn't the file. Look for nyx-hermes.json in Downloads.";
            return;
        }
        if (!Keys.put(this, Hermes.KEY, key) || !Keys.put(this, Hermes.PASS_ID, id) || !Keys.put(this, Hermes.PASS, pass)) {
            for (String k : new String[]{Hermes.KEY, Hermes.PASS, Hermes.PASS_ID}) Keys.forget(this, k);
            note = "This phone wouldn't store the key safely, so I didn't keep it.";
            return;
        }
        boolean gone;
        try {
            gone = android.provider.DocumentsContract.deleteDocument(getContentResolver(), u);
        } catch (java.io.IOException | RuntimeException e) {
            gone = false;
        }
        String left = gone ? " The file is deleted." : " Please delete nyx-hermes.json from Downloads now.";
        note = "Trying it…" + left;
        Hermes.forget();
        Hermes.ask(this, "Say hi in five words.", false, new Hermes.Listener() {
            @Override
            public void doing(String tool) {
            }

            @Override
            public void got(Hermes.Answer a) {
                note = (a.error() == null ? "✓ Hermes answered, with " + a.model().name() + ": " + a.reply().text()
                        : a.error().equals("key") ? "Hermes didn't take that key or pass." : a.error().equals("offline") ? "I couldn't reach Hermes. The key is saved; try a question later." : "Hermes let me in, but " + a.model().name() + " didn't answer.") + left;
                Hermes.forget();
                onResume();
            }
        });
    }

    private String note;

    // ------------------------------------------------------------------ Gmail and the rundown

    private void gmail() {
        boolean there = Gmail.ready(this);
        StringBuilder who = new StringBuilder();
        if (there) for (Gmail.Account a : Gmail.accounts(this)) who.append(who.length() == 0 ? "Connected: " : ", ").append(a.address());
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Your Gmail")
                .setMessage((there ? who + ".\n\n" : "") + "Pick the file nyx-gmail.json in Downloads, made on WiseOwl when you signed in to Google there. I keep what's in it encrypted on this phone, and delete the file.\n\n"
                        + "I can read your email, and send one after you tap Send on it. I can't delete, move or change any. To sum up or write, the text goes to WiseOwl's own model, encrypted on the way, and never to a cloud model.\n\n"
                        + "To end it: Disconnect here, and remove the app at myaccount.google.com/connections.")
                .setPositiveButton("Pick the file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 3)).setNegativeButton("Cancel", null);
        if (there) b.setNeutralButton("Disconnect", (d, w) -> {
            Gmail.forget(this);
            onResume();
        });
        b.show();
    }

    private void mailFile(android.net.Uri u) {
        String accounts, seal, me;
        int n;
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            org.json.JSONObject o = new org.json.JSONObject(new String(in.readNBytes(20_000), java.nio.charset.StandardCharsets.UTF_8));
            org.json.JSONArray a = o.getJSONArray("accounts");
            n = a.length();
            for (int k = 0; k < n; k++) for (String f : new String[]{"address", "client_id", "client_secret", "refresh_token"}) a.getJSONObject(k).getString(f);
            // a later file adds its accounts to the ones already here
            for (Gmail.Account old : Gmail.accounts(this)) {
                boolean again = false;
                for (int k = 0; k < n; k++) again |= a.getJSONObject(k).getString("address").equalsIgnoreCase(old.address());
                if (!again) a.put(old.json());
            }
            n = a.length();
            accounts = a.toString();
            seal = o.getString("mail_key");
            me = o.optString("name");
            if (n == 0 || android.util.Base64.decode(seal, android.util.Base64.NO_WRAP).length != 32) throw new org.json.JSONException("empty");
        } catch (java.io.IOException | org.json.JSONException | RuntimeException e) {
            note = "That isn't the file. Look for nyx-gmail.json in Downloads.";
            return;
        }
        Gmail.forget(this);
        if (!Keys.put(this, Gmail.KEY, accounts) || !Keys.put(this, Gmail.SEAL, seal)) {
            Gmail.forget(this);
            note = "This phone wouldn't store the passes safely, so I didn't keep them.";
            return;
        }
        getSharedPreferences("mail", 0).edit().putString("me", me).apply();
        boolean gone;
        try {
            gone = android.provider.DocumentsContract.deleteDocument(getContentResolver(), u);
        } catch (java.io.IOException | RuntimeException e) {
            gone = false;
        }
        String left = gone ? " The file is deleted." : " Please delete nyx-gmail.json from Downloads now.";
        note = "Trying your Gmail…" + left;
        int all = n;
        Mail.fetch(this, "in:inbox", 1, (got, bad) -> {
            note = (bad != null ? Mail.trouble(bad) : Gmail.missing != null ? "One account works, the other doesn't: " + Mail.trouble(Gmail.missing)
                    : "✓ Your Gmail works" + (all == 2 ? ", both accounts" : all > 2 ? ", all " + all + " accounts" : "") + ". Ask her if you have new email.") + left;
            onResume();
        });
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
                face.invalidate();
                d.dismiss();
            });
            row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        d.show();
    }

    // ------------------------------------------------------------------ "Hey Nyx" and the two weeks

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
            face.postDelayed(this::onResume, 500);
        }).setNegativeButton("Close", null).show();
    }

    private void weeks() {
        String line = Trial.line(this);
        int n = Trial.mistakes(this).length();
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Your two weeks")
                .setMessage((line == null ? "Two weeks with Nyx as your only assistant. She counts your requests and the ones she missed, and notices if another assistant takes over. The numbers stay on this phone." : line)
                        + "\n\nWhen she gets something wrong, say “that was wrong”. She then keeps what she heard, on this phone only.").setNegativeButton("Close", null);
        if (line == null) b.setPositiveButton("Start today", (d, w) -> {
            Trial.begin(this);
            Trial.role(this);
            onResume();
        });
        else b.setPositiveButton("Start over", (d, w) -> new AlertDialog.Builder(this).setMessage("Start again at day 1?").setPositiveButton("Start over", (x, y) -> {
            Trial.begin(this);
            Trial.role(this);
            onResume();
        }).setNegativeButton("Keep going", null).show());
        if (n > 0) b.setNeutralButton("Mistakes (" + n + ")", (d, w) -> mistakes());
        b.show();
    }

    private void mistakes() {
        org.json.JSONArray all = Trial.mistakes(this);
        StringBuilder s = new StringBuilder();
        for (int k = all.length() - 1; k >= 0; k--) {
            org.json.JSONObject o = all.optJSONObject(k);
            s.append(o.optString("at").replace('T', ' ')).append("\n“").append(o.optString("heard")).append("”\n→ ").append(o.optString("did")).append("\n\n");
        }
        new AlertDialog.Builder(this).setTitle("What she heard").setMessage(s.toString().strip()).setPositiveButton("Close", null).setNegativeButton("Delete all", (d, w) -> Trial.forget(this)).show();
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
                        onResume();
                    }, at.getHour(), at.getMinute(), android.text.format.DateFormat.is24HourFormat(this)).show();
                }).setNegativeButton("Close", null);
        if (t != null) b.setNeutralButton("Turn it off", (d, w) -> {
            Rundown.set(this, null);
            onResume();
        });
        b.show();
    }

    private void sent() {
        String all = Hermes.sent(this, 100);
        new AlertDialog.Builder(this).setTitle("What went to Hermes").setMessage(all.isEmpty() ? "Nothing yet." : all).setPositiveButton("Close", null)
                .setNeutralButton("Clear this list", (d, w) -> Hermes.clearSent(this)).show();
    }

    private void door() {
        int can = getSystemService(android.hardware.biometrics.BiometricManager.class).canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Front door").setNegativeButton("Close", null);
        if (can != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
            b.setMessage("Add a fingerprint in the phone's settings first.").show();
            return;
        }
        b.setMessage((Door.there() ? "This phone has a door key. " : "") + "The key is made in the phone's secure chip and signs only with your fingerprint, once each time. "
                + "It works after WiseOwl has its public half, which goes over the USB cable." + (Door.there() ? "\n\nA new key replaces this one, and has to go over the cable again." : ""));
        b.setPositiveButton(Door.there() ? "Make a new key" : "Make the key", (d, w) -> {
            try {
                Door.make();
                note = "Door key made (" + Door.level() + ").";
            } catch (java.security.GeneralSecurityException | RuntimeException e) {
                Journal.put(this, "door key failed", "error", e.getClass().getSimpleName());
                note = "The phone couldn't make a door key.";
            }
            onResume();
        });
        if (Door.there()) b.setNeutralButton("Remove it", (d, w) -> {
            Door.forget();
            note = "Door key removed.";
            onResume();
        });
        b.show();
    }

    private void button(LinearLayout l, String text, Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        l.addView(b, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override
    protected void onResume() {
        super.onResume();
        int missing = 0;
        for (String n : NEEDS) if (checkSelfPermission(n) != PackageManager.PERMISSION_GRANTED) missing++;
        boolean role = getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_ASSISTANT);
        boolean voice = new File(Voice.folder(this), "model.fp32.onnx").canRead();
        status.setText((missing == 0 ? "✓ She has the permissions she needs" : "• " + missing + " permissions still to allow")
                + (role ? "\n✓ She's this phone's assistant" : "\n• She isn't this phone's assistant yet")
                + (voice ? "\n✓ Her voice is on the phone" : "\n• Her voice files aren't on the phone yet"));
        status.append(Keys.has(this, Places.KEY) ? "\n✓ She has a Google Maps key (" + Places.used(this) + " of " + Places.A_DAY + " searches used today)" : "\n• No Google Maps key: she opens Google Maps instead of answering");
        status.append(Hermes.ready(this) ? "\n✓ She has a way to Hermes, thinking with " + Models.now(this).name() : "\n• Not connected to Hermes: no web answers");
        if (Door.there()) status.append("\n✓ She has a front door key, used only with your fingerprint");
        if (!WakeService.mode(this).equals(WakeService.OFF)) {
            String not = WakeService.why(this);
            status.append(WakeService.listening() ? "\n✓ Listening for “Hey Nyx”" : "\n• “Hey Nyx” is waiting: " + (not == null ? "starting" : not));
        }
        String weeks = Trial.line(this);
        if (weeks != null) status.append("\n✓ Your two weeks: " + weeks.substring(0, weeks.indexOf('.')).replaceFirst("^The two weeks are done", "done").toLowerCase(java.util.Locale.US));
        if (Gmail.ready(this)) {
            int n = Gmail.accounts(this).size();
            status.append("\n✓ She can read your Gmail" + (n > 1 ? " (" + n + " accounts)" : ""));
        }
        if (Rundown.at(this) != null) status.append(Rundown.allowed(this) ? "\n✓ Morning rundown around " + house.owl.nyx.brain.Say.clock(Rundown.at(this)) : "\n• The morning rundown needs notifications allowed: tap 8");
        if (note != null) status.append("\n\n" + note);
        face.set(missing == 0 && role && voice ? Face.Mood.HAPPY : Face.Mood.REST);
        Panel.learnNames(this);
    }
}
