import house.owl.nyx.brain.*;
import java.util.List;

/** What the history keeps, with made-up private details planted in it. */
public class KeepExam {
    static int bad, all;

    static void is(String what, Object got, Object want) {
        all++;
        if (java.util.Objects.equals(got, want)) return;
        bad++;
        System.out.println(what + "\n   got  " + got + "\n   want " + want);
    }

    /** `gone` mustn't be in it any more. */
    static void hides(String s, String... gone) {
        String h = Keep.hide(s);
        for (String g : gone) {
            all++;
            if (h.contains(g)) {
                bad++;
                System.out.println("still there: " + g + "\n   in " + h);
            }
        }
    }

    static void stays(String s) {
        is("changed", Keep.hide(s), s);
    }

    static void move(String s, String want) {
        Move m = MemoryWords.parse(s);
        is(s, m == null ? "-" : m.tool + (m.str("action") != null ? " " + m.str("action") : "") + (m.args.get("on") != null ? " " + m.args.get("on") : "") + (m.str("what") != null ? ": " + m.str("what") : ""), want);
    }

    public static void main(String[] a) {
        hides("Call me at 801-555-0142 tonight", "801", "0142");
        hides("Her number is (801) 555 0142.", "801", "0142");
        hides("It's +1 801 555 0142", "801", "0142");
        hides("call 8015550142", "8015550142");
        hides("call eight oh one five five five zero one four two", "eight oh", "four two");
        hides("Your verification code is 482913.", "482913");
        hides("the code is 48 29 13 okay", "48 29", "13");
        hides("G-482913 is your Google verification code", "482913");
        hides("the alarm pin is four eight two nine", "four eight");
        hides("my wifi password is hunter2", "hunter2");
        hides("the password for the wifi is Blue-Horse9", "Horse9");
        hides("the gate code: 7731#", "7731");
        hides("My social is 123-45-6789", "6789", "123");
        hides("card number 4111 1111 1111 1111 expires soon", "4111", "1111");
        hides("Take me to 123 Maple Street", "123 Maple", "Maple Street");
        hides("They live at 4521 North Willow Creek Drive, Salt Lake City, UT 84101", "4521", "Willow", "84101");
        hides("go to 1234 South 500 East", "1234", "500");
        hides("it's at 88 W 1300 S, Ogden, UT 84401.", "88 W", "1300", "84401");
        hides("send it to P.O. Box 1177", "1177");
        hides("go to 77 oak lane apt 4b", "77 oak", "4b");
        hides("Provo, UT 84604", "84604");
        hides("write to jamie.fox@example.com about it", "jamie.fox", "example.com");
        hides("it's jamie at gmail dot com", "jamie at gmail");
        stays("It's a 20 minute drive to the lake");
        stays("Set a timer for 10 minutes");
        stays("The population is about 3,400,000 people");
        stays("It was built in 1987 and cost $2500000");
        stays("On 2026-12-26 at 5:30 PM it is 41 degrees");
        stays("Boil 2 cups of water for 15 to 20 minutes, then add 500 grams of flour");
        stays("Where is the best way to park downtown");
        stays("What does the error code mean in the manual");
        stays("How about 6:30 at the usual place");
        stays("Do 3 laps and take the long way home");
        stays("One or two sentences will do");
        stays("The 2026 Olympics were in Milan");
        // texts and email: only what was done
        is("read", Keep.of("read_messages", null, "Sam", "read my texts from Sam", "Sam says: the party is at 9"), new Keep.Kept("Looked at texts from Sam", null));
        is("text", Keep.of("text", null, "Sam", "text Sam the surprise is Friday", "Here it is: the surprise is Friday"), new Keep.Kept("Worked on a text to Sam", null));
        is("reply", Keep.of("reply", null, null, "reply yes I'll marry you", "Send it?"), new Keep.Kept("Worked on an answer to a message", null));
        is("mail", Keep.of("mail", "read", "Dana", "read the email from Dana", "Dana writes that…"), new Keep.Kept("Looked at email from Dana", null));
        is("contact", Keep.of("contact", null, "Jessica", "what's Jessica's number", "801 555 0142"), new Keep.Kept("Looked up Jessica in your contacts", null));
        is("text to a number", Keep.of("text", null, "801-555-0142", "text 801-555-0142 hi", null), new Keep.Kept("Worked on a text to [number]", null));
        is("words in the name", Keep.of("text", null, "Sam the surprise party is Friday", "text Sam the surprise party is Friday", "Who?"), new Keep.Kept("Worked on a text", null));
        is("rundown", Keep.of("rundown", null, null, "my rundown", "Sam texted: the surprise"), new Keep.Kept("Gave you your rundown", null));
        for (String s : new String[]{"tell Sam that the surprise is Friday", "Send a message to Sam saying the surprise is Friday", "email my boss that the surprise is Friday", "let Sam know the surprise is Friday", "write an email about the surprise Friday"})
            is(s, Keep.of("hermes", null, null, s, "Okay: the surprise is Friday"), new Keep.Kept("Something about a message", null));
        is("messages", Keep.of("chat", null, null, "what was in my last text", "The surprise is Friday"), new Keep.Kept("Something about your messages", null));
        is("plain", Keep.of("hermes", null, null, "Tell me about otters", "They hold hands."), new Keep.Kept("Tell me about otters", "They hold hands."));
        is("louder", Keep.of("volume", null, null, "louder", "Louder."), null);
        is("long", Keep.of("hermes", null, null, "x".repeat(900), null).asked().length(), 500);
        // spoken
        move("Remember that the router is in the hall closet", "memory add: The router is in the hall closet");
        move("Can you remember Jessica is allergic to peanuts?", "memory add: Jessica is allergic to peanuts");
        move("Make a note that the spare key is with Dana.", "memory add: The spare key is with Dana");
        move("don't forget I parked on level three", "memory add: I parked on level three");
        move("remember when we went to the beach", "-");
        move("do you remember me", "-");
        move("remind me to call Sam", "-");
        move("Forget that the router is in the hall closet", "memory forget: router is in the hall closet");
        move("forget about the spare key", "memory forget: spare key");
        move("forget it", "-");
        move("how do I forget someone", "-");
        move("What do you remember?", "memory list");
        move("what do you know about me", "memory list");
        move("what do you remember about the spare key", "memory recall: spare key");
        move("Private chat", "private true");
        move("start a private chat", "private true");
        move("go private", "private true");
        move("go incognito", "private true");
        move("end private chat", "private false");
        move("stop the private chat", "private false");
        move("is my chat private", "-");
        move("show my history", "history");
        move("open my chat history", "history");
        move("what did I ask you yesterday", "history");
        move("tell me about the history of Rome", "-");
        move("delete my history", "history");
        List<String> notes = List.of("The router is in the hall closet", "Jessica is allergic to peanuts", "I parked on level three", "The spare key is with Dana");
        is("fit 1", MemoryWords.fit("where's the router", notes), List.of(notes.get(0)));
        is("fit 2", MemoryWords.fit("what allergies does Jessica have", notes), List.of(notes.get(1)));
        is("fit 3", MemoryWords.fit("where did I park", notes), List.of(notes.get(2)));
        is("fit 4", MemoryWords.fit("what's the capital of Peru", notes), List.of());
        is("secret", Keep.secret("The gate code is 7731"), true);
        is("no secret", Keep.secret("The router is in the hall closet"), false);
        System.out.println((all - bad) + " of " + all + " right");
        if (bad > 0) System.exit(1);
    }
}
