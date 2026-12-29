package house.owl.nyx.personal;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Map;
import java.util.TreeMap;

/** The Cast button: pick a room and allow it, or see where the sound goes, set how loud, and stop. */
public final class CastActivity extends Activity {
    private LinearLayout box;
    private Cast.Search search;
    private Map<String, Cast.Room> rooms = new TreeMap<>();
    private boolean asking, looked;
    private SeekBar loud;
    private final Runnable heard = () -> {
        if (loud != null) loud.setProgress(Cast.level);
    };

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        Comfort.dress(this, base);
    }

    @Override
    protected void onCreate(Bundle b) {
        if (!Skin.of(this).dark()) setTheme(android.R.style.Theme_DeviceDefault_Light_Dialog);
        super.onCreate(b);
        setTitle("Cast to a room");
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(p, p / 2, p, p / 2);
        setContentView(box);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Cast.shown = this::draw;
        Cast.heard.add(heard);
        search = new Cast.Search(this, all -> {
            rooms = new TreeMap<>(all);
            draw();
        });
        box.postDelayed(() -> {
            looked = true;
            draw();
        }, 4000);
        draw();
    }

    @Override
    protected void onStop() {
        Cast.shown = null;
        Cast.heard.remove(heard);
        if (search != null) search.close();
        search = null;
        super.onStop();
    }

    private void draw() {
        if (isFinishing() || search == null) return;
        box.removeAllViews();
        loud = null;
        Cast.Room now = Cast.room;
        if (now != null) {
            boolean there = Cast.playing && (!Cast.picture || Cast.showing);
            say(!there ? "Connecting to " + now.name() + "…" : Cast.picture ? "Your screen is on the TV in " + now.name() + ". This phone is muted meanwhile. Locking it ends the cast."
                    : "Playing in " + now.name() + ". This phone is muted meanwhile.");
            if (Cast.picture) {
                CheckBox f = new CheckBox(this);
                f.setText("Fill the TV. Turn this off if a very wide film loses its sides.");
                f.setTextSize(16);
                f.setChecked(Cast.fill);
                f.setOnCheckedChangeListener((v, on) -> Cast.fill = on);
                box.addView(f, new LinearLayout.LayoutParams(-1, -2));
            }
            say("Volume there. This phone's volume buttons change it too.");
            SeekBar s = loud = new SeekBar(this);
            s.setContentDescription("Volume in " + now.name());
            s.setMax(100);
            s.setProgress(Cast.level);
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar b, int v, boolean yours) {
                    if (yours) Cast.loud(CastActivity.this, v);
                }

                @Override public void onStartTrackingTouch(SeekBar b) {}
                @Override public void onStopTrackingTouch(SeekBar b) {}
            });
            box.addView(s, new LinearLayout.LayoutParams(-1, -2));
            button("Stop casting", () -> Cast.stop(this));
            return;
        }
        if (Cast.ended != null) say(Cast.ended);
        if (rooms.isEmpty()) say(looked ? "I can't find a room to cast to. Is this phone on the house's Wi-Fi?" : "Looking for rooms…");
        else {
            boolean tv = rooms.values().stream().anyMatch(r -> r.screen() > 0);
            say("Android asks each time. " + (tv ? "Screen and sound: the TV shows whatever is on this phone, notifications too, until you stop or lock it. " : "")
                    + "Sound only: I take just the sound, and the phone may lock. Spotify stays silent" + (tv ? " and Netflix stays black." : "."));
        }
        rooms.values().stream().sorted(java.util.Comparator.comparing(Cast.Room::name)).forEach(r -> {
            if (r.screen() > 0) button(r.name() + ": screen and sound", () -> ask(r, true));
            button(r.name() + ": sound only", () -> ask(r, false));
        });
    }

    private void ask(Cast.Room r, boolean picture) {
        if (asking) return;
        if (Cast.key(this) == null) {
            Cast.ended = "This phone has no cast key yet. It comes over the cable, from your home computer.";
            draw();
            return;
        }
        asking = true;
        CastService.next = r;
        CastService.nextPicture = picture;
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()), 1);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent i) {
        asking = false;
        if (result != RESULT_OK || i == null) {
            CastService.next = null;
            return;
        }
        startForegroundService(new Intent(this, CastService.class).putExtra(CastService.RESULT, result).putExtra(CastService.DATA, i));
        finish();                                                                // back to what you were playing
    }

    private void say(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setPadding(0, box.getPaddingTop() / 2, 0, box.getPaddingTop() / 2);
        box.addView(t);
    }

    private void button(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        box.addView(b, new LinearLayout.LayoutParams(-1, -2));
    }
}
