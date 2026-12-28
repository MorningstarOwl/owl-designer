package house.owl.nyx.personal;

import android.content.Intent;

/** What she can do, as things to say. A tap puts the words in the box; it doesn't do them. */
public final class HelpActivity extends Page {
    private static final Object[][] ALL = {
            {"Your day", R.drawable.ui_calendar, "Give me my rundown", "What's on tomorrow?", "Am I free Friday at 3?", "Add dinner with Sam on Friday at 7"},
            {"People", R.drawable.ui_text, "Any new texts?", "Text Jessica I'm running late", "Call my sister", "When is Emma's birthday?"},
            {"Email", R.drawable.ui_mail, "Do I have new email?", "Write an email to Sam about Saturday"},
            {"Places", R.drawable.ui_pin, "Find tacos near me", "What time does Costco close?", "Take me home"},
            {"The phone", R.drawable.ui_phone, "Set a timer for 10 minutes", "Wake me at 7", "Turn on the flashlight", "Open Spotify", "Play some jazz"},
            {"The house", R.drawable.ui_home, "Turn off the kitchen lights", "Dim the bedroom lights to 30%", "Set the thermostat to 68", "What lights are on?", "Is the front door locked?"},
            {"Anything else", R.drawable.ui_help, "What's the weather this weekend?", "Look up how to descale a kettle", "Tell me something nice"},
            {"Memory", R.drawable.ui_history, "Remember that the spare key is with Dana", "What do you remember?", "Show my history", "Start a private chat"},
            {"By your bed", R.drawable.ui_night, "Kiosk mode"},
            {"About her", R.drawable.ui_face, "Wear your gothic look", "Change your model", "That was wrong"},
    };

    @Override
    String title() {
        return "What she can do";
    }

    @Override
    void fill() {
        say("Tap one to put it in the box. You can change the words before you send it.");
        for (Object[] g : ALL) {
            head((String) g[0]);
            for (int n = 2; n < g.length; n++) {
                String s = (String) g[n];
                row((Integer) g[1], s, null, null, false, () -> {
                    HomeActivity.put = s;
                    startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    finish();
                });
            }
        }
    }
}
