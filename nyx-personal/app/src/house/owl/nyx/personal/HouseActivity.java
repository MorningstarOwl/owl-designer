package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import house.owl.nyx.brain.HouseGate;
import house.owl.nyx.brain.HouseGate.Thing;
import house.owl.nyx.brain.HouseWire;
import house.owl.nyx.brain.HouseWords;

/** Connecting your Home Assistant: find it, sign in on its own page, choose the rooms and things she may use, try one. */
public final class HouseActivity extends Page {
    /** What came of the last thing you did here; and the sign-in that waits for the browser. Static: the page may be made again meanwhile. */
    private static String note;
    private static SignIn waiting;
    private static HouseActivity shown;

    private House.Search search;
    private String room;
    private boolean looking;

    /** `room`: its things to choose from; null is the first page, "" what is in no room. */
    static Intent page(Context c, String room) {
        return new Intent(c, HouseActivity.class).putExtra("room", room).setIdentifier("house " + room);
    }

    @Override
    void start() {
        room = getIntent().getStringExtra("room");
    }

    @Override
    String title() {
        return room == null ? "Home Assistant" : place(room);
    }

    private static String place(String room) {
        return room.isEmpty() ? "Not in a room" : room;
    }

    @Override
    protected void onResume() {
        shown = this;
        super.onResume();
        if (room != null) return;
        if (!House.ready(this)) find();
        else if (House.all == null) look();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (shown == this) shown = null;
        if (search != null) search.close();
        search = null;
    }

    private static void tell(String s) {
        note = s;
        if (shown != null) {
            shown.draw();
            shown.top();
        }
    }

    @Override
    void fill() {
        if (room != null) {
            things();
            return;
        }
        if (note != null) {
            TextView t = k.text(this, note, 16, k.ink(), false);
            t.setPadding(dp(16), dp(14), dp(16), dp(14));
            t.setBackground(Skin.box(this, k.card(), k.accent(), 16));
            t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.bottomMargin = dp(8);
            list.addView(t, p);
        }
        if (House.ready(this)) connected();
        else connect();
    }

    // ------------------------------------------------------------------ before: which one, and how

    private void find() {
        if (search == null) search = new House.Search(this, () -> {
            if (shown == this && !House.ready(this)) draw();
        });
    }

    private void connect() {
        say("With this she works your lights and heating straight from the phone, even when your home computer is off. You choose what she may use. Locks, alarms, garage doors and gates she never touches this way.");
        head("On this Wi-Fi");
        List<House.Found> all = search == null ? List.of() : new ArrayList<>(search.all.values());
        for (House.Found f : all) row(R.drawable.ui_plug, f.name(), f.address().replaceFirst("^https?://", ""), "Connect", true, () -> begin(f.address()));
        if (all.isEmpty()) say("Looking for Home Assistant…");
        row(R.drawable.ui_pin, "Type its address", "If it isn't in the list, or has a web address", null, false, this::type);
    }

    private EditText field(LinearLayout in, String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_URI));
        e.setTypeface(android.graphics.Typeface.DEFAULT);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        in.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    private LinearLayout box() {
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(dp(24), dp(4), dp(24), 0);
        return in;
    }

    private void type() {
        LinearLayout in = box();
        EditText e = field(in, "homeassistant.local:8123", false);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Its address").setMessage("The one you open Home Assistant with in a browser.").setView(in).setPositiveButton("Next", null).setNegativeButton("Cancel", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = HouseWire.address(e.getText().toString());
            if (a == null) e.setError("Only the first part, like homeassistant.local:8123");
            else {
                d.dismiss();
                begin(a);
            }
        });
    }

    /** Which Wi-Fi this is, she may only know with your location: asked for first when the address needs it. */
    private void begin(String base) {
        if (HouseWire.open(base) && !Stay.on(this) && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            then = base;
            new AlertDialog.Builder(this).setTitle("Your home Wi-Fi").setMessage("This address isn't encrypted, so I'll use it on this Wi-Fi only. To know which Wi-Fi I'm on, Android asks for your location. It stays on the phone.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1)).setNegativeButton("Cancel", null).show();
            return;
        }
        tell("Trying " + base.replaceFirst("^https?://", "") + "…");
        Context app = getApplicationContext();
        Hermes.background(() -> {
            String[] wifi = {null};
            String bad = House.check(app, base, wifi);
            runOnUiThread(() -> {
                if (bad != null) tell(bad);
                else if (shown == this) how(base, wifi[0]);
            });
        });
    }

    private String then;

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] said) {
        if (said.length > 0 && said[0] == android.content.pm.PackageManager.PERMISSION_GRANTED && then != null) begin(then);
        else tell("Without your precise location I can't tell your Wi-Fi from another. You can allow it in the phone's settings, or use a secure web address.");
        then = null;
    }

    private void how(String base, String wifi) {
        note = null;
        draw();
        if (Stay.on(this)) {                                 // no browser in a locked kiosk
            token(base, wifi);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Connect to Home Assistant").setMessage("Home Assistant's own page opens, and you sign in there. I never see your password.\n\n"
                        + "Best is a user of my own that isn't an administrator: in Home Assistant, Settings, People. Then you can remove me without touching yours.")
                .setPositiveButton("Sign in", (d, w) -> signIn(base, wifi)).setNegativeButton("Cancel", null).setNeutralButton("Use a token", (d, w) -> token(base, wifi)).show();
    }

    private void signIn(String base, String wifi) {
        Context app = getApplicationContext();
        try {
            if (waiting != null) waiting.close();
            String[] client = {null};
            SignIn s = new SignIn(code -> {
                if (code == null) return;
                boolean ok = House.signedIn(app, base, wifi, client[0], code);
                new android.os.Handler(app.getMainLooper()).post(() -> back(app, ok));
            });
            client[0] = s.client;
            waiting = s;
            // on top of this page rather than in the browser's own window, so that Back leads here
            Bundle b = new Bundle();
            b.putBinder("android.support.customtabs.extra.SESSION", null);
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(s.page(base))).putExtras(b));
            note = "Sign in on Home Assistant's page, then come back here.";
        } catch (IOException | android.content.ActivityNotFoundException e) {
            tell("I need a browser for that, and couldn't open one.");
        }
    }

    private void back(Context app, boolean ok) {
        waiting = null;
        note = ok ? "✓ Signed in. Now choose what she may use." : "Home Assistant let you in, but wouldn't give me a pass. Try once more.";
        House.all = null;
        // closes the browser page on top of this one; where Android doesn't allow it, that page says to go back
        startActivity(page(this, null).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        if (shown != null) shown.onResume();
    }

    private void token(String base, String wifi) {
        LinearLayout in = box();
        EditText e = field(in, "Paste the token", true);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("A long-lived token").setMessage("In Home Assistant: your name at the bottom left, Security, Long-lived access tokens, Create token.\n\nIt lasts ten years for whoever has it. It is kept encrypted on this phone.")
                .setView(in).setPositiveButton("Save and try it", null).setNegativeButton("Cancel", null).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String t = e.getText().toString().strip();
            if (!t.matches("[\\w.~+/=-]{20,2000}")) {
                e.setError("That isn't a whole token");
                return;
            }
            d.dismiss();
            if (!House.keep(this, base, wifi, House.TOKEN, t, null)) {
                tell("This phone wouldn't store the token safely, so I didn't keep it.");
                return;
            }
            note = null;
            look();
        });
    }

    // ------------------------------------------------------------------ after: what she may use

    private void look() {
        if (looking) return;
        looking = true;
        draw();
        Context app = getApplicationContext();
        Hermes.background(() -> {
            String bad = null;
            try {
                House.look(app);
            } catch (House.Trouble t) {
                bad = t.why.equals("key") ? (House.things(this).isEmpty() ? "Home Assistant didn't accept that. Sign in, or check the token and try again." : "Home Assistant doesn't know my pass any more. Sign in again and everything you chose stays.") : House.why(t);
            }
            String s = bad;
            runOnUiThread(() -> {
                looking = false;
                if (s != null) note = s;
                if (shown == this) draw();
            });
        });
    }

    private void connected() {
        House.All all = House.all;
        List<Thing> mine = House.things(this);
        boolean bad = Health.refused(this, Health.HOUSE);
        head("What she may use");
        if (bad) {
            say(mine.isEmpty() ? "Nothing chosen yet." : "You chose " + count(mine.size()) + ".");
            row(R.drawable.ui_key, "Sign in again", null, null, true, () -> begin(Keys.get(this, Keys.has(this, House.HOME) ? House.HOME : House.AWAY)));
        } else if (all == null) {
            say(looking ? "Asking Home Assistant what there is…" : mine.isEmpty() ? "Nothing chosen yet." : "I can't reach Home Assistant now, so this can't be changed. You chose " + count(mine.size()) + ".");
            if (!looking) row(R.drawable.ui_plug, "Ask again", null, null, false, () -> {
                note = null;
                look();
            });
        } else {
            Set<String> ids = ids(mine);
            Map<String, int[]> rooms = new LinkedHashMap<>();
            List<Thing> lights = new ArrayList<>();
            for (Thing t : all.things()) {
                int[] n = rooms.computeIfAbsent(t.room(), r -> new int[2]);
                n[1]++;
                if (ids.contains(t.id())) n[0]++;
                else if (t.kind().equals(HouseGate.LIGHT)) lights.add(t);
            }
            if (mine.isEmpty() && !lights.isEmpty()) row(R.drawable.ui_sun, "Start with all the lights", count(lights.size()) + ". You can change each one after.", "Add", true, () -> {
                House.choose(this, lights);
                tell("✓ She can use your lights. Tap a room to change that, or try one below.");
            });
            List<String> names = new ArrayList<>(rooms.keySet());
            names.sort((a, b) -> a.isEmpty() ? 1 : b.isEmpty() ? -1 : a.compareToIgnoreCase(b));
            for (String r : names) row(R.drawable.ui_cards, place(r), null, rooms.get(r)[0] + " of " + rooms.get(r)[1], false, () -> startActivity(page(this, r)));
            if (names.isEmpty()) say("There is nothing here she can use. It may be that this user isn't allowed to see anything.");
            say((all.refused() == 0 ? "" : "Left out for good: " + all.refused() + (all.refused() == 1 ? " lock, alarm, door or gate. " : " locks, alarms, doors and gates. ")) + "Scenes, scripts and the rest go through Hermes.");
        }
        Thing one = mine.stream().filter(t -> t.kind().equals(HouseGate.LIGHT)).findFirst().orElse(null);
        if (one != null && !bad) {
            head("Try it");
            row(R.drawable.ui_check, "Turn on: " + one.name(), one.room().isEmpty() ? null : one.room(), null, false, () -> attempt(one, "on"));
            row(R.drawable.ui_check, "Turn off: " + one.name(), one.room().isEmpty() ? null : one.room(), null, false, () -> attempt(one, "off"));
        }
        head("Connection");
        String home = Keys.get(this, House.HOME), away = Keys.get(this, House.AWAY), wifi = Keys.get(this, House.WIFI);
        if (home != null) {
            boolean open = HouseWire.open(home);
            row(R.drawable.ui_plug, open ? "At home" : "Address", home.replaceFirst("^https?://", "") + (!open ? "\nEncrypted, so it works anywhere" : wifi == null ? "" : "\nOnly on " + wifi.replace("\n", ", ").replace("\"", "")), state(bad), bad, open ? this::thisWifi : () -> {
                House.all = null;
                note = null;
                look();
            });
            if (open) row(R.drawable.ui_pin, "Away from home", away != null ? away.replaceFirst("^https://", "") : "Without a secure web address she uses Hermes when you're out", away == null ? "Add" : "On", false, this::away);
        }
        if (all != null && all.admin()) say("You signed in as an administrator. She only uses what you chose, but a user of her own that isn't one would be safer if this phone is ever lost.");
        row(R.drawable.ui_stop, "Disconnect", null, null, false, () -> new AlertDialog.Builder(this).setTitle("Disconnect from Home Assistant?").setMessage(Keys.has(this, House.TOKEN) ? "I forget the token and what you chose. Delete the token in Home Assistant too, under Security in your profile." : "I forget what you chose, and end my sign-in there.")
                .setPositiveButton("Disconnect", (d, w) -> {
                    House.disconnect(this);
                    tell("Disconnected from Home Assistant.");
                    find();
                }).setNegativeButton("Cancel", null).show());
    }

    private static String state(boolean bad) {
        return bad ? ATTENTION : WORKING;
    }

    private static String count(int n) {
        return n == 1 ? "1 thing" : n + " things";
    }

    private static Set<String> ids(List<Thing> l) {
        Set<String> s = new HashSet<>();
        for (Thing t : l) s.add(t.id());
        return s;
    }

    private void attempt(Thing t, String act) {
        tell("One moment…");
        House.run(this, new HouseWords.Plan(act, null, null, List.of(t), t.name(), List.of(), null), s -> tell("✓ " + s), bad -> tell(House.why(bad)));
    }

    /** One room's things: each on or off. */
    private void things() {
        House.All all = House.all;
        if (all == null) {
            finish();                                        // made again after the app was away: the first page asks once more
            return;
        }
        List<Thing> here = new ArrayList<>();
        for (Thing t : all.things()) if (t.room().equals(room)) here.add(t);
        Set<String> mine = ids(House.things(this));
        boolean every = here.stream().allMatch(t -> mine.contains(t.id()));
        flip("All of them", null, every, () -> change(here, !every));
        String last = "";
        for (Thing t : here) {
            String h = switch (t.kind()) {
                case HouseGate.LIGHT -> "Lights";
                case HouseGate.SWITCH -> "Switches and plugs";
                case HouseGate.FAN -> "Fans";
                case HouseGate.CLIMATE -> "Heating and cooling";
                case HouseGate.MEDIA -> "TVs and speakers";
                case HouseGate.COVER -> "Blinds and curtains";
                default -> "She can only look at these";
            };
            if (!h.equals(last)) head(h);
            last = h;
            boolean on = mine.contains(t.id());
            flip(t.name(), t.id(), on, () -> change(List.of(t), !on));
        }
    }

    private void change(List<Thing> some, boolean add) {
        Set<String> ids = ids(some);
        List<Thing> next = new ArrayList<>();
        // with their names and rooms as they are now, and without what is gone
        for (Thing t : House.all.things()) if (ids.contains(t.id()) ? add : ids(House.things(this)).contains(t.id())) next.add(t);
        House.choose(this, next);
        changed();
    }

    // ------------------------------------------------------------------ at home and away

    private void thisWifi() {
        Context app = getApplicationContext();
        Hermes.background(() -> {
            House.Wifi w = House.wifi(app);
            runOnUiThread(() -> {
                String known = Keys.get(this, House.WIFI);
                if (w == null || w.name() == null) tell(w == null ? "The phone isn't on Wi-Fi right now." : "I can't see which Wi-Fi this is. Turn on Location in the phone's settings.");
                else if (known != null && List.of(known.split("\n")).contains(w.name())) {
                    House.all = null;
                    note = null;
                    look();
                } else new AlertDialog.Builder(this).setTitle("Is this your home too?").setMessage("You're on " + w.name().replace("\"", "") + ". I only use the address at home on Wi-Fi you call yours, because it isn't encrypted.")
                        .setPositiveButton("Yes, use it here", (d, x) -> {
                            Keys.put(this, House.WIFI, known == null ? w.name() : known + "\n" + w.name());
                            House.all = null;
                            note = null;
                            look();
                        }).setNegativeButton("No", null).show();
            });
        });
    }

    private void away() {
        String was = Keys.get(this, House.AWAY), own = House.all == null ? null : House.all.outside();
        LinearLayout in = box();
        EditText e = field(in, "https://home.example.com", false);
        e.setText(was != null ? was : own == null ? "" : own);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Away from home").setMessage((was == null && own != null ? "Home Assistant says this is its address on the internet. " : "The address you use when you're out. ") + "It has to be https. I send my pass there, so use only your own.").setView(in)
                .setPositiveButton("Save and try it", null).setNegativeButton("Cancel", null);
        if (was != null) b.setNeutralButton("Remove", (d, w) -> {
            Keys.forget(this, House.AWAY);
            draw();
        });
        AlertDialog d = b.create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String typed = e.getText().toString().strip(), a = HouseWire.address(typed);
            if (a == null || HouseWire.open(a)) {
                e.setError(a == null ? "That isn't an address. It looks like https://home.example.com" : "It has to be https");
                return;
            }
            d.dismiss();
            tell("Trying it…");
            Context app = getApplicationContext();
            Hermes.background(() -> {
                String bad = House.check(app, a, new String[1]);
                runOnUiThread(() -> {
                    if (bad == null && !Keys.put(this, House.AWAY, a)) tell("This phone wouldn't store that.");
                    else tell(bad == null ? "✓ That works. She can use the house when you're out too, while the phone is unlocked." : bad);
                });
            });
        });
    }
}
