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

/** What she is connected to and allowed to do: each with how it stands, in words, and a tap to change or try it. */
public final class ConnectActivity extends Page {
    /** What came of the last thing you did here. */
    private String note;
    @Override
    String title() {
        return "Setup and connections";
    }

    @Override
    protected void onResume() {
        Cast.take(this);
        super.onResume();
    }

    @Override
    void fill() {
        int missing = Health.missing(this);
        boolean role = Health.assistant(this), voice = Health.voice(this), hermes = Hermes.ready(this), mail = Gmail.ready(this), maps = Keys.has(this, Places.KEY);
        boolean badHermes = hermes && Health.refused(this, Health.HERMES), badMail = mail && Health.refused(this, Health.GMAIL);
        had.clear();
        for (String n : Health.NEEDS) if (checkSelfPermission(n) == PackageManager.PERMISSION_GRANTED) had.add(n);
        if (note != null) {
            TextView t = k.text(this, note, 16, k.ink(), false);
            t.setPadding(dp(16), dp(14), dp(16), dp(14));
            t.setBackground(Skin.box(this, k.card(), k.accent(), 16));
            t.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.bottomMargin = dp(8);
            list.addView(t, p);
        } else say("Tap one to change or try it.");
        head("On this phone");
        row(R.drawable.ui_mic, "Digital assistant", role ? "The side button opens her" : "Pick Nyx, so the side button opens her", state(true, !role), !role, () -> startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        row(R.drawable.ui_lock, "Permissions", missing == 0 ? null : missing + " still to allow", state(true, missing > 0), missing > 0, this::permissions);
        row(R.drawable.ui_wave, "Her voice", voice ? null : "Its files aren't on the phone yet. They come over the cable.", state(true, !voice), !voice, this::voice);
        head("Connections");
        row(R.drawable.ui_brain, "Hermes", !hermes ? "Answers from the web, and the house" : badHermes ? "It refused my key" : "Thinking with " + Models.now(this).name(), state(hermes, badHermes), badHermes, this::hermes);
        row(R.drawable.ui_mail, "Gmail", mail ? accounts() : "Reads your email, and sends what you approve", state(mail, badMail), badMail, this::gmail);
        row(R.drawable.ui_pin, "Google Maps", maps ? Places.used(this) + " of " + Places.A_DAY + " searches used today" : "Without a key she opens Google Maps instead of answering", state(maps, false), false, this::key);
        row(R.drawable.ui_key, "Front door", Door.there() ? "Only with your fingerprint, each time" : "Opens with your fingerprint", state(Door.there(), false), false, this::door);
        head("On your home screen");
        row(R.drawable.ui_face, "Nyx", "Tap her and she listens", there(Widget.class) ? "Added" : "Add", false, () -> {
            if (!Widget.pin(this)) byHand();
        });
        row(R.drawable.ui_cards, "Her bar", "Type, talk, find a place, hear your rundown", there(Bar.class) ? "Added" : "Add", false, () -> {
            if (!Bar.pin(this)) byHand();
        });
    }

    private static String state(boolean there, boolean bad) {
        return bad ? ATTENTION : there ? WORKING : NOT_YET;
    }

    private String accounts() {
        StringBuilder who = new StringBuilder();
        for (Gmail.Account a : Gmail.accounts(this)) who.append(who.length() == 0 ? "" : "\n").append(a.address());
        return who.toString();
    }

    private boolean there(Class<?> widget) {
        return getSystemService(android.appwidget.AppWidgetManager.class).getAppWidgetIds(new android.content.ComponentName(this, widget)).length > 0;
    }

    private void byHand() {
        android.widget.Toast.makeText(this, "Hold an empty spot on your home screen, then Widgets, then Nyx.", android.widget.Toast.LENGTH_LONG).show();
    }

    private void permissions() {
        if (Health.missing(this) > 0) requestPermissions(Health.NEEDS, 1);
        else phoneSettings();
    }

    /** Where Android keeps them once you have answered. */
    private void phoneSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", getPackageName(), null)));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] said) {
        if (code != 1 || said.length == 0) return;                // you turned away without an answer
        boolean silent = true;
        for (int n = 0; n < said.length; n++) if (said[n] == PackageManager.PERMISSION_GRANTED && !had.contains(asked[n]) || shouldShowRequestPermissionRationale(asked[n])) silent = false;
        if (silent && Health.missing(this) > 0) phoneSettings();   // Android doesn't ask a third time
    }

    /** What was allowed when the page was last drawn. */
    private final java.util.Set<String> had = new java.util.HashSet<>();

    private void voice() {
        if (!Health.voice(this)) {
            note = "Her voice comes from the computer, over the USB cable: nyx-personal/app/build.sh --models. Until then she answers in writing.";
            draw();
            return;
        }
        Voice.say(this, "Hi. This is me.", android.os.SystemClock.elapsedRealtime(), () -> {
        });
    }

    private void note(String s) {
        note = s;
        draw();
        ((android.widget.ScrollView) list.getParent()).smoothScrollTo(0, 0);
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
                        note("This phone wouldn't store the key safely, so I didn't keep it.");
                        return;
                    }
                    note("Trying the key…");
                    Places.search(this, "coffee in Phoenix", false, false, null, f -> note(f.error() == null ? "✓ The key works. Ask her to find you some tacos."
                            : f.error().equals("key") ? "Google didn't take that key. Check that it was copied whole, that Places API (New) is on for it, and that any app limit matches. A new key can need a few minutes."
                            : f.error().equals("offline") ? "I couldn't reach Google. The key is saved; try asking for a place when you're online."
                            : f.error().equals("limit") ? "Today's searches are used up. The key is saved for tomorrow." : "Google answered with an error. The key is saved; try again in a few minutes."));
                }).setNegativeButton("Cancel", null);
        if (Keys.has(this, Places.KEY)) b.setNeutralButton("Remove the key", (d, w) -> {
            Keys.forget(this, Places.KEY);
            draw();
        });
        AlertDialog d = b.create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
    }

    // ------------------------------------------------------------------ Hermes

    private void hermes() {
        if (!Hermes.ready(this)) {
            hermesFile();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Hermes").setMessage("She thinks with " + Models.now(this).name() + ". You pick the model in Settings.")
                .setPositiveButton("Try it", (d, w) -> tryHermes("")).setNegativeButton("New file", (d, w) -> hermesFile())
                .setNeutralButton("Disconnect", (d, w) -> {
                    for (String s : new String[]{Hermes.KEY, Hermes.PASS, Hermes.PASS_ID}) Keys.forget(this, s);
                    Health.refused(this, Health.HERMES, false);
                    note("Disconnected from Hermes.");
                }).show();
    }

    /** The file with her key and pass, made on WiseOwl: you pick it, she reads it once, encrypts what is in it and deletes it. */
    private void hermesFile() {
        new AlertDialog.Builder(this).setTitle("Connect to Hermes")
                .setMessage("Pick the file nyx-hermes.json in Downloads. It holds her own key and the pass for your home computer. I keep them encrypted on this phone, and delete the file.\n\n"
                        + "What goes to Hermes: the words you say when a question is beyond the phone, with the date and time. Never your messages, contacts, calendar or location.")
                .setPositiveButton("Pick the file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 2)).setNegativeButton("Cancel", null).show();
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
        tryHermes(left);
    }

    private void tryHermes(String left) {
        note("Trying it…" + left);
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
                draw();
            }
        });
    }

    // ------------------------------------------------------------------ Gmail and the rundown

    private void gmail() {
        if (!Gmail.ready(this)) {
            gmailFile();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Your Gmail").setMessage(accounts() + "\n\nIf Google wants you to sign in again, make a new nyx-gmail.json on your home computer and pick it here.")
                .setPositiveButton("Try it", (d, w) -> tryGmail("")).setNegativeButton("New file", (d, w) -> gmailFile())
                .setNeutralButton("Disconnect", (d, w) -> {
                    Gmail.forget(this);
                    note("Disconnected from Gmail.");
                }).show();
    }

    private void gmailFile() {
        new AlertDialog.Builder(this).setTitle("Your Gmail")
                .setMessage("Pick the file nyx-gmail.json in Downloads, made on your home computer when you signed in to Google there. I keep what's in it encrypted on this phone, and delete the file.\n\n"
                        + "I can read your email, and send one after you tap Send on it. I can't delete, move or change any. To sum up or write, the text goes to the model on your home computer, encrypted on the way, and never to a cloud model.\n\n"
                        + "To end it: Disconnect here, and remove the app at myaccount.google.com/connections.")
                .setPositiveButton("Pick the file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 3)).setNegativeButton("Cancel", null).show();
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
        tryGmail(left);
    }

    private void tryGmail(String left) {
        note("Trying your Gmail…" + left);
        int all = Gmail.accounts(this).size();
        Mail.fetch(this, "in:inbox", 1, (got, bad) -> {
            note = (bad != null ? Mail.trouble(bad) : Gmail.missing != null ? "One account works, the other doesn't: " + Mail.trouble(Gmail.missing)
                    : "✓ Your Gmail works" + (all == 2 ? ", both accounts" : all > 2 ? ", all " + all + " accounts" : "") + ". Ask her if you have new email.") + left;
            draw();
        });
    }

    private void door() {
        int can = getSystemService(android.hardware.biometrics.BiometricManager.class).canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Front door").setNegativeButton("Close", null);
        if (can != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
            b.setMessage("Add a fingerprint in the phone's settings first.").show();
            return;
        }
        b.setMessage((Door.there() ? "This phone has a door key. " : "") + "The key is made in the phone's secure chip and signs only with your fingerprint, once each time. "
                + "It works after your home computer has its public half, which goes over the USB cable." + (Door.there() ? "\n\nA new key replaces this one, and has to go over the cable again." : ""));
        b.setPositiveButton(Door.there() ? "Make a new key" : "Make the key", (d, w) -> {
            try {
                Door.make();
                note = "Door key made (" + Door.level() + ").";
            } catch (java.security.GeneralSecurityException | RuntimeException e) {
                Journal.put(this, "door key failed", "error", e.getClass().getSimpleName());
                note = "The phone couldn't make a door key.";
            }
            draw();
        });
        if (Door.there()) b.setNeutralButton("Remove it", (d, w) -> {
            Door.forget();
            note = "Door key removed.";
            draw();
        });
        b.show();
    }
}
