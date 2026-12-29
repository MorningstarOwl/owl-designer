package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import house.owl.nyx.brain.Keep;

/** Between her and the screen or the car: notes for the history what was asked and what she said last about it. */
final class Noter implements Hands.Ui {
    private final Context c;
    private final Hands.Ui to;
    private String tool, action, who, heard, id, by, response, session;
    private long at;
    private boolean noted;

    Noter(Context c, Hands.Ui to) {
        this.c = c;
        this.to = to;
    }

    /** Something was asked; it is kept once she says something about it. */
    void begin(String tool, String action, String who, String heard) {
        this.tool = tool;
        this.action = action;
        this.who = tool.matches("text|reply|mail|read_messages|contact") ? known(who) : who;
        this.heard = heard;
        id = UUID.randomUUID().toString();
        at = System.currentTimeMillis();
        by = response = session = null;
        noted = false;
        History.touch(c);
    }

    /** Only a name from your contacts: "text Sam the surprise is Friday" can arrive as one long name, and the rest are the words of the text. */
    private String known(String who) {
        if (who == null || who.isBlank()) return null;
        String[] w = who.strip().split("\\s+");
        for (int n = Math.min(3, w.length); n > 0; n--) {
            String name = String.join(" ", java.util.Arrays.copyOf(w, n));
            if (!People.find(c, name).isEmpty()) return name;
        }
        return null;
    }

    void from(Hermes.Answer a) {
        by = a.model().name();
        response = a.response();
        session = a.session();
    }

    private void drop() {
        id = null;
    }

    /** `line` is null when she only opens something: that is kept too, but never over words she said before it. */
    private void said(String line) {
        if (id == null || line == null && noted) return;
        noted = true;
        // the words, not the links
        History.put(c, id, at, Keep.of(tool, action, who, heard, house.owl.nyx.brain.CloudWords.spoken(line)), by, response, session);
    }

    @Override
    public void say(String line) {
        said(line);
        to.say(line);
    }

    @Override
    public void ask(String line, List<Hands.Choice> choices) {
        said(line);
        to.ask(line, choices);
    }

    @Override
    public void part(String line, Runnable then) {
        said(line);
        to.part(line, then);
    }

    @Override
    public void after(String line, List<Hands.Choice> choices) {
        said(line);
        to.after(line, choices);
    }

    @Override
    public void offer(String shown, String spoken, String credit, List<Hands.Choice> choices, Consumer<String> answer) {
        said(shown);
        to.offer(shown, spoken, credit, choices, answer);
    }

    @Override
    public void tell(String line, String credit) {
        said(line);
        to.tell(line, credit);
    }

    @Override
    public void sources(List<house.owl.nyx.brain.CloudWords.Source> pages, String suggestions) {
        to.sources(pages, suggestions);
    }

    @Override
    public void working(String line) {
        to.working(line);
    }

    @Override
    public int wait(String line) {
        return to.wait(line);
    }

    @Override
    public boolean waiting(int ticket) {
        return to.waiting(ticket);
    }

    @Override
    public void soon(String line, String detail, Runnable then) {
        said(line);
        to.soon(line, detail, then);
    }

    @Override
    public void listenFor(String question, Consumer<String> answer) {
        said(question);
        to.listenFor(question, answer);
    }

    @Override
    public void review(String title, String detail, String yes, Hands.Aloud aloud, Runnable then) {
        said(title);
        to.review(title, detail, yes, aloud, then);
    }

    @Override
    public void open(Intent i, String line) {
        said(line);
        to.open(i, line);
    }

    @Override
    public void quiet() {
        to.quiet();
    }

    @Override
    public void unlock(String heard) {
        drop();                                           // it is asked again once you have
        to.unlock(heard);
    }

    @Override
    public void allow(String heard, String[] permissions) {
        drop();
        to.allow(heard, permissions);
    }

    @Override
    public void think(String heard, boolean hermes) {
        to.think(heard, hermes);
    }
}
