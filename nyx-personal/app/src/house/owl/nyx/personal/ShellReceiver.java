package house.owl.nyx.personal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;

import house.owl.nyx.brain.HermesWords;
import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.PhoneRules;

/**
 * Lets the connected computer ask her something, for tests: only the shell and the system hold the DUMP permission this
 * asks for. A call to a new number and a text still need a tap.
 */
public final class ShellReceiver extends BroadcastReceiver {
    private static String shown(Move m) {
        return m.json();
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (i.hasExtra("rehearse")) Car.rehearse(i.getStringExtra("rehearse").equals("on"));   // first of all: nothing is sent and nobody called, for ten minutes
        String now = i.getStringExtra("now");             // an exam written for one day
        if (now != null) {
            java.time.LocalDateTime day = java.time.LocalDateTime.parse(now);
            long until = android.os.SystemClock.elapsedRealtime() + 15_000;           // and then it is today again
            PhoneRules.clock = () -> android.os.SystemClock.elapsedRealtime() < until ? day : java.time.LocalDateTime.now();
        } else PhoneRules.clock = java.time.LocalDateTime::now;
        String hear = i.getStringExtra("hear");
        if (hear != null) {
            // a recording (16 kHz, 16-bit, mono, no header) from files/hear, through her real ears; then as "judge"
            PendingResult r = goAsync();
            hear(c, hear, r);
            return;
        }
        if (i.hasExtra("pretend")) Places.pretend(i.getStringExtra("pretend"));           // does nothing on a real phone
        if (i.hasExtra("hermes")) Hermes.pretend(i.getStringExtra("hermes"));               // nor this
        if (i.hasExtra("cloud")) Cloud.pretend(i.getStringExtra("cloud"));                  // nor this
        if (i.hasExtra("gmail")) Gmail.pretend(i.getStringExtra("gmail"));                  // nor this
        if (i.hasExtra("offer")) Rundown.offer(c);                                          // the rundown's notification, now
        if (i.hasExtra("wake")) {                                                           // a recording from files/hear, as if the microphone heard it: she does what it says
            WakeService.pretend(new File(recordings(c), new File(i.getStringExtra("wake")).getName()));
            setResultData(WakeService.listening() ? "playing" : "not listening: " + WakeService.why(c));
            return;
        }
        if (i.hasExtra("aloud")) {                                                          // recordings from files/hear, one for each time she listens in this visit
            for (String f : i.getStringExtra("aloud").split(",")) if (!new File(recordings(c), new File(f).getName()).canRead()) {
                setResultData("no recording " + f);                                         // or she would listen to the room instead
                return;
            }
            Panel.aloud.clear();
            Panel.aloud.addAll(java.util.List.of(i.getStringExtra("aloud").split(",")));
            String how = i.getStringExtra("how");
            setResultData((how != null ? Assistant.show(how) : Assistant.listen()) ? "playing" : "she isn't the phone's assistant");
            return;
        }
        if (i.hasExtra("how")) {                                                            // as a tap on her home screen bar: "type" or "find"
            setResultData(Assistant.show(i.getStringExtra("how")) ? "shown" : "she isn't the phone's assistant");
            return;
        }
        if (i.hasExtra("wrong")) {                                                          // what you marked as wrong
            setResultData(Mistakes.all(c).toString());
            return;
        }
        if (i.hasExtra("voices")) {                                                         // the address of the computer that makes her other voices, as if typed; then "who", one of them, or "own"
            PendingResult r = goAsync();
            Hermes.background(() -> {
                String at = i.getStringExtra("voices"), who = i.getStringExtra("who"), wrong = Voices.look(c, at.isEmpty() ? null : at);
                if (wrong == null && who != null) {
                    for (Voices.One o : Voices.list(c)) if (o.id().equals(who)) Voices.choose(c, o);
                    if (who.equals("own")) Voices.choose(c, null);
                }
                Voices.One has = Voices.now(c);
                r.setResultData(wrong != null ? wrong : Voices.list(c).size() + " voices, now " + (has == null ? "her own" : has.title()));
                r.finish();
            });
            return;
        }
        if (i.hasExtra("stay")) {                                                           // the kiosk of a phone that stays in one place (Stay.shell)
            setResultData(Stay.shell(c, i.getStringExtra("stay")));
            return;
        }
        if (i.hasExtra("kiosk")) {                                                          // the bedside clock: "state", or in the emulator a made-up room in lux ("0", "50", "real")
            String s = i.getStringExtra("kiosk");
            if (!s.equals("state")) KioskActivity.pretend(s.equals("real") ? null : Float.valueOf(s));
            setResultData(KioskActivity.state());
            return;
        }
        if (i.hasExtra("door")) {
            // the public half of the door key, for the computer on the cable; it opens nothing by itself
            String k = Door.key();
            setResultData(k == null ? "no door key" : "door key " + k + " " + Door.level());
            return;
        }
        if (i.hasExtra("cast")) {                                                           // "stop", "state" (also takes a new key from files/cast.key), or a made-up room on the emulator
            Cast.take(c);
            String s = i.getStringExtra("cast");
            if (s.equals("stop")) Cast.stop(c);
            else if (!s.equals("state")) Cast.pretend(s);
            setResultData(Cast.state() + (Keys.has(c, "cast") ? "" : ", no key"));
            return;
        }
        if (i.hasExtra("files")) {                                                          // a made-up site for her files, in the emulator only
            Fetch.pretend(i.getStringExtra("files"));
            setResultData("voice " + Fetch.state(c, Fetch.VOICE) + ", mind " + Fetch.state(c, Fetch.MIND));
            return;
        }
        if (i.hasExtra("car")) Car.pretend(c, i.getStringExtra("car").equals("on"));        // does nothing on a real phone
        if (i.hasExtra("drive")) {                                                          // as if said in the car, or as the answer she waits for; only in a rehearsal
            if (Car.on() && Car.rehearsing()) Driver.given(c, i.getStringExtra("drive"));
            setResultData(!Car.on() ? "no car" : Car.rehearsing() ? "said" : "not in a rehearsal");
            return;
        }
        if (i.hasExtra("said")) {
            setResultData((Car.on() ? "car " + (Car.yours(c) ? "yours" : "not yours") : "no car") + (Car.rehearsing() ? ": " + Driver.said() : ""));
            return;
        }
        String judge = i.getStringExtra("judge");
        if (judge != null && HermesWords.model(judge) == null && HermesWords.house(judge) != null) {
            setResultData("rule " + HermesWords.house(judge) + (HermesWords.house(judge).equals("lock") ? " " + HermesWords.door(judge) : ""));
            return;
        }
        if (judge != null) {
            // what would she do? Nothing is done.
            Move m = HermesWords.model(judge) != null ? HermesWords.model(judge) : i.hasExtra("route") && HermesWords.first(judge) ? new Move("chat") : PhoneRules.parse(judge);
            if (!m.tool.equals("chat") || HermesWords.direct(judge) || i.hasExtra("route") && HermesWords.first(judge) || !Mind.get(c).there()) {
                setResultData("rule " + shown(m));
                return;
            }
            PendingResult r = goAsync();
            // "route": only phone or Hermes, without making up small talk
            Manner.test = i.getStringExtra("style");
            Mind.get(c).ask(judge, false, i.hasExtra("route"), a -> {
                Manner.test = null;
                r.setResultData("model " + (a.move() != null ? shown(a.move()) : a.text() != null ? "chat {" + a.text() + "}" : a.error() == null ? "chat" : a.error()));
                r.finish();
            });
            return;
        }
        String say = i.getStringExtra("say");
        if (say != null) setResultData(Assistant.ask(say) ? "asked" : "she isn't the phone's assistant");
    }

    /** Where the test recordings go: the app has to make the folder itself to be able to read it. */
    static File recordings(Context c) {
        File f = new File(c.getExternalFilesDir(null), "hear");
        f.mkdirs();
        return f;
    }

    /** A recording from files/hear, as slowly as from a microphone: the recognizer isn't allowed to read the file itself. */
    static ParcelFileDescriptor playing(Context c, String name) throws IOException {
        byte[] all = Files.readAllBytes(new File(recordings(c), new File(name).getName()).toPath());
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        new Thread(() -> {
            try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                for (int at = 0; at < all.length; at += 3200) {        // a tenth of a second at a time
                    o.write(all, at, Math.min(3200, all.length - at));
                    Thread.sleep(100);
                }
            } catch (IOException | InterruptedException e) {
                // it had heard enough
            }
        }, "nyx-hear").start();
        return pipe[0];
    }

    private static void hear(Context c, String name, PendingResult r) {
        ParcelFileDescriptor from;
        try {
            from = playing(c, name);
        } catch (IOException e) {
            r.setResultData("error no recording");
            r.finish();
            return;
        }
        ParcelFileDescriptor sound = from;
        SpeechRecognizer ears = SpeechRecognizer.createOnDeviceSpeechRecognizer(c.getApplicationContext());
        ears.setRecognitionListener(new RecognitionListener() {
            private void end(String s) {
                r.setResultData(s);
                r.finish();
                ears.destroy();
                try {
                    sound.close();
                } catch (IOException e) {
                    // only a test
                }
            }

            private String heard = "", last = "";

            @Override
            public void onSegmentResults(Bundle b) {
                heard = (heard + " " + Panel.first(b)).trim();
                last = "";
            }

            @Override
            public void onPartialResults(Bundle b) {
                last = Panel.first(b);
            }

            @Override
            public void onEndOfSegmentedSession() {
                judge();
            }

            @Override
            public void onResults(Bundle b) {
                String s = Panel.first(b);
                if (!s.isEmpty()) heard = s;
                judge();
            }

            private void judge() {
                String s = heard.isEmpty() ? last : heard;
                if (s.isEmpty()) {
                    end("error nothing heard");
                    return;
                }
                Move m = PhoneRules.parse(s);
                String head = "heard {" + s + "} ";
                if (!m.tool.equals("chat") || !Mind.get(c).there()) end(head + "rule " + shown(m));
                else Mind.get(c).ask(s, false, a -> end(head + "model "
                        + (a.move() != null ? shown(a.move()) : a.text() != null ? "chat {" + a.text() + "}" : a.error())));
            }

            @Override
            public void onError(int code) {
                if (code == SpeechRecognizer.ERROR_NO_MATCH && !(heard + last).isBlank()) judge();     // as the panel does
                else end("error recognizer " + code);
            }

            @Override public void onReadyForSpeech(Bundle b) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}

            @Override public void onEvent(int t, Bundle b) {}
        });
        ears.startListening(Panel.request(sound));
    }
}
