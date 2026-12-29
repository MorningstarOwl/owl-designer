package house.owl.nyx.personal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.util.List;

/**
 * The phone's volume buttons while it casts: they turn the room up and down, and Android's own volume bar shows it. For Android the room is a
 * remote speaker of ours (CastRoute), and the buttons belong to whoever began to play last; so when another app begins, we begin again. An app that asks
 * for the phone's own media volume by name gets it all the same: that press is seen on the phone's muted volume and passed on (Cast.held).
 */
final class CastKeys implements AutoCloseable {
    static final int STEPS = 20;
    private static final int STEP = 100 / STEPS;
    private static final String CHANGED = "android.media.VOLUME_CHANGED_ACTION", STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE", VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";

    private final Context c;
    private final AudioManager am;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MediaSession session;
    private final CastRoute.Rider rider;
    private VolumeProvider room;
    private final Runnable heard = this::show, again = this::take;

    private final AudioManager.AudioPlaybackCallback others = new AudioManager.AudioPlaybackCallback() {
        @Override
        public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> all) {
            main.removeCallbacks(again);
            main.postDelayed(again, 400);                                        // after that app has said that it plays
        }
    };

    private final BroadcastReceiver phone = new BroadcastReceiver() {
        @Override
        public void onReceive(Context x, Intent i) {
            if (i.getIntExtra(STREAM, -1) != AudioManager.STREAM_MUSIC) return;
            int by = Cast.pressed(c, i.getIntExtra(VALUE, -1));
            if (by == 0) return;
            Cast.loud(c, Cast.level + by * STEP);
            // Android has just shown the phone's muted volume: the room's instead
            session.getController().setVolumeTo(Math.round(Cast.level / (float) STEP), AudioManager.FLAG_SHOW_UI);
        }
    };

    CastKeys(Context c) {
        this.c = c;
        am = c.getSystemService(AudioManager.class);
        session = new MediaSession(c, "nyx-cast");
        session.setCallback(new MediaSession.Callback() {}, main);               // without one the volume never arrives
        remote(null);
        session.setActive(true);
        am.registerAudioPlaybackCallback(others, main);
        c.registerReceiver(phone, new IntentFilter(CHANGED), Context.RECEIVER_NOT_EXPORTED);
        Cast.heard.add(heard);
        rider = new CastRoute.Rider(c, this::remote);
    }

    /** `route`: the id Android has for playing there, or null as long as it has none. */
    private void remote(String route) {
        room = new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, STEPS, Math.round(Cast.level / (float) STEP), route) {
            @Override
            public void onSetVolumeTo(int v) {
                Cast.loud(c, v * STEP);
            }

            @Override
            public void onAdjustVolume(int way) {
                if (way == AudioManager.ADJUST_MUTE) Cast.loud(c, 0);
                else if (way == AudioManager.ADJUST_RAISE || way == AudioManager.ADJUST_LOWER) Cast.loud(c, Cast.level + way * STEP);
            }
        };
        session.setPlaybackToRemote(room);
        take();
    }

    private void take() {
        for (int s : new int[]{PlaybackState.STATE_PAUSED, PlaybackState.STATE_PLAYING}) session.setPlaybackState(new PlaybackState.Builder().setState(s, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1).build());
    }

    private void show() {
        room.setCurrentVolume(Math.round(Cast.level / (float) STEP));
    }

    @Override
    public void close() {
        Cast.heard.remove(heard);
        rider.close();
        c.unregisterReceiver(phone);
        am.unregisterAudioPlaybackCallback(others);
        main.removeCallbacks(again);
        session.release();
    }
}
