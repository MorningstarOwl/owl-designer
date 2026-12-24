package house.owl.nyx.personal;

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

import house.owl.nyx.brain.PeopleWords;

/** Who a spoken name could be. More than one answer means she asks; she never picks a person for you. */
final class People {
    record Person(String name, String number, String label, int type, boolean favourite, boolean usual) {
        String kind() {
            return type == Phone.TYPE_MOBILE || type == Phone.TYPE_WORK_MOBILE ? "mobile" : type == Phone.TYPE_HOME ? "home" : type == Phone.TYPE_WORK ? "work" : "";
        }
    }

    private People() {
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Everyone it could be: an exact name beats a part of one, and "my dentist" is tried as "dentist" too. */
    static List<Person> find(Context c, String who) {
        if (!allowed(c)) return List.of();
        if (isMe(c, who)) {
            String own = own(c);
            return own == null ? List.of() : List.of(new Person("yourself", own, "this phone", 0, false, true));
        }
        String known = known(c, who);
        if (known != null) {
            List<Person> them = exactly(search(c, known), known);
            if (!them.isEmpty()) return them;
        }
        List<Person> all = search(c, who);
        if (all.isEmpty() && who.toLowerCase(Locale.US).startsWith("my ")) all = search(c, who.substring(3));
        String plain = who.toLowerCase(Locale.US).replaceFirst("^my ", "");
        List<Person> exact = new ArrayList<>();
        for (Person p : all) if (p.name.toLowerCase(Locale.US).equals(plain)) exact.add(p);
        return exact.isEmpty() ? all : exact;
    }

    private static List<Person> exactly(List<Person> all, String name) {
        List<Person> out = new ArrayList<>();
        for (Person p : all) if (p.name.equalsIgnoreCase(name)) out.add(p);
        return out;
    }

    /** Who "my sister" is, once you've told her: the name in your contacts, or null. */
    static String known(Context c, String who) {
        String rel = PeopleWords.relation(who);
        return rel == null ? null : c.getSharedPreferences("people", 0).getString(rel, null);
    }

    static void learn(Context c, String relation, String name) {
        c.getSharedPreferences("people", 0).edit().putString(relation, name).apply();
        Journal.put(c, "learned who", "relation", relation);
    }

    /** One thing written on a contact's card. */
    record Detail(String name, String value, String label) {
    }

    /** Addresses, emails or birthdays of whoever that is, with or without a phone number. */
    static List<Detail> details(Context c, String who, String what) {
        List<Detail> out = new ArrayList<>();
        if (!allowed(c)) return out;
        String known = known(c, who), plain = known != null ? known : who.toLowerCase(Locale.US).replaceFirst("^my ", "");
        Map<Long, String> ids = new LinkedHashMap<>(), exact = new LinkedHashMap<>();
        try (Cursor q = c.getContentResolver().query(Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(plain)), new String[]{"_id", "display_name"}, null, null, null)) {
            while (q != null && q.moveToNext()) {
                if (q.getString(1) == null) continue;
                ids.put(q.getLong(0), q.getString(1));
                if (q.getString(1).equalsIgnoreCase(plain)) exact.put(q.getLong(0), q.getString(1));
            }
        }
        if (!exact.isEmpty()) ids = exact;
        String type = what.equals("address") ? "vnd.android.cursor.item/postal-address_v2" : what.equals("email") ? "vnd.android.cursor.item/email_v2" : "vnd.android.cursor.item/contact_event";
        for (Map.Entry<Long, String> k : ids.entrySet()) {
            int before = out.size();
            try (Cursor q = c.getContentResolver().query(ContactsContract.Data.CONTENT_URI, new String[]{"data1", "data2"},
                    "contact_id=? AND mimetype=?" + (what.equals("birthday") ? " AND data2=3" : ""), new String[]{"" + k.getKey(), type}, null)) {
                while (q != null && q.moveToNext()) {
                    if (q.getString(0) == null || q.getString(0).isBlank()) continue;
                    String label = what.equals("birthday") ? "" : q.getInt(1) == 1 ? "home" : q.getInt(1) == 2 ? "work" : "";
                    Detail d = new Detail(k.getValue(), q.getString(0).strip(), label);
                    if (out.stream().noneMatch(o -> o.name.equals(d.name) && o.value.equalsIgnoreCase(d.value))) out.add(d);
                }
            }
            if (out.size() == before) out.add(new Detail(k.getValue(), null, ""));      // the person is there, the detail isn't
        }
        return out;
    }

    private static List<Person> search(Context c, String who) {
        Map<String, Person> found = new LinkedHashMap<>();
        try (Cursor q = c.getContentResolver().query(Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(who)),
                new String[]{"display_name", "data1", "data2", "data3", "starred", "is_super_primary"}, null, null, null)) {
            while (q != null && q.moveToNext()) {
                String number = q.getString(1), digits = number == null ? "" : number.replaceAll("\\D", "");
                if (digits.length() < 3 || q.getString(0) == null) continue;
                // the same number saved by two accounts is one person
                found.putIfAbsent(digits.substring(Math.max(0, digits.length() - 10)), new Person(q.getString(0), number,
                        Phone.getTypeLabel(c.getResources(), q.getInt(2), q.getString(3)).toString(), q.getInt(2),
                        q.getInt(4) != 0, q.getInt(5) != 0));
            }
        } catch (RuntimeException e) {
            Journal.put(c, "contacts failed", "error", e.getClass().getSimpleName());
        }
        return new ArrayList<>(found.values());
    }

    /** One number when it is clear which: the kind that was asked for, the usual one, or the only mobile. */
    static List<Person> narrow(List<Person> all, String type) {
        if (type != null) {
            List<Person> of = new ArrayList<>();
            for (Person p : all) if (p.kind().equals(type)) of.add(p);
            if (!of.isEmpty()) all = of;
        }
        for (Person p : all) if (!p.name.equals(all.get(0).name)) return all;
        if (all.size() < 2) return all;
        for (Person p : all) if (p.usual && type == null) return List.of(p);
        List<Person> mobile = new ArrayList<>();
        for (Person p : all) if (p.kind().equals("mobile")) mobile.add(p);
        return mobile.size() == 1 && type == null ? mobile : all;
    }

    /** Names for the speech recognizer to expect: favourites first. */
    static List<String> names(Context c, int most) {
        List<String> out = new ArrayList<>();
        if (!allowed(c)) return out;
        try (Cursor q = c.getContentResolver().query(ContactsContract.Contacts.CONTENT_URI, new String[]{"display_name"},
                "has_phone_number=1", null, "starred DESC, display_name")) {
            while (q != null && q.moveToNext() && out.size() < most) if (q.getString(0) != null) out.add(q.getString(0));
        } catch (RuntimeException e) {
            Journal.put(c, "contacts failed", "error", e.getClass().getSimpleName());
        }
        return out;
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

    @SuppressWarnings({"MissingPermission", "deprecation"})
    private static String own(Context c) {
        try {
            String n = c.getSystemService(TelephonyManager.class).getLine1Number();
            return n == null || n.isBlank() ? null : n;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
