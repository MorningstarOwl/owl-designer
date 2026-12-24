package house.owl.nyx.brain;

/** Her name as phones have written it down, taken off the front of what was said (test-mail.sh runs this too). */
public final class WakeExam {
    public static void main(String[] a) {
        String[] name = {"Hey next", "Hey Nicks", "K next", "Okay next", "Phoenix", "Hey NYX", "Hey Nick's", "Hey Mix", "Paynex", "hangax", "Hey, Nyx.", "Nyx", ""};
        String[][] asks = {{"what time is it", "what time is it"}, {"next song", "next song"}, {"text Nick I'm late", "text Nick I'm late"}, {"Phoenix weather", "Phoenix weather"}};
        int ok = 0, all = 0;
        for (String n : name) {
            all++;
            if (WakeWords.strip(n).isEmpty()) ok++;
            else System.out.println("  " + n + " -> " + WakeWords.strip(n));
            if (n.isEmpty()) continue;
            for (String[] q : asks) {
                all++;
                String got = WakeWords.strip(n + " " + q[0]);
                if (got.equals(q[1])) ok++;
                else System.out.println("  " + n + " " + q[0] + " -> " + got);
            }
        }
        String[] stays = {"set a timer", "a quarter past six alarm", "text Nick I'm late", "okay"};
        for (String s : stays) {
            all++;
            if (WakeWords.strip(s).equals(s)) ok++;
            else System.out.println("  " + s + " -> " + WakeWords.strip(s));
        }
        for (String s : new String[]{"stop", "pause", "Hello", "time"}) {
            all++;
            if (!WakeWords.stray(s)) ok++;
            else System.out.println("  stray: " + s);
        }
        System.out.println(ok + " of " + all);
    }
}
