package house.owl.nyx.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

/**
 * The whole email before it goes: who it is from and to, the subject and every word, all of it yours to change. The only place in the app
 * that sends one, and only from a real tap on Send. A draft lives in memory: leave it for long and it is gone, never sent.
 */
public final class DraftActivity extends Activity {
    private static DraftActivity now;
    private static Mail.Draft next;

    private Mail.Draft d;
    private EditText subject, body;
    private TextView status;
    private Button send;
    private boolean busy;

    static Intent intent(Context c, Mail.Draft d) {
        next = d;
        return new Intent(c, DraftActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    private Skin k;

    static boolean open() {
        return now != null && !now.isFinishing() && !now.busy;
    }

    static void drop() {
        if (now != null) now.finish();
    }

    /** "Make it shorter": the text as it stands on the screen, with your own edits, goes back for that change. */
    static void change(String what, Consumer<Boolean> then) {
        DraftActivity a = now;
        if (a == null) {
            then.accept(false);
            return;
        }
        a.busy(true, "Changing it…");
        Mail.ask(a, a.d, what, "Subject: " + a.subject.getText() + "\n\n" + a.body.getText(), ok -> {
            if (a.isDestroyed()) return;
            a.busy(false, null);
            if (ok) a.show();
            then.accept(ok);
        });
    }

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        Comfort.dress(this, base);
    }

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        k = Skin.of(this);
        d = next;
        next = null;
        if (d == null) {                                  // Android threw the app out of memory, and the draft with it
            finish();
            return;
        }
        now = this;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(dp(20), dp(16), dp(20), dp(16));
        in.addView(text(22, k.accent(), "Your email"));
        in.addView(text(16, k.ink(), "To: " + d.name + "\n" + d.to));
        in.addView(text(14, k.quiet(), "From: " + d.account));
        if (d.note != null) in.addView(text(15, k.accent(), d.note));
        in.addView(text(13, k.quiet(), "Subject"));
        subject = field(false);
        in.addView(subject);
        in.addView(text(13, k.quiet(), "Message"));
        body = field(true);
        in.addView(body);
        in.addView(text(13, k.quiet(), "Change anything you like, or hold the side button and say how, like “make it shorter”."));
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(in);
        l.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        status = text(15, k.accent(), "");
        status.setPadding(dp(20), dp(6), dp(20), 0);
        l.addView(status);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(8), dp(16), dp(12));
        row.addView(button("Throw away", k.card(), k.ink(), this::ask), new LinearLayout.LayoutParams(0, dp(50), 1));
        send = button("Send", k.accent(), k.on(), this::send);
        send.setFilterTouchesWhenObscured(true);          // no tap through something another app draws over it
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(50), 1);
        p.leftMargin = dp(12);
        row.addView(send, p);
        l.addView(row);
        l.setOnApplyWindowInsetsListener((v, i) -> {
            android.graphics.Insets e = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(e.left, e.top, e.right, e.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(l);
        k.window(this);
        show();
    }

    private void show() {
        subject.setText(d.subject);
        body.setText(d.body);
    }

    private void busy(boolean on, String line) {
        busy = on;
        for (android.view.View v : new android.view.View[]{send, subject, body}) v.setEnabled(!on);
        status.setText(line == null ? "" : line);
    }

    private void send() {
        if (busy) return;
        String s = subject.getText().toString().strip(), text = body.getText().toString().strip();
        if (text.isEmpty()) {
            status.setText("There's nothing in it yet.");
            return;
        }
        busy(true, "Sending…");
        Context app = getApplicationContext();
        Hermes.background(() -> {
            String why = null;
            try {
                Gmail.send(app, d.account, d.to, s, text, d.answers);
            } catch (Gmail.Trouble e) {
                why = e.why;
            } catch (RuntimeException e) {
                why = "google";
            }
            Journal.put(app, "email sent", "ok", why == null, "why", why, "reply", d.answers != null);
            String bad = why;
            runOnUiThread(() -> {
                if (bad == null) {
                    if (!isFinishing()) finish();
                    Assistant.tell("Sent.");
                    return;
                }
                String line = bad.equals("unsure") ? "I couldn't tell whether that went. Look in Sent in Gmail before you try again." : "Not sent. " + Mail.trouble(bad);
                if (isDestroyed()) {
                    Assistant.tell(line);
                    return;
                }
                busy(false, line);
            });
        });
    }

    private void ask() {
        if (busy) return;
        new AlertDialog.Builder(this).setMessage("Throw this email away?").setPositiveButton("Throw away", (x, w) -> finish()).setNegativeButton("Keep it", null).show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        ask();
    }

    @Override
    protected void onDestroy() {
        if (now == this) now = null;
        super.onDestroy();
    }

    private EditText field(boolean many) {
        EditText e = new EditText(this);
        e.setTextColor(k.ink());
        e.setTextSize(17);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT | (many ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(Skin.box(this, k.card(), k.line(), 14));
        if (many) e.setMinLines(6);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.bottomMargin = dp(12);
        e.setLayoutParams(p);
        return e;
    }

    private TextView text(int sp, int colour, String s) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(colour);
        t.setText(s);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private Button button(String s, int back, int colour, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(colour);
        b.setBackground(Skin.box(this, back, k.line(), 24));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
