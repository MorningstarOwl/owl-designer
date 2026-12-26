package house.owl.nyx.casttest;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** One button per round, a stop button and the last measurement. Every capture starts with Android's own question; drive.py does the rest. */
public final class MainActivity extends Activity {
    private static final int PERMISSION = 1, CONSENT = 2;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button[] rounds;
    private boolean picture;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (getIntent().getIntExtra("tone", 0) > 1) tone(getIntent().getIntExtra("tone", 0), getIntent().getIntExtra("amp", 3000));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        text(box, "Nyx cast test", 26);
        text(box, "Round 1 measures sound and picture, Round 2 sound only.\n\nTap the round you were asked for and allow it, then leave "
                + "the phone alone. The computer plays the apps and turns the screen off by itself.\n\nOnly loudness and brightness "
                + "numbers are kept.", 16);
        rounds = new Button[] {button(box, "Round 1", () -> begin(true)), button(box, "Round 2", () -> begin(false))};
        button(box, "Stop", () -> stopService(new Intent(this, CaptureService.class)));
        status = text(box, "", 17);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(new Runnable() {
            @Override public void run() {
                status.setText(CaptureService.last);
                for (Button b : rounds) b.setEnabled(!CaptureService.running);
                ui.postDelayed(this, 500);
            }
        });
    }

    @Override protected void onPause() {
        ui.removeCallbacksAndMessages(null);
        super.onPause();
    }

    private void begin(boolean withPicture) {
        picture = withPicture;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, PERMISSION);
            return;
        }
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        startActivityForResult(m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()), CONSENT);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin(picture);
        else CaptureService.last = "Android needs your OK for audio before it allows any capture.";
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != CONSENT) return;
        if (result != RESULT_OK || data == null) {
            CaptureService.last = "Capture was not allowed.";
            return;
        }
        startForegroundService(new Intent(this, CaptureService.class).putExtra("result", result).putExtra("data", data)
                .putExtra("picture", picture));
    }

    private TextView text(LinearLayout box, String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, 0, 0, (int) (14 * getResources().getDisplayMetrics().density));
        box.addView(t);
        return t;
    }

    private Button button(LinearLayout box, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        box.addView(b);
        return b;
    }

    /** "am start ... --ei tone 20": 440 Hz for that many seconds ("--ei amp 30" can't be heard) and no capture, so another app's cast has something to send. */
    private void tone(int seconds, int amp) {
        int rate = 48000;
        short[] pcm = new short[rate];
        for (int s = 0; s < pcm.length; s++) pcm[s] = (short) (amp * Math.sin(2 * Math.PI * 440 * s / rate));
        android.media.AudioTrack t = new android.media.AudioTrack.Builder()
                .setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
        t.write(pcm, 0, pcm.length);
        t.setLoopPoints(0, pcm.length, seconds - 1);
        t.play();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(t::release, seconds * 1000L + 200);
    }
}
