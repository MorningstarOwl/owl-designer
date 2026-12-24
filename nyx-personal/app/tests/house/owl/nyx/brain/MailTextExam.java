package house.owl.nyx.brain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** What is read out of a mail, and the bytes of one that goes. */
public final class MailTextExam {
    private static int ok, n;

    private static void is(String name, Object got, Object want) {
        n++;
        if (want.equals(got)) ok++;
        else System.out.println("WRONG " + name + "\n  got  " + got + "\n  want " + want);
    }

    public static void main(String[] a) {
        is("quote", MailText.clean("Yes, Friday works.\r\n\r\nOn Wed, Dec 23, 2026 at 4:10 PM Grace S <g@example.com> wrote:\r\n> Does Friday work?\r\n"), "Yes, Friday works.");
        is("signature", MailText.clean("See you then\n-- \nDana Reed\nVP of Things"), "See you then");
        is("outlook", MailText.clean("Done.\n\nFrom: Grace\nSent: Monday\nTo: Dana\nold"), "Done.");
        is("only forwarded", MailText.clean("---------- Forwarded message ---------\nParty at 8").contains("Party at 8"), true);
        is("filler", MailText.clean("Hi\u200c\u200c \u00a0there https://t.example/abc?x=1 !"), "Hi there !");
        is("code", MailText.veil("Your verification code is 448201."), "Your verification code is [code].");
        is("google code", MailText.veil("G-448201 is your Google verification code"), "[code] is your Google verification code");
        is("spaced code", MailText.veil("Use one-time code 448 201 to sign in"), "Use one-time code [code] to sign in");
        is("short code", MailText.veil("Your PIN is 4821"), "Your PIN is [code]");
        is("letters", MailText.veil("Backup sign-in code: AB12-CD34"), "Backup sign-in code: [code]");
        is("year and money", MailText.veil("Password changed on December 24, 2026. Total $1,250.00"), "Password changed on December 24, 2026. Total $1,250.00");
        is("no code", MailText.veil("The invoice 448201 is due Friday"), "The invoice 448201 is due Friday");
        is("name", String.join("|", MailText.who("\"Reed, Dana\" <dana@example.com>")), "Reed, Dana|dana@example.com");
        is("bare", String.join("|", MailText.who("sam.ortiz@example.com")), "sam ortiz|sam.ortiz@example.com");
        is("a name that lies", String.join("|", MailText.who("\"boss@work.example\" <x@evil.example>")), "x|x@evil.example");
        is("no address", MailText.who("undisclosed")[1] == null, true);
        is("term", MailText.term("Dana) OR in:trash -from:x \"y\""), "Dana in trash from x y");
        String r = MailText.raw("g@example.com", "d@example.com", "Hi\r\nBcc: x@evil.example", "One\nTwo é", "<abc@mail.example>", "<1@x> <abc@mail.example>");
        String[] p = r.split("\r\n\r\n", 2);
        is("no smuggled header", p[0].contains("\nBcc:"), false);
        is("headers", p[0].contains("In-Reply-To: <abc@mail.example>\r\nReferences: <1@x>\r\n <abc@mail.example>"), true);
        is("body", new String(Base64.getMimeDecoder().decode(p[1]), StandardCharsets.UTF_8), "One\r\nTwo é");
        String subject = MailText.raw("g@example.com", "d@example.com", "Frohe Weihnachten für alle 🎄 und ein schönes neues Jahr", "x", "bad\r\nBcc: y", null);
        is("subject encoded", subject.contains("Subject: =?UTF-8?B?") && !subject.contains("Bcc") && subject.lines().allMatch(x -> x.length() < 79), true);
        for (String bad : new String[]{"a@b.c, d@e.f", "a@b", "x\r\nBcc: q@e.f", "Dana <d@e.f>"}) is("address " + bad.strip(), MailText.valid(bad), false);
        String[][] edits = {{"make it shorter", "x"}, {"add that I'll bring wine", "x"}, {"send it", "send"}, {"never mind", "drop"}, {"what time is it", "-"}, {"set a timer for five minutes", "-"}, {"friendlier", "x"}, {"take out the last line", "x"}, {"read my messages", "-"}};
        for (String[] e : edits) {
            String g = MailWords.change(e[0]);
            is("edit " + e[0], g == null ? "-" : g.equals("send") || g.equals("drop") ? g : "x", e[1]);
        }
        System.out.println(ok + " of " + n);
    }
}
