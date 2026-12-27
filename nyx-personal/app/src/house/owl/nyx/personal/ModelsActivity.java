package house.owl.nyx.personal;

import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.Locale;

import house.owl.nyx.brain.CloudWords;

/** Which model she thinks with: the short list, then everything there is, with a search box. And what they cost. */
public final class ModelsActivity extends Page {
    private EditText box;
    private String find = "";

    @Override
    String title() {
        return "Model";
    }

    @Override
    void start() {
        Models.refresh(this, true, () -> {
            if (isDestroyed()) return;
            if (find.isEmpty()) draw();
            else {
                list.removeViews(1, list.getChildCount() - 1);
                models();
            }
        });
    }

    @Override
    void fill() {
        if (box == null) box = search("Find a model", s -> {
            find = s;
            list.removeViews(1, list.getChildCount() - 1);          // the box keeps its place, and the keyboard
            models();
        });
        list.addView(box, new LinearLayout.LayoutParams(-1, -2));
        models();
    }

    private void models() {
        String head = "";
        Models.Model now = Models.now(this);
        if (find.isEmpty()) {
            row(R.drawable.ui_list, OptionsActivity.name(OptionsActivity.SPEND), Models.sofar(this), null, Models.over(this), () -> startActivity(OptionsActivity.page(this, OptionsActivity.SPEND)));
            if (!Models.all(this).contains(now) && Models.ready(this)) {
                head("In use");
                say(now.name() + ", " + now.place() + (now.id().isEmpty() ? ". Hermes hasn't said yet which models it has." : ". It isn't in the list right now."));
            }
        }
        for (Models.Model m : Models.all(this)) {
            if (!(m.name() + " " + m.id() + " " + m.from()).toLowerCase(Locale.US).contains(find)) continue;
            String h = m.first() ? "Good picks" : m.home() ? "More at home" : m.from();
            if (!h.equals(head)) head(head = h);
            boolean on = m.equals(now);
            String use = Models.use(this, m);
            row(on ? R.drawable.ui_check : m.home() ? R.drawable.ui_plug : R.drawable.ui_brain, m.name(), (m.kind() != null && m.first() ? m.kind() + " · " : "") + (m.home() ? "On your home computer · free · stays home, except web searches" : m.own() != null ? "Cloud · " + CloudWords.name(m.own()) + ", with your key" : "Cloud · through Hermes, billed to its " + m.from() + " account")
                    + (m.note() != null ? "\n⚠ " + m.note() : "") + (use != null ? "\n" + use : ""), on ? "In use" : "Use", on, () -> {
                if (m.note() == null) pick(m);
                else new AlertDialog.Builder(this).setTitle(m.name()).setMessage(m.note() + ".").setPositiveButton("Use it anyway", (d, w) -> pick(m)).setNegativeButton("Cancel", null).show();
            });
        }
        if (Models.all(this).isEmpty() && !Models.ready(this)) say("She has only the phone's own small model. Connect Hermes, or give her a key for Claude, ChatGPT or Gemini.");
        if (find.isEmpty()) row(R.drawable.ui_key, "Claude, ChatGPT or Gemini with your own key", "For when Hermes is off, or without it", null, false, () -> startActivity(new android.content.Intent(this, ConnectActivity.class)));
    }

    private void pick(Models.Model m) {
        Models.pick(this, m);
        Hermes.forget();
        draw();
    }
}
