package house.owl.nyxprobe;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.net.Uri;
import android.os.SystemClock;

import java.util.Locale;
import java.util.function.Consumer;

/** Question 9: her location, then Google Maps opened with Google's documented requests. */
final class Maps {
    static final String APP = "com.google.android.apps.maps";

    private Maps() {
    }

    static void search(Context c, String what, Consumer<Intent> open, Consumer<String> say) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            say.accept("Open Nyx Phase 0 and allow precise location first.");
            return;
        }
        LocationManager lm = c.getSystemService(LocationManager.class);
        String provider = lm.hasProvider(LocationManager.FUSED_PROVIDER)
                ? LocationManager.FUSED_PROVIDER : LocationManager.GPS_PROVIDER;
        long t0 = SystemClock.elapsedRealtime();
        say.accept("Finding you…");
        lm.getCurrentLocation(provider, new LocationRequest.Builder(0)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setDurationMillis(10_000).build(), null,
                c.getMainExecutor(), (Location l) -> {
                    Log0.put(c, 9, "location", "found", l != null, "ms", SystemClock.elapsedRealtime() - t0,
                            "accuracy_m", l == null ? null : Math.round(l.getAccuracy()), "locked", locked(c));
                    String at = l == null ? "0,0" : String.format(Locale.US, "%.6f,%.6f", l.getLatitude(), l.getLongitude());
                    go(c, "search", "geo:" + at + "?q=" + Uri.encode(what), open, say);
                });
    }

    static void navigate(Context c, String where, Consumer<Intent> open, Consumer<String> say) {
        go(c, "navigation", "google.navigation:q=" + Uri.encode(where) + "&mode=d", open, say);
    }

    private static void go(Context c, String kind, String uri, Consumer<Intent> open, Consumer<String> say) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(APP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean can = i.resolveActivity(c.getPackageManager()) != null;
        String error = null;
        if (can) {
            try {
                open.accept(i);
            } catch (RuntimeException e) {
                error = e.getClass().getSimpleName();
            }
        }
        Log0.put(c, 9, "maps " + kind, "maps_installed", can, "error", error, "locked", locked(c));
        say.accept(!can ? "Google Maps isn't installed." : error == null ? "Opening Google Maps." : "Maps didn't open: " + error);
    }

    private static boolean locked(Context c) {
        return c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
}
