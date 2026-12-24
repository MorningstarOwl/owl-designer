package house.owl.nyx.personal;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The apps on the home screen, by the name you'd say. */
final class Apps {
    record App(String name, ComponentName what) {
        Intent open() {
            return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(what)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        }
    }

    private Apps() {
    }

    static List<App> all(Context c) {
        PackageManager pm = c.getPackageManager();
        List<App> out = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            if (r.activityInfo.packageName.equals(c.getPackageName())) continue;
            out.add(new App(r.loadLabel(pm).toString(), new ComponentName(r.activityInfo.packageName, r.activityInfo.name)));
        }
        return out;
    }

    /** The best matches: the same name, else names starting with it, else names containing it as a word. */
    static List<App> find(Context c, String said) {
        String want = bare(said);
        if (want.isEmpty()) return List.of();
        List<App> same = new ArrayList<>(), starts = new ArrayList<>(), holds = new ArrayList<>();
        String short_ = want.replaceFirst("^(?:google|samsung)", "");
        for (App a : all(c)) {
            String n = bare(a.name);
            if (n.equals(want) || !short_.isEmpty() && n.equals(short_) && maker(a, said)) same.add(a);
            else if (n.startsWith(want)) starts.add(a);
            else if ((" " + a.name.toLowerCase(Locale.US) + " ").contains(" " + said.toLowerCase(Locale.US) + " ")) holds.add(a);
        }
        List<App> best = !same.isEmpty() ? same : !starts.isEmpty() ? starts : holds;
        String picked = c.getSharedPreferences("apps", 0).getString(want, null);
        for (App a : best) if (a.what.flattenToString().equals(picked)) return List.of(a);
        // one app with two icons is one app
        Map<String, App> once = new LinkedHashMap<>();
        for (App a : best) once.putIfAbsent(a.what.getPackageName(), a);
        return new ArrayList<>(once.values());
    }

    /** Two apps can share a name (two Calendars): your choice is kept for next time. */
    static void remember(Context c, String said, App a) {
        c.getSharedPreferences("apps", 0).edit().putString(bare(said), a.what.flattenToString()).apply();
    }

    /** Which maker's, when two apps share a name. */
    static String describe(App a) {
        String p = a.what.getPackageName();
        return a.name + (p.startsWith("com.google.") ? " (Google)" : p.startsWith("com.samsung.") || p.startsWith("com.sec.") ? " (Samsung)" : "");
    }

    private static boolean maker(App a, String said) {
        String p = a.what.getPackageName(), s = said.toLowerCase(Locale.US);
        return s.startsWith("google") ? p.startsWith("com.google.") : p.startsWith("com.samsung.") || p.startsWith("com.sec.");
    }

    private static String bare(String s) {
        return s.toLowerCase(Locale.US).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
