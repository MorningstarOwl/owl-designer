package house.owl.nyx.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** Which model Hermes answers with: the short list, then everything it offers, with a search box. */
public final class ModelsActivity extends Activity {
    private LinearLayout list;
    private String find = "";

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        int p = dp(20);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(p, p, p, p);
        l.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime());
            v.setPadding(p, i.top + p, p, i.bottom + p);
            return in;
        });
        EditText e = new EditText(this);
        e.setHint("Find a model");
        e.setSingleLine();
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int c, int d) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                find = s.toString().toLowerCase(Locale.US).strip();
                fill();
            }
        });
        l.addView(e);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(list);
        ScrollView s = new ScrollView(this);
        s.addView(l);
        setContentView(s);
        fill();
        l.setFocusableInTouchMode(true);
        l.requestFocus();                                   // or the keyboard covers the list
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void fill() {
        list.removeAllViews();
        String head = "";
        for (Models.Model m : Models.all(this)) {
            if (!(m.name() + " " + m.id() + " " + m.from()).toLowerCase(Locale.US).contains(find)) continue;
            String h = m.first() ? "Good picks" : m.home() ? "More on WiseOwl" : m.from();
            if (!h.equals(head)) line(head = h, 14, 0.6f).setPadding(0, dp(20), 0, dp(4));
            boolean on = m.equals(Models.now(this));
            String use = Models.use(this, m);
            TextView t = line((on ? "● " : "○ ") + m.name() + "\n" + (m.home() ? "On WiseOwl · free · stays home, except web searches" : "Cloud · billed to your " + m.from() + " account")
                    + (m.note() != null ? "\n⚠ " + m.note() : "") + (use != null ? "\n" + use : ""), 17, 1);
            t.setPadding(0, dp(10), 0, dp(10));
            t.setOnClickListener(v -> {
                if (m.note() == null) pick(m);
                else new AlertDialog.Builder(this).setTitle(m.name()).setMessage(m.note() + ".").setPositiveButton("Use it anyway", (d, w) -> pick(m)).setNegativeButton("Cancel", null).show();
            });
        }
    }

    private void pick(Models.Model m) {
        Models.pick(this, m);
        Hermes.forget();
        fill();
    }

    private TextView line(String s, int sp, float alpha) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setAlpha(alpha);
        list.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }
}
