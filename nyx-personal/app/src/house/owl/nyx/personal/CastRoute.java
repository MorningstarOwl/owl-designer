package house.owl.nyx.personal;

import android.content.Context;
import android.media.MediaRoute2Info;
import android.media.MediaRoute2ProviderService;
import android.media.MediaRouter2;
import android.media.RouteDiscoveryPreference;
import android.media.RoutingSessionInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * The room as Android's media routes know one: Android gives the volume buttons, and a bar with the room's level, only to an app that plays
 * on a route of its own (seen on Android 14). There is one route, only during a cast, under a name no other app asks for. No sound goes
 * this way. Only the system can bind to it: MediaRoute2ProviderService sees to that.
 */
public final class CastRoute extends MediaRoute2ProviderService {
    private static final String KIND = "house.owl.nyx.CAST", ROUTE = "room", SESSION = "cast";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static CastRoute running;
    private String user;

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        show();
    }

    @Override
    public void onDestroy() {
        running = null;
        super.onDestroy();
    }

    private static int steps() {
        return Math.round(Cast.level * CastKeys.STEPS / 100f);
    }

    /** The room and its level now, or that there is none. */
    private void show() {
        Cast.Room r = Cast.room;
        notifyRoutes(r == null ? List.of() : List.of(new MediaRoute2Info.Builder(ROUTE, r.name()).addFeature(KIND).setConnectionState(MediaRoute2Info.CONNECTION_STATE_CONNECTED)
                .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE).setVolumeMax(CastKeys.STEPS).setVolume(steps()).build()));
        if (user != null && r != null) notifySessionUpdated(session());
    }

    private RoutingSessionInfo session() {
        return new RoutingSessionInfo.Builder(SESSION, user).setName(Cast.room.name()).addSelectedRoute(ROUTE).setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                .setVolumeMax(CastKeys.STEPS).setVolume(steps()).build();
    }

    @Override
    public void onCreateSession(long request, String app, String route, Bundle hints) {
        if (Cast.room == null || !getPackageName().equals(app) || !ROUTE.equals(route)) {
            notifyRequestFailed(request, REASON_REJECTED);
            return;
        }
        user = app;
        notifySessionCreated(request, session());
    }

    @Override
    public void onReleaseSession(long request, String session) {
        if (user == null) return;
        user = null;
        notifySessionReleased(session);
    }

    @Override
    public void onSetSessionVolume(long request, String session, int v) {
        Cast.loud(this, v * 100 / CastKeys.STEPS);
    }

    @Override
    public void onSetRouteVolume(long request, String route, int v) {
        Cast.loud(this, v * 100 / CastKeys.STEPS);
    }

    @Override public void onSelectRoute(long request, String session, String route) {}
    @Override public void onDeselectRoute(long request, String session, String route) {}
    @Override public void onTransferToRoute(long request, String session, String route) {}

    /** Puts this app on the route for as long as a cast lasts. */
    static final class Rider implements AutoCloseable {
        private final MediaRouter2 router;
        private final Runnable heard = () -> {
            if (running != null) running.show();
        };
        private boolean asked, over;
        private int tries;
        private final MediaRouter2.RouteCallback routes = new MediaRouter2.RouteCallback() {
            @Override
            public void onRoutesUpdated(List<MediaRoute2Info> all) {
                for (MediaRoute2Info r : all) if (!asked && r.getFeatures().contains(KIND)) {
                    asked = true;
                    router.transferTo(r);
                }
            }
        };
        private final MediaRouter2.TransferCallback rides;

        /** `on`: told the id of the session once Android has it. */
        Rider(Context c, java.util.function.Consumer<String> on) {
            Executor e = main::post;
            router = MediaRouter2.getInstance(c);
            rides = new MediaRouter2.TransferCallback() {
                @Override
                public void onTransfer(MediaRouter2.RoutingController before, MediaRouter2.RoutingController now) {
                    on.accept(now.getId());
                }

                @Override
                public void onTransferFailure(MediaRoute2Info r) {               // the second cast's first try does this, on Android 14
                    if (tries++ < 8) main.postDelayed(() -> {
                        if (over) return;
                        asked = false;
                        routes.onRoutesUpdated(router.getRoutes());
                    }, 300);
                }
            };
            router.registerTransferCallback(e, rides);
            router.registerRouteCallback(e, routes, new RouteDiscoveryPreference.Builder(List.of(KIND), true).build());
            Cast.heard.add(heard);
            heard.run();
        }

        @Override
        public void close() {
            over = true;
            Cast.heard.remove(heard);
            router.unregisterRouteCallback(routes);
            router.unregisterTransferCallback(rides);
            for (MediaRouter2.RoutingController x : router.getControllers()) if (x != router.getSystemController()) x.release();
            main.postDelayed(heard, 500);                                        // the cast is over by then: no route
        }
    }
}
