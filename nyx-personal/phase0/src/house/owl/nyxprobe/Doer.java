package house.owl.nyxprobe;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.AlarmClock;

import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Does what was asked and says so. The log gets the kind of request and whether it worked, never the words. */
final class Doer {
    private Doer() {
    }

    /** open: how to bring up Google Maps from here. say: her answer, shown and spoken. */
    static void run(Context c, String heard, Consumer<Intent> open, Consumer<String> say, BiConsumer<String, String> text) {
        Words.Ask a = Words.parse(heard);
        boolean locked = c.getSystemService(KeyguardManager.class).isKeyguardLocked();
        Log0.put(c, 1, "asked", "kind", a.kind().name(), "locked", locked);
        switch (a.kind()) {
            case TIMER -> clock(c, new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, a.seconds()),
                    "Timer set for " + Words.spoken(a.seconds()) + ".", say);
            case ALARM -> clock(c, new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.hour())
                            .putExtra(AlarmClock.EXTRA_MINUTES, a.minute()),
                    String.format(Locale.US, "Alarm set for %d:%02d %s.", a.hour() % 12 == 0 ? 12 : a.hour() % 12, a.minute(),
                            a.hour() < 12 ? "AM" : "PM"), say);
            // personal things need an unlocked phone (the proposal's safety rules)
            case READ -> say.accept(locked ? "Unlock the phone and I'll read it to you." : Messages.newest(c));
            // only ever starts the card: Panel sends after your tap
            case TEXT -> {
                if (locked) say.accept("Unlock the phone and I'll write it.");
                else text.accept(a.what(), a.body());
            }
            case FIND -> Maps.search(c, a.what(), open, say);
            case NAVIGATE -> Maps.navigate(c, a.what(), open, say);
            case NONE -> say.accept("I heard: " + heard + ". I'm only the test app. Try a timer, an alarm with AM or PM, "
                    + "reading your latest message, texting someone, or finding a place.");
        }
    }

    private static void clock(Context c, Intent i, String done, Consumer<String> say) {
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ComponentName who = i.resolveActivity(c.getPackageManager());
        String error = who == null ? "no clock app" : null;
        if (who != null) {
            try {
                c.startActivity(i);
            } catch (RuntimeException e) {
                error = e.getClass().getSimpleName();
            }
        }
        Log0.put(c, 4, "clock by voice", "action", i.getAction(), "error", error);
        say.accept(error == null ? done : "The clock wouldn't take that.");
    }
}
