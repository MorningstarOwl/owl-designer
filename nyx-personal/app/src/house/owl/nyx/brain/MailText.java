package house.owl.nyx.brain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text of an email: what is worth reading in one that came, and the exact bytes of one that goes. */
public final class MailText {
    private MailText() {
    }

    private static final Pattern QUOTED = Pattern.compile("(?m)^[ \\t]*(?:On .{5,120}(?:\\n.{0,120})?wrote:|-{2,} ?(?:Original Message|Forwarded message) ?-{2,}|_{10,}|From: .+\\n(?:Sent|Date): .+)[ \\t]*$");

    /** Without the older mails under it, the signature, links and the invisible filler of newsletters. */
    public static String clean(String s) {
        s = s.replace("\r", "").replace('\u00a0', ' ').replaceAll("[\\u00ad\\u034f\\u061c\\u115f\\u1160\\u17b4\\u17b5\\u180e\\u200b-\\u200f\\u202a-\\u202e\\u2060-\\u206f\\ufeff\\ufffc]", "");
        Matcher m = QUOTED.matcher(s);
        // a mail that is nothing but a forwarded one keeps it
        if (m.find() && !s.substring(0, m.start()).isBlank()) s = s.substring(0, m.start());
        String own = s.replaceAll("(?m)^>.*$", "").replaceFirst("(?s)\\n-- ?\\n.*$", "");
        if (!own.isBlank()) s = own;
        return s.replaceAll("[<(\\[]?https?://\\S+[>)\\]]?", "").replaceAll("[ \\t]+", " ").replaceAll("(?m)^ | $", "").replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static final Pattern CODE = Pattern.compile("(?i)\\b(?:code|passcode|password|one[- ]time|otp|pin|verification|verify|2fa|two[- ]factor|log ?in|sign[- ]in)\\b");

    /** Login codes are never read out and never leave the phone: in a mail that talks of one, short runs of digits (and "G-123456", "AB12-CD34") go. */
    public static String veil(String s) {
        if (!CODE.matcher(s).find()) return s;
        return s.replaceAll("(?<![\\d$€£.,:/-])(?:[A-Z]{1,3}-)?\\d{3}[- ]?\\d{3,5}(?![\\d/:]|[.,]\\d)", "[code]").replaceAll("(?<![\\w$.,:/-])(?!(?:19|20)\\d\\d\\b)\\d{4}(?![\\w/:]|[.,-]\\d)", "[code]")
                .replaceAll("\\b(?=[A-Z0-9-]*\\d)(?=[A-Z0-9-]*[A-Z])[A-Z0-9]{4}-?[A-Z0-9]{4}\\b", "[code]");
    }

    /** "Dana Reed <dana@example.com>" -> {"Dana Reed", "dana@example.com"}; the address is null when there is none. */
    public static String[] who(String header) {
        String h = header == null ? "" : header.replaceAll("[\\r\\n]+", " ").strip();
        Matcher m = Pattern.compile("^(.*?)<([^<>\\s]+@[^<>\\s]+)>").matcher(h);
        String name = "", at = null;
        if (m.find()) {
            name = m.group(1).strip().replaceAll("^[\"']+|[\"']+$", "").strip();
            at = m.group(2);
        } else if ((m = Pattern.compile("[^\\s,;<>\"]+@[^\\s,;<>\"]+").matcher(h)).find()) at = m.group();
        // a name that is itself an address may be there to fool you
        if (name.isEmpty() || name.contains("@")) name = at == null ? "someone" : at.replaceFirst("@.*", "").replaceAll("[._+]+", " ").strip();
        return new String[]{name, valid(at) ? at : null};
    }

    public static boolean valid(String address) {
        return address != null && address.length() < 255 && address.matches("[\\p{L}\\p{N}._%+'&=/-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+");
    }

    /** Your words as words to search for: Gmail's own search signs lose their meaning. */
    public static String term(String s) {
        return s.replaceAll("[^\\p{L}\\p{N}@._' -]", " ").replaceAll("(?<!\\S)-+", "").replaceAll("\\b(?:OR|AND|AROUND)\\b", " ").replaceAll("\\s+", " ").strip();
    }

    private static String header(String s) {
        s = s.replaceAll("[\\r\\n\\t\\x00-\\x1f\\x7f]+", " ").strip();
        if (s.matches("[\\x20-\\x7e]{0,200}") && !s.contains("=?")) return s;
        StringBuilder b = new StringBuilder(), part = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            part.appendCodePoint(cp);
            if (part.toString().getBytes(StandardCharsets.UTF_8).length > 38 || i >= s.length()) {
                b.append(b.length() == 0 ? "" : "\r\n ").append("=?UTF-8?B?").append(Base64.getEncoder().encodeToString(part.toString().getBytes(StandardCharsets.UTF_8))).append("?=");
                part.setLength(0);
            }
        }
        return b.toString();
    }

    /** One plain-text mail to one address, as Gmail takes it. No header can be smuggled in through a name, a subject or an old mail. */
    public static String raw(String from, String to, String subject, String body, String answers, String references) {
        if (!valid(from) || !valid(to)) throw new IllegalArgumentException("address");
        StringBuilder b = new StringBuilder("From: " + from + "\r\nTo: " + to + "\r\nSubject: " + header(subject) + "\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n");
        if (answers != null && answers.matches("<[\\x21-\\x7e&&[^<>]]{3,400}>")) {
            StringBuilder all = new StringBuilder();
            Matcher m = Pattern.compile("<[\\x21-\\x7e&&[^<>]]{3,400}>").matcher(references == null ? "" : references);
            java.util.List<String> ids = new java.util.ArrayList<>();
            while (m.find()) if (!m.group().equals(answers)) ids.add(m.group());
            for (String id : ids.subList(Math.max(0, ids.size() - 10), ids.size())) all.append(id).append("\r\n ");
            b.append("In-Reply-To: ").append(answers).append("\r\nReferences: ").append(all).append(answers).append("\r\n");
        }
        return b + "\r\n" + Base64.getMimeEncoder().encodeToString(body.replaceAll("\\r?\\n", "\r\n").getBytes(StandardCharsets.UTF_8)) + "\r\n";
    }
}
