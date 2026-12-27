import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Picked;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What the phone's small model picks is only done when the words have something to do with it. */
public class PickedExam {
    static int right, all;

    static void is(String tool, String heard, boolean done) {
        Map<String, Object> a = new HashMap<>(tool.equals("flashlight") ? Map.of("on", true) : Map.of("change", "up"));
        Move m = Picked.move(tool, a, heard);
        all++;
        if (m != null && m.tool.equals(done ? tool : "chat")) right++;
        else System.out.println("  " + tool + ": " + heard + "\n      wanted " + (done ? tool : "chat") + ", got " + (m == null ? "nothing" : m.tool));
    }

    public static void main(String[] x) {
        for (String s : List.of("mark my text messages as read", "mark my texts as read", "I just made myself a cup of tea", "remind me about the dentist", "my grandma passed away this morning", "clear my notifications")) {
            is("flashlight", s, false);
            is("volume", s, false);
        }
        for (String s : List.of("it's too dark in here", "I need some light down here", "kill the flashlight", "can you light up the floor for me, it's dark", "shine a light", "it's pitch black in here",
                "i dropped my keys and can't see anything", "okay i can see now, turn that light off", "flashlight please", "turn it off", "use the torch")) is("flashlight", s, true);
        for (String s : List.of("mute it", "turn it up a bit", "I can't hear a word", "drop the volume to 30 percent", "it's way too quiet", "that's too loud", "crank it up", "i can barely hear this",
                "my ears are bleeding, bring it down", "make it louder", "silence the phone", "50%")) is("volume", s, true);
        System.out.println(right + " of " + all + " right");
        System.exit(right == all ? 0 : 1);
    }
}
