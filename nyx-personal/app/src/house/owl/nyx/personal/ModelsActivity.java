package house.owl.nyx.personal;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.Locale;

/** Which model Hermes answers with: the short list, then everything it offers, with a search box. */
public final class ModelsActivity extends Page {
    private EditText box;
    private String find = "";

    @Override
    String title() {
        return "Model";
    }

    @Override
    void fill() {
        if (box == null) {
            box = new EditText(this);
            box.setHint("Find a model");
            box.setSingleLine();
            box.setTextSize(17);
            box.setTextColor(k.ink());
            box.setHintTextColor(k.quiet());
            box.setPadding(dp(18), 0, dp(18), 0);
            box.setBackground(Skin.box(this, k.card(), k.line(), 26));
            box.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int c, int d) {
                }

                @Override
                public void onTextChanged(CharSequence s, int a, int c, int d) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    find = s.toString().toLowerCase(Locale.US).strip();
                    list.removeViews(1, list.getChildCount() - 1);          // the box keeps its place, and the keyboard
                    models();
                }
            });
            list.setFocusableInTouchMode(true);                             // or the keyboard covers the list
        }
        list.addView(box, new LinearLayout.LayoutParams(-1, dp(52)));
        models();
    }

    private void models() {
        String head = "";
        Models.Model now = Models.now(this);
        for (Models.Model m : Models.all(this)) {
            if (!(m.name() + " " + m.id() + " " + m.from()).toLowerCase(Locale.US).contains(find)) continue;
            String h = m.first() ? "Good picks" : m.home() ? "More at home" : m.from();
            if (!h.equals(head)) head(head = h);
            boolean on = m.equals(now);
            String use = Models.use(this, m);
            row(on ? R.drawable.ui_check : m.home() ? R.drawable.ui_plug : R.drawable.ui_brain, m.name(), (m.home() ? "On your home computer · free · stays home, except web searches" : "Cloud · billed to your " + m.from() + " account")
                    + (m.note() != null ? "\n⚠ " + m.note() : "") + (use != null ? "\n" + use : ""), on ? "In use" : "Use", on, () -> {
                if (m.note() == null) pick(m);
                else new AlertDialog.Builder(this).setTitle(m.name()).setMessage(m.note() + ".").setPositiveButton("Use it anyway", (d, w) -> pick(m)).setNegativeButton("Cancel", null).show();
            });
        }
    }

    private void pick(Models.Model m) {
        Models.pick(this, m);
        Hermes.forget();
        draw();
    }
}
