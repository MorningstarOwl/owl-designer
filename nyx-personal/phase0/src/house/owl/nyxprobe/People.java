package house.owl.nyxprobe;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Who a spoken name could be. More than one answer means she asks; she never picks for you. */
final class People {
    record Person(String name, String number, String label) {
    }

    private People() {
    }

    static List<Person> find(Context c, String who) {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return List.of();
        if (isMe(c, who)) {
            String own = own(c);
            return own == null ? List.of() : List.of(new Person("yourself", own, "this phone"));
        }
        Uri u = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(who));
        Map<String, Person> found = new LinkedHashMap<>();
        try (Cursor q = c.getContentResolver().query(u, new String[]{"display_name", "data1", "data4", "data2", "data3"},
                null, null, null)) {
            while (q != null && q.moveToNext()) {
                String number = q.getString(1), digits = number == null ? "" : number.replaceAll("\\D", "");
                if (digits.length() < 3) continue;
                // the same number saved by two accounts is one person
                String key = digits.substring(Math.max(0, digits.length() - 10));
                found.putIfAbsent(key, new Person(q.getString(0), number,
                        Phone.getTypeLabel(c.getResources(), q.getInt(3), q.getString(4)).toString()));
            }
        } catch (RuntimeException e) {
            Log0.put(c, 3, "contacts failed", "error", e.getClass().getSimpleName());
        }
        return new ArrayList<>(found.values());
    }

    /** "myself", or the name on the phone's own profile card. */
    private static boolean isMe(Context c, String who) {
        if (who.toLowerCase(Locale.US).matches("me|myself|my own number|my phone")) return true;
        try (Cursor q = c.getContentResolver().query(ContactsContract.Profile.CONTENT_URI, new String[]{"display_name"}, null, null, null)) {
            return q != null && q.moveToFirst() && who.equalsIgnoreCase(q.getString(0));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** This phone's number, which reading texts already allows. */
    @SuppressWarnings({"MissingPermission", "deprecation"})
    private static String own(Context c) {
        try {
            String n = c.getSystemService(TelephonyManager.class).getLine1Number();
            return n == null || n.isBlank() ? null : n;
        } catch (RuntimeException e) {
            Log0.put(c, 3, "own number failed", "error", e.getClass().getSimpleName());
            return null;
        }
    }
}
