package house.owl.nyx.personal;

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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Android 17 hides many RCS rows from ordinary apps; the assistant role lets her read them (READ_RESTRICTED_MESSAGES).
 * Google Messages keeps RCS in the MMS table; a text she sends stays in the SMS table even when it goes out as RCS.
 */
final class Messages {
    private static final String SENT = "house.owl.nyx.personal.SENT";
    private static final int FAR = 300;         // how many messages back she looks for someone

    private Messages() {
    }

    /** One message. who: the other person's number, or null. name: from your contacts, or null. */
    record Msg(long at, boolean in, String kind, String who, String name, String body, boolean unread, boolean group) {
        /** How she calls them out loud. */
        String from() {
            if (name != null) return name;
            if (who == null || who.isBlank()) return "someone";
            String digits = who.replaceAll("\\D", "");
            if (digits.length() < 7 && !digits.isEmpty() && who.matches("[\\d\\s-]+")) return digits.replaceAll("(.)", "$1 ").trim();
            return digits.length() < 4 || who.matches(".*\\p{L}.*") ? who : "a number ending in " + digits.substring(digits.length() - 4).replaceAll("(.)", "$1 ").trim();
        }
    }

    private record Row(long at, long id, boolean sms, String address, String body, boolean unread, String tr) {
    }

    private static List<Row> rows(Context c, boolean in, int most) {
        List<Row> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(in ? Telephony.Sms.Inbox.CONTENT_URI : Telephony.Sms.Sent.CONTENT_URI, new String[]{"_id", "date", "address", "body", "read"},
                null, null, "date DESC LIMIT " + most)) {
            while (q != null && q.moveToNext()) out.add(new Row(q.getLong(1), q.getLong(0), true, q.getString(2), q.getString(3), q.getInt(4) == 0, null));
        } catch (RuntimeException e) {
            Journal.put(c, "sms failed", "error", e.getClass().getSimpleName());
        }
        try (Cursor q = c.getContentResolver().query(in ? Telephony.Mms.Inbox.CONTENT_URI : Telephony.Mms.Sent.CONTENT_URI, new String[]{"_id", "date", "read", "tr_id"},
                null, null, "date DESC LIMIT " + most)) {
            while (q != null && q.moveToNext()) out.add(new Row(q.getLong(1) * 1000, q.getLong(0), false, null, null, q.getInt(2) == 0, q.getString(3)));
        } catch (RuntimeException e) {
            Journal.put(c, "mms failed", "error", e.getClass().getSimpleName());
        }
        out.sort((a, b) -> Long.compare(b.at, a.at));
        return out.size() > most ? out.subList(0, most) : out;
    }

    /** Newest first. numbers: only with these people. unread: only the ones Google Messages still shows as new. Takes a moment: not on the main thread. */
    static List<Msg> find(Context c, boolean in, List<String> numbers, boolean unread, int most) {
        List<Msg> out = new ArrayList<>();
        Set<String> want = new HashSet<>();
        if (numbers != null) for (String n : numbers) want.add(key(n));
        Map<String, String> names = new HashMap<>();
        long seen = seen(c);
        for (Row r : rows(c, in, FAR)) {
            if (unread && (!r.unread || r.at <= seen)) continue;
            String who = r.address;
            int others = 1;
            if (!r.sms) {
                Uri addr = Uri.parse("content://mms/" + r.id + "/addr");
                others = count(c, addr, "type=151");
                who = one(c, addr, "address", in ? "type=137" : "type=151");
            }
            boolean group = others > 1;
            if (numbers != null && (!want.contains(key(who)) || !in && group)) continue;
            String body = r.sms ? r.body : one(c, Uri.parse("content://mms/" + r.id + "/part"), "text", "ct='text/plain'");
            String w = who == null ? "" : who;
            if (!names.containsKey(w)) names.put(w, name(c, who));
            out.add(new Msg(r.at, in, r.sms ? "SMS" : rcs(r.tr) ? "RCS" : "MMS", who, names.get(w), body == null || body.isBlank() ? null : body.strip(), r.unread, group));
            if (out.size() >= most) break;
        }
        Journal.put(c, "messages", "in", in, "person", numbers != null, "unread_only", unread, "found", out.size());
        return out;
    }

    /** Up to when you told her you had read them. Google Messages keeps its own mark, which only the phone's messages app may change. */
    static long seen(Context c) {
        return c.getSharedPreferences("messages", Context.MODE_PRIVATE).getLong("seen", 0);
    }

    static void seen(Context c, long at) {
        c.getSharedPreferences("messages", Context.MODE_PRIVATE).edit().putLong("seen", at).apply();
    }

    /** The same phone, however the number is written. */
    static String key(String number) {
        if (number == null) return "";
        String d = number.replaceAll("\\D", "");
        return d.isEmpty() ? number.toLowerCase(Locale.ROOT) : d.substring(Math.max(0, d.length() - 10));
    }

    private static int count(Context c, Uri u, String where) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{"address"}, where, null, null)) {
            return q == null ? 0 : q.getCount();
        } catch (RuntimeException e) {
            return 0;
        }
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

    /** Notes how the text just sent is stored, RCS or SMS. */
    private static void how(Context c, long since) {
        int sms = 0, rcs = 0, mms = 0;
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.CONTENT_URI, null, "type!=1 AND date>" + since, null, null)) {
            while (q != null && q.moveToNext()) {
                if (rcs(q)) rcs++;
                else sms++;
            }
        } catch (RuntimeException e) {
            Journal.put(c, "couldn't check sms", "error", e.getClass().getSimpleName());
        }
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.CONTENT_URI, new String[]{"tr_id"}, "msg_box!=1 AND date>" + since / 1000, null, null)) {
            while (q != null && q.moveToNext()) {
                if (rcs(q.getString(0))) rcs++;
                else mms++;
            }
        } catch (RuntimeException e) {
            Journal.put(c, "couldn't check mms", "error", e.getClass().getSimpleName());
        }
        Journal.put(c, "how it went", "rcs", rcs, "sms", sms, "mms", mms);
    }

    /** Sends one text, only after your tap on a card that shows who and what, or in the car your "send it" after she read it back. */
    static void send(Context c, String to, String text, Consumer<String> say) {
        if (Car.rehearsing()) {
            Journal.put(c, "text rehearsed");
            say.accept("Only a rehearsal. Nothing was sent.");
            return;
        }
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                int code = getResultCode();
                Journal.put(c, "text sent", "result", code, "ok", code == android.app.Activity.RESULT_OK);
                say.accept(code == android.app.Activity.RESULT_OK
                        ? "Sent." : "It didn't go through. Google Messages may let you try again.");
                c.unregisterReceiver(this);
                if (code == android.app.Activity.RESULT_OK) {
                    new Handler(Looper.getMainLooper()).postDelayed(() -> how(c, System.currentTimeMillis() - 60_000), 6000);
                }
            }
        };
        c.registerReceiver(r, new IntentFilter(SENT), Context.RECEIVER_NOT_EXPORTED);
        try {
            c.getSystemService(SmsManager.class).sendTextMessage(to, null, text, PendingIntent.getBroadcast(c, 0,
                    new Intent(SENT).setPackage(c.getPackageName()), PendingIntent.FLAG_IMMUTABLE), null);
            Journal.put(c, "text handed over");
        } catch (RuntimeException e) {
            c.unregisterReceiver(r);
            Journal.put(c, "text refused", "error", e.getClass().getSimpleName());
            say.accept("The phone wouldn't let me send that.");
        }
    }
}
