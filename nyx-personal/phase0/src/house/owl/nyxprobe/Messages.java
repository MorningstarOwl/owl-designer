package house.owl.nyxprobe;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telephony.SmsManager;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Questions 2 and 3. Android 17 hides rows whose read_restriction isn't 0 from apps without the
 * READ_RESTRICTED_MESSAGES app op, which the assistant role should bring. The screen shows a few recent messages so you
 * can compare them with Google Messages; the log only gets counts.
 */
final class Messages {
    private static final String SENT = "house.owl.nyxprobe.SENT";

    private Messages() {
    }

    static String read(Context c) {
        StringBuilder b = new StringBuilder("Access to protected messages: ").append(op(c)).append("\n\n");
        long since = System.currentTimeMillis() - 7L * 86_400_000;
        count(c, b, "sms", Telephony.Sms.CONTENT_URI, "type", since);
        count(c, b, "mms", Telephony.Mms.CONTENT_URI, "msg_box", since / 1000);
        b.append("\nYour newest messages. Do the RCS ones match Google Messages, both ways?\n");
        List<Row> rows = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.CONTENT_URI, null, null, null, "date DESC LIMIT 12")) {
            while (q != null && q.moveToNext()) {
                rows.add(new Row(q.getLong(q.getColumnIndexOrThrow("date")),
                        q.getInt(q.getColumnIndexOrThrow("type")) == Telephony.Sms.MESSAGE_TYPE_INBOX, rcs(q) ? "RCS" : "SMS",
                        q.getString(q.getColumnIndexOrThrow("address")), q.getString(q.getColumnIndexOrThrow("body"))));
            }
        } catch (RuntimeException e) {
            b.append("sms: ").append(e.getClass().getSimpleName()).append('\n');
        }
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.CONTENT_URI, new String[]{"_id", "date", "msg_box", "tr_id"},
                null, null, "date DESC LIMIT 12")) {
            while (q != null && q.moveToNext()) {
                boolean in = q.getInt(2) == Telephony.Mms.MESSAGE_BOX_INBOX;
                long id = q.getLong(0);
                rows.add(new Row(q.getLong(1) * 1000, in, rcs(q.getString(3)) ? "RCS" : "MMS",
                        one(c, Uri.parse("content://mms/" + id + "/addr"), "address", "type=" + (in ? 137 : 151)),
                        one(c, Uri.parse("content://mms/" + id + "/part"), "text", "ct='text/plain'")));
            }
        } catch (RuntimeException e) {
            b.append("mms: ").append(e.getClass().getSimpleName()).append('\n');
        }
        rows.sort((x, y) -> Long.compare(y.at, x.at));
        for (Row r : rows.subList(0, Math.min(14, rows.size()))) {
            b.append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(r.at)))
                    .append("  ").append(r.kind).append(r.in ? " from …" : " to …")
                    .append(r.who == null ? "?" : r.who.substring(Math.max(0, r.who.length() - 4))).append("\n   ")
                    .append(r.body == null ? "(no text)" : r.body.substring(0, Math.min(40, r.body.length())).replace('\n', ' '))
                    .append('\n');
        }
        return b.toString();
    }

    private record Row(long at, boolean in, String kind, String who, String body) {
    }

    /** The newest message someone sent you, ready to be spoken. */
    static String newest(Context c) {
        Row best = null;
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.Inbox.CONTENT_URI, new String[]{"date", "address", "body"},
                null, null, "date DESC LIMIT 1")) {
            if (q != null && q.moveToFirst()) best = new Row(q.getLong(0), true, "SMS", q.getString(1), q.getString(2));
        } catch (RuntimeException e) {
            Log0.put(c, 2, "newest sms failed", "error", e.getClass().getSimpleName());
        }
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.Inbox.CONTENT_URI, new String[]{"_id", "date", "tr_id"},
                null, null, "date DESC LIMIT 1")) {
            if (q != null && q.moveToFirst() && (best == null || q.getLong(1) * 1000 > best.at)) {
                long id = q.getLong(0);
                best = new Row(q.getLong(1) * 1000, true, rcs(q.getString(2)) ? "RCS" : "MMS",
                        one(c, Uri.parse("content://mms/" + id + "/addr"), "address", "type=137"),
                        one(c, Uri.parse("content://mms/" + id + "/part"), "text", "ct='text/plain'"));
            }
        } catch (RuntimeException e) {
            Log0.put(c, 2, "newest mms failed", "error", e.getClass().getSimpleName());
        }
        if (best == null) return "I can't find any messages.";
        String name = name(c, best.who);
        Log0.put(c, 2, "newest message", "kind", best.kind, "has_text", best.body != null, "sender_named", name != null);
        String from = name != null ? name : best.who == null ? "someone" : "a number ending in "
                + best.who.substring(Math.max(0, best.who.length() - 4)).replaceAll("(.)", "$1 ").trim();
        String body = best.body == null || best.body.isBlank() ? null : best.body.strip();
        return body == null ? "Your latest message is from " + from + ", and it's a picture or an attachment."
                : "From " + from + ": " + (body.length() > 400 ? body.substring(0, 400) + "… and it goes on." : body);
    }

    private static String name(Context c, String number) {
        if (number == null || number.isEmpty()
                || c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
        return one(c, Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), "display_name", null);
    }

    /** Google Messages keeps RCS in the MMS table and marks it with a transaction id that starts like this. */
    private static boolean rcs(Cursor q) {
        // A text another app sent stays in the SMS table even when Google Messages upgrades it, with the same mark.
        // The column isn't part of Android's public SMS table, so it may be missing on other phones.
        int i = q.getColumnIndex("tr_id");
        return i >= 0 && rcs(q.getString(i));
    }

    private static boolean rcs(String transaction) {
        return transaction != null && transaction.startsWith("proto:");
    }

    private static String one(Context c, Uri u, String column, String where) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{column}, where, null, null)) {
            return q != null && q.moveToFirst() ? q.getString(0) : null;
        }
    }

    /** Only the counts, for the log (question 2). */
    static void counts(Context c) {
        long since = System.currentTimeMillis() - 7L * 86_400_000;
        count(c, new StringBuilder(), "sms", Telephony.Sms.CONTENT_URI, "type", since);
        count(c, new StringBuilder(), "mms", Telephony.Mms.CONTENT_URI, "msg_box", since / 1000);
    }

    private static void count(Context c, StringBuilder b, String store, Uri uri, String box, long since) {
        int in = 0, out = 0, prot = 0, rcsIn = 0, rcsOut = 0, noText = 0;
        long newestIn = 0, newestOut = 0;
        String error = null;
        boolean column = false;
        try (Cursor q = c.getContentResolver().query(uri, null, "date > ?", new String[]{Long.toString(since)}, null)) {
            int r = q == null ? -1 : q.getColumnIndex("read_restriction");
            column = r >= 0;
            while (q != null && q.moveToNext()) {
                boolean inbox = q.getInt(q.getColumnIndexOrThrow(box)) == 1;
                if (inbox) in++;
                else out++;
                if (rcs(q)) {
                    long at = q.getLong(q.getColumnIndexOrThrow("date")) * (box.equals("msg_box") ? 1000 : 1);
                    if (inbox) {
                        rcsIn++;
                        newestIn = Math.max(newestIn, at);
                    } else {
                        rcsOut++;
                        newestOut = Math.max(newestOut, at);
                    }
                    if (box.equals("msg_box") && one(c, Uri.parse("content://mms/" + q.getLong(q.getColumnIndexOrThrow("_id")) + "/part"), "_id", null) == null) noText++;
                }
                if (r >= 0 && q.getInt(r) != 0) prot++;
            }
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName();
        }
        Log0.put(c, 2, "read " + store, "op", op(c), "received_7d", in, "sent_7d", out, "protected_7d", prot,
                "rcs_received_7d", rcsIn, "rcs_sent_7d", rcsOut, "rcs_without_content", noText,
                "newest_rcs_in_h", hours(newestIn), "newest_rcs_out_h", hours(newestOut),
                "has_protected_column", column, "error", error);
        b.append(String.format(Locale.US, "%s, last 7 days: %d received, %d sent, of these RCS: %d and %d%s%n",
                store, in, out, rcsIn, rcsOut, error == null ? "" : " (" + error + ")"));
    }

    private static Long hours(long at) {
        return at == 0 ? null : (System.currentTimeMillis() - at) / 3_600_000;
    }

    private static String op(Context c) {
        try {
            int m = c.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow("android:read_restricted_messages",
                    c.getApplicationInfo().uid, c.getPackageName());
            return m == AppOpsManager.MODE_ALLOWED ? "allowed" : m == AppOpsManager.MODE_IGNORED ? "ignored"
                    : m == AppOpsManager.MODE_DEFAULT ? "default" : "refused";
        } catch (RuntimeException e) {
            return "unknown to this phone";
        }
    }

    /** Question 3: how the text just sent is stored, RCS or SMS. */
    static String how(Context c, long since) {
        int sms = 0, rcs = 0, mms = 0;
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.CONTENT_URI, null, "type!=1 AND date>" + since, null, null)) {
            while (q != null && q.moveToNext()) {
                if (rcs(q)) rcs++;
                else sms++;
            }
        } catch (RuntimeException e) {
            Log0.put(c, 3, "couldn't check sms", "error", e.getClass().getSimpleName());
        }
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.CONTENT_URI, new String[]{"tr_id"}, "msg_box!=1 AND date>" + since / 1000, null, null)) {
            while (q != null && q.moveToNext()) {
                if (rcs(q.getString(0))) rcs++;
                else mms++;
            }
        } catch (RuntimeException e) {
            Log0.put(c, 3, "couldn't check mms", "error", e.getClass().getSimpleName());
        }
        Log0.put(c, 3, "how it went", "rcs", rcs, "sms", sms, "mms", mms);
        return rcs > 0 ? "Sent as RCS." : sms > 0 ? "Sent as a plain SMS." : "Sent, but I can't see how. Google Messages shows whether it says RCS or SMS.";
    }

    /** Sends one text, only after your tap on a card that shows who and what. */
    static void send(Context c, String to, String text, Consumer<String> say) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                int code = getResultCode();
                Log0.put(c, 3, "text sent", "result", code, "ok", code == android.app.Activity.RESULT_OK);
                say.accept(code == android.app.Activity.RESULT_OK
                        ? "Sent." : "It wasn't sent, code " + code + ".");
                c.unregisterReceiver(this);
                if (code == android.app.Activity.RESULT_OK) {
                    new Handler(Looper.getMainLooper()).postDelayed(() -> say.accept(how(c, System.currentTimeMillis() - 60_000)), 6000);
                }
            }
        };
        c.registerReceiver(r, new IntentFilter(SENT), Context.RECEIVER_NOT_EXPORTED);
        try {
            c.getSystemService(SmsManager.class).sendTextMessage(to, null, text, PendingIntent.getBroadcast(c, 0,
                    new Intent(SENT).setPackage(c.getPackageName()), PendingIntent.FLAG_IMMUTABLE), null);
            Log0.put(c, 3, "text handed over");
            say.accept("Handed to Android…");
        } catch (RuntimeException e) {
            c.unregisterReceiver(r);
            Log0.put(c, 3, "text refused", "error", e.getClass().getSimpleName());
            say.accept("Android refused: " + e.getClass().getSimpleName());
        }
    }
}
