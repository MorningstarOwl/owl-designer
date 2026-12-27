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
import java.util.Locale;

import house.owl.nyx.brain.CloudWords;
import house.owl.nyx.brain.HermesWords;

/** What she is connected to and allowed to do: each with how it stands, in words, and a tap to change or try it. */
public final class ConnectActivity extends Page {
    /** What came of the last thing you did here. */
    private String note;
    @Override
    String title() {
        return "Setup and connections";
    }

    /** Straight to one of them: "hermes", or a company you have a key from. */
    static Intent only(android.content.Context c, String what) {
        return new Intent(c, ConnectActivity.class).putExtra("only", what).setIdentifier("connect " + what);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String only = b == null ? getIntent().getStringExtra("only") : null;
        if (only != null) list.post(() -> {
            if (only.equals("hermes")) hermes();
            else if (only.equals("gmail")) gmail();
            else if (CloudWords.ALL.contains(only)) own(only);
        });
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
        boolean lost = Hermes.lost(this), badHermes = lost || hermes && Health.refused(this, Health.HERMES), badMail = mail && Health.refused(this, Health.GMAIL);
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
        row(R.drawable.ui_mic, "Digital assistant", role ? "The side button opens her" : "Pick Nyx, so the side button opens her", state(role, !role && !StartActivity.without(this, "role")), !role && !StartActivity.without(this, "role"), () -> startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        row(R.drawable.ui_lock, "Permissions", missing == 0 ? null : missing + " still to allow", missing == 0 ? WORKING : StartActivity.without(this, "all") ? "Some" : ATTENTION, missing > 0 && !StartActivity.without(this, "all"), this::permissions);
        Fetch.State files = Fetch.state(this, Fetch.VOICE);
        boolean noVoice = StartActivity.without(this, "voice"), mind = Fetch.there(this, Fetch.MIND);
        row(R.drawable.ui_wave, "Her voice", voice && Voice.broken(this) ? "It doesn't run on this phone" : voice ? null : files.going() ? "On its way" : "She answers in writing until you download it", files.going() ? "See" : state(voice, Voice.broken(this) || !voice && !noVoice), Voice.broken(this) || !voice && !noVoice && !files.going(), this::voice);
        row(R.drawable.ui_brain, "Her small model", mind ? "Small talk without the internet" : Fetch.state(this, Fetch.MIND).going() ? "On its way" : "For small talk without the internet", mind ? WORKING : Fetch.state(this, Fetch.MIND).going() ? "See" : NOT_YET, false, () -> startActivity(StartActivity.page(this, StartActivity.FILES)));
        head("Connections");
        row(R.drawable.ui_brain, "Hermes", lost ? "I have the key, but not the address" : !hermes ? "Answers from the web, and the rest of the house" : badHermes ? "The address or the key isn't right" : Models.now(this).own() != null ? "For the house and your email" : "Thinking with " + Models.now(this).name(), state(hermes, badHermes), badHermes, this::hermes);
        boolean house = House.ready(this), badHouse = house && Health.refused(this, Health.HOUSE);
        int things = house ? House.things(this).size() : 0;
        row(R.drawable.ui_home, "Home Assistant", !house ? "Lights and heating, straight from the phone" : badHouse ? "It wants you to sign in again" : things == 0 ? "Connected. Now choose what she may use" : things == 1 ? "1 thing she may use" : things + " things she may use",
                state(house && things > 0, badHouse), badHouse, () -> startActivity(HouseActivity.page(this, null)));
        row(R.drawable.ui_mail, "Gmail", mail ? accounts() : "Reads your email, and sends what you approve", state(mail, badMail), badMail, this::gmail);
        row(R.drawable.ui_pin, "Google Maps", maps ? Places.used(this) + " of " + Places.A_DAY + " searches used today" : "Without a key she opens Google Maps instead of answering", state(maps, false), false, this::key);
        row(R.drawable.ui_key, "Front door", Door.there() ? "Only with your fingerprint, each time" : "Opens with your fingerprint", state(Door.there(), false), false, this::door);
        head("Without Hermes, or when it's off");
        say("If you like, she can ask one of these herself, with a key of your own.");
        for (String who : CloudWords.ALL) {
            boolean there = Cloud.ready(this, who), bad = there && Health.refused(this, who);
            row(R.drawable.ui_key, CloudWords.name(who), bad ? "It didn't take your key" : who.equals(Models.now(this).own()) ? "Thinking with " + Models.now(this).name() : there ? "Ready. Pick it under Model to use it" : "From " + CloudWords.company(who) + ", billed to you", state(there, bad), bad, () -> own(who));
        }
        head("On your home screen");
        row(R.drawable.ui_face, "Nyx", "Tap her and she listens", there(Widget.class) ? "Added" : "Add", false, () -> {
            if (!Widget.pin(this)) byHand();
        });
        row(R.drawable.ui_cards, "Her bar", "Type, talk, find a place, hear your rundown", there(Bar.class) ? "Added" : "Add", false, () -> {
            if (!Bar.pin(this)) byHand();
        });
        head("From the start");
        row(R.drawable.ui_list, "Go through setup step by step", "Everything stays as it is until you change it", null, false, () -> StartActivity.again(this));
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
        if (!Health.voice(this) || Voice.broken(this)) {
            startActivity(StartActivity.page(this, StartActivity.FILES));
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

    // ------------------------------------------------------------------ a key of your own

    private void own(String who) {
        String name = CloudWords.name(who), firm = CloudWords.company(who);
        boolean google = who.equals(CloudWords.GEMINI);
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(dp(24), 0, dp(24), 0);
        EditText e = field(in, "Key", "Paste the key", true);
        android.widget.CheckBox paid = new android.widget.CheckBox(this);
        paid.setText("Billing is turned on for this key's project. Without it, Google may use what you ask to improve its products, and people there may read it.");
        paid.setPadding(dp(8), dp(12), 0, dp(4));
        if (google) in.addView(paid);
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.addView(in);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(name + " with your key").setView(s)
                .setMessage("Make a key at " + switch (who) {
                    case CloudWords.CLAUDE -> "platform.claude.com. " + firm + " bills it separately from a Claude subscription, though some plans include a monthly credit you can claim.";
                    case CloudWords.OPENAI -> "platform.openai.com. " + firm + " bills it separately: a ChatGPT subscription doesn't cover it.";
                    default -> "aistudio.google.com. " + firm + " bills it separately from a Gemini subscription.";
                } + "\n\n" + firm + " gets your words, the date and time, how you like her to talk, and a note you asked her to remember when it fits. Never your texts, contacts, email, calendar or place.\n\nThe key is encrypted on this phone, and never shown again.")
                .setPositiveButton("Save and try it", null).setNegativeButton("Cancel", null);
        if (Cloud.ready(this, who)) b.setNeutralButton("Remove the key", (d, w) -> {
            Cloud.disconnect(this, who);
            note(name + "'s key is gone from this phone. To make sure nobody can use it, delete it at " + firm + " too.");
        });
        AlertDialog d = b.create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String key = e.getText().toString().strip(), bad = key.isEmpty() ? "Paste the key first" : CloudWords.wrongKey(who, key);
            if (bad != null) {
                e.setError(bad);
                e.requestFocus();
            } else if (google && !paid.isChecked()) {
                paid.setError("");
                android.widget.Toast.makeText(this, "Turn billing on at Google first, then tick the box.", android.widget.Toast.LENGTH_LONG).show();
            } else {
                d.dismiss();
                tryOwn(who, key);
            }
        });
    }

    /** Asks which models it opens, which costs nothing; only a key that works is kept. */
    private void tryOwn(String who, String key) {
        String name = CloudWords.name(who);
        note("Trying the key…");
        Hermes.background(() -> {
            Cloud.Listed l = Cloud.list(getApplicationContext(), who, key);
            boolean kept = l.error() == null && Keys.put(this, Cloud.key(who), key);
            if (kept) {
                Health.refused(this, who, false);
                Models.keep(this, who, l.models());
            }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!kept) {
                    note(l.error() == null ? "This phone wouldn't store the key safely, so I didn't keep it." : switch (l.error()) {
                        case "key" -> CloudWords.company(who) + " didn't take that key. Check that it was copied whole. I didn't keep it.";
                        case "money" -> "The key is right, but there's nothing to spend on that account. Add credit at " + CloudWords.company(who) + ", then try again. I didn't keep it.";
                        case "offline" -> "I couldn't reach " + CloudWords.company(who) + ", so I didn't keep the key. Try again when you're online.";
                        case "busy" -> CloudWords.company(who) + " is too busy right now. I didn't keep the key; try again in a minute.";
                        default -> "The key works, but it opens no model I can talk with. I didn't keep it.";
                    });
                    return;
                }
                Models.Model best = null;
                for (Models.Model m : Models.all(this)) if (who.equals(m.own()) && (best == null || m.first() && "Quick".equals(m.kind()))) best = m;
                if (Models.ready(this) || best == null) {
                    note("✓ " + name + "'s key works. She keeps thinking with " + Models.now(this).name() + "; to change that, pick one under Model in Settings.");
                    return;
                }
                Models.Model use = best;
                note("✓ " + name + "'s key works.");
                new AlertDialog.Builder(this).setTitle("Think with " + use.name() + "?").setMessage("It's their quick one, and enough for most questions. She stops at $" + Models.limit(this) + " a month. You can change both under Model in Settings.")
                        .setPositiveButton("Use it", (x, w) -> {
                            Models.pick(this, use);
                            Hermes.forget();
                            note("✓ She now thinks with " + use.name() + ".");
                        }).setNegativeButton("Not now", null).show();
            });
        });
    }

    // ------------------------------------------------------------------ Hermes

    private void hermes() {
        if (!Hermes.ready(this)) {
            hermesForm();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Hermes").setMessage((Models.now(this).own() != null ? "She uses it for the house, and thinks with " : "She thinks with ") + Models.now(this).name() + ". You pick the model in Settings.\n\nAddress: " + shown())
                .setPositiveButton("Try it", (d, w) -> tryHermes("")).setNegativeButton("Change", (d, w) -> hermesForm())
                .setNeutralButton("Disconnect", (d, w) -> {
                    Hermes.disconnect(this);
                    note("Disconnected from Hermes.");
                }).show();
    }

    private String shown() {
        String a = Keys.get(this, Hermes.ADDRESS);
        return a == null ? "" : a.replaceFirst("^https://", "");
    }

    /** Something answered at the address, but not an agent. */
    private String nowhere() {
        String at = Keys.get(this, Hermes.ADDRESS), who = HermesWords.agent(at);
        return who.isEmpty() ? "I reached " + shown() + ", but it needs the agent's name too. Tap Hermes, then Change, to add it."
                : "There's no agent called " + who + " at " + HermesWords.host(at) + ". Tap Hermes, then Change, to check the name.";
    }

    private EditText field(LinearLayout in, String name, String hint, boolean secret) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setPadding(0, dp(12), 0, 0);
        in.addView(t);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_URI));
        e.setTypeface(android.graphics.Typeface.DEFAULT);         // a password field would be in another one
        e.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setId(android.view.View.generateViewId());
        t.setLabelFor(e.getId());
        in.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    /** Where your Hermes is and what opens it. Nothing about either is part of the app. */
    private void hermesForm() {
        String was = Keys.get(this, Hermes.ADDRESS);
        boolean kept = Keys.has(this, Hermes.KEY);
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(dp(24), dp(4), dp(24), 0);
        TextView say = new TextView(this);
        say.setText("Hermes is the assistant on your home computer. What goes there: the words you say when a question is beyond the phone, with the date and time; for the weather, roughly where you are; "
                + "and email to sum up, encrypted, if you connect Gmail. Never your texts, contacts or calendar. "
                + "What you type here stays encrypted on this phone.");
        in.addView(say);
        EditText address = field(in, "Address", "nyx.example.com", false);
        EditText agent = field(in, "Agent's name, if your Hermes has more than one", "my-nyx", false);
        EditText key = field(in, "Key", kept ? "Saved. Leave empty to keep it" : "Paste the key", true);
        EditText id = field(in, "Cloudflare Access client ID, if you use it", kept && Keys.has(this, Hermes.PASS_ID) ? "Saved. Leave empty to keep it" : "Leave empty if you don't", true);
        EditText pass = field(in, "Cloudflare Access client secret", kept && Keys.has(this, Hermes.PASS) ? "Saved. Leave empty to keep it" : "Leave empty if you don't", true);
        if (was != null) {
            agent.setText(HermesWords.agent(was));
            address.setText(shown().replaceFirst("/p/[^/]+$", ""));
        }
        android.widget.ScrollView all = new android.widget.ScrollView(this);
        all.addView(in);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Connect to Hermes").setView(all).setPositiveButton("Save and try it", null).setNegativeButton("Cancel", null)
                .setNeutralButton("Use a file", (x, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 2)).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);           // the buttons stay above the keyboard
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        // it stays open until what is in it can be right
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String typed = address.getText().toString().strip(), who = agent.getText().toString(), a = HermesWords.address(typed, who), k = key.getText().toString().strip(), i = id.getText().toString().strip(), p = pass.getText().toString().strip();
            boolean moved = was != null && !HermesWords.host(was).equals(HermesWords.host(a));
            if (a == null && HermesWords.address(typed) != null) wrong(agent, "Only letters, numbers, dots and dashes");
            else if (a == null) wrong(address, typed.toLowerCase(Locale.US).startsWith("http://") ? "It has to be https, so the key is never sent in the clear" : "That isn't an address. It looks like nyx.example.com");
            else if (k.isEmpty() && !kept) wrong(key, "She needs a key");
            else if (k.isEmpty() && moved) wrong(key, "That's another computer, so it needs its own key");
            else if (i.isEmpty() != p.isEmpty()) wrong(i.isEmpty() ? id : pass, "The ID and the secret go together");
            else {
                d.dismiss();
                if (moved && i.isEmpty()) for (String x : new String[]{Hermes.PASS_ID, Hermes.PASS}) Keys.forget(this, x);
                if (keep(a, k, i, p)) tryHermes("");
            }
        });
    }

    private static void wrong(EditText e, String why) {
        e.setError(why);
        e.requestFocus();
    }

    /** Whatever isn't empty is stored; all of it or, when the phone can't, none. */
    private boolean keep(String address, String key, String id, String pass) {
        String[] to = {Hermes.ADDRESS, Hermes.KEY, Hermes.PASS_ID, Hermes.PASS}, what = {address, key, id, pass};
        for (int k = 0; k < to.length; k++) {
            if (what[k].isEmpty() || Keys.put(this, to[k], what[k])) continue;
            Hermes.disconnect(this);
            note("This phone wouldn't store that safely, so I didn't keep any of it.");
            return false;
        }
        return true;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent i) {
        if (request == 3 && result == RESULT_OK && i != null && i.getData() != null) mailFile(i.getData());
        if (request != 2 || result != RESULT_OK || i == null || i.getData() == null) return;
        android.net.Uri u = i.getData();
        String key, id, pass, address;
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            org.json.JSONObject o = new org.json.JSONObject(new String(in.readNBytes(10_000), java.nio.charset.StandardCharsets.UTF_8));
            key = o.getString("key");
            id = o.optString("pass_id");
            pass = o.optString("pass");
            address = o.has("address") ? HermesWords.address(o.getString("address")) : "";
            if (key.isBlank() || address == null || id.isEmpty() != pass.isEmpty()) throw new org.json.JSONException("not whole");
        } catch (java.io.IOException | org.json.JSONException | RuntimeException e) {
            note = "That isn't the file, or something in it is missing.";
            return;
        }
        if (id.isEmpty()) for (String x : new String[]{Hermes.PASS_ID, Hermes.PASS}) Keys.forget(this, x);
        if (!keep(address, key, id, pass)) return;
        boolean gone;
        try {
            gone = android.provider.DocumentsContract.deleteDocument(getContentResolver(), u);
        } catch (java.io.IOException | RuntimeException e) {
            gone = false;
        }
        String left = gone ? " The file is deleted." : " Please delete nyx-hermes.json from Downloads now.";
        if (Hermes.ready(this)) tryHermes(left);
        else {
            note("I have the key. Now I need the address." + left);
            hermesForm();
        }
    }

    private void tryHermes(String left) {
        note("Trying it…" + left);
        Hermes.forget();
        Hermes.ask(this, "Say hi in five words.", false, Models.hermes(this), new Hermes.Listener() {
            @Override
            public void doing(String tool) {
            }

            @Override
            public void got(Hermes.Answer a) {
                note = (a.error() == null ? "✓ Hermes answered, with " + a.model().name() + ": " + a.reply().text()
                        : a.error().equals("key") ? "Hermes didn't take that key or pass." : a.error().equals("offline") ? "I couldn't reach Hermes at " + shown() + ". Check the address, or try again when your home computer is on."
                        : a.error().equals("address") ? nowhere() : "Hermes let me in, but " + a.model().name() + " didn't answer.") + left;
                Hermes.forget();
                if (a.error() == null) Models.anew(ConnectActivity.this, () -> {
                    if (!isDestroyed()) draw();
                });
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
