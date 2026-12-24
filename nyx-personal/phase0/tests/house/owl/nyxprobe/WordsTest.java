package house.owl.nyxprobe;

/** Plain Java, no Android: phase0/test.sh. */
public final class WordsTest {
    private static int failed;

    private static void is(String heard, String want) {
        Words.Ask a = Words.parse(heard);
        String got = switch (a.kind()) {
            case TIMER -> "timer " + a.seconds();
            case ALARM -> String.format("alarm %02d:%02d", a.hour(), a.minute());
            case FIND, NAVIGATE -> a.kind().name().toLowerCase() + " " + a.what();
            case TEXT -> "text " + a.what() + " | " + a.body();
            default -> a.kind().name().toLowerCase();
        };
        if (!got.equals(want)) {
            failed++;
            System.out.println("FAIL  " + heard + "\n      wanted " + want + ", got " + got);
        }
    }

    public static void main(String[] x) {
        is("Set a timer for 5 minutes", "timer 300");
        is("set a timer for five minutes.", "timer 300");
        is("Set a twenty five minute timer", "timer 1500");
        is("set a 25-minute timer", "timer 1500");
        is("start a timer for an hour and 10 minutes", "timer 4200");
        is("timer for half an hour", "timer 1800");
        is("set a timer for one and a half hours", "timer 5400");
        is("set a timer for 2 minutes and 30 seconds", "timer 150");
        is("set a timer for a minute", "timer 60");
        is("set a timer", "none");
        is("Set an alarm for 7:30 a.m.", "alarm 07:30");
        is("set an alarm for 7 PM", "alarm 19:00");
        is("wake me up at six thirty am", "alarm 06:30");
        is("wake me at 7 in the morning", "alarm 07:00");
        is("set an alarm for 12 a.m.", "alarm 00:00");
        is("set an alarm for 12:15 PM", "alarm 12:15");
        is("set an alarm for 18:45", "alarm 18:45");
        is("set an alarm for 7", "none");
        is("Read me my most recent text message to me", "read");
        is("read my latest text", "read");
        is("What's my last message?", "read");
        is("read me my messages", "read");
        is("find tacos near me", "find tacos");
        is("Find a gas station nearby.", "find gas station");
        is("where's the nearest pharmacy", "find pharmacy");
        is("Take me to the airport", "navigate the airport");
        is("directions to 12 Main Street", "navigate 12 main street");
        is("tell me a joke", "none");
        is("Send a text message to Robin Taylor", "text Robin Taylor | null");
        is("Send a text to myself.", "text myself | null");
        is("Text Sam saying I'm running late.", "text Sam | I'm running late");
        is("send Sam Lee a message saying Happy Christmas!", "text Sam Lee | Happy Christmas");
        is("Can you send a message to Mom that says call me when you're up", "text Mom | call me when you're up");
        is("text Sam and tell him dinner is at 7", "text Sam | dinner is at 7");
        is("message Dr. Patel saying set a timer for 5 minutes", "text Dr. Patel | set a timer for 5 minutes");
        System.out.println(failed == 0 ? "all pass" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
