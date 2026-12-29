package house.owl.nyx.personal;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.service.voice.VoiceInteractionService;

/** What the phone keeps bound while Nyx is its digital assistant. */
public final class Assistant extends VoiceInteractionService {
    private static Assistant me;

    /** Brings her up with these words instead of listening (after an unlock, or from the connected computer). */
    static boolean ask(String words) {
        if (me == null) return false;
        Bundle b = new Bundle();
        b.putString("words", words);
        me.showSession(b, 0);
        return true;
    }

    /** Brings her up only to say this. */
    static void tell(String line) {
        if (me == null) return;
        Bundle b = new Bundle();
        b.putString("tell", line);
        me.showSession(b, 0);
    }

    /** Brings her up listening, as the side button does. */
    static boolean listen() {
        if (me == null) return false;
        me.showSession(new Bundle(), 0);
        return true;
    }

    /** Brings her up in another way than listening: Bar.TYPE or Bar.FIND. */
    static boolean show(String how) {
        if (me == null) return false;
        Bundle b = new Bundle();
        b.putString("how", how);
        me.showSession(b, 0);
        return true;
    }

    static boolean here() {
        return me != null;
    }

    /** "Hey Nyx": over what is open, or over the lock screen with the screen turned on. */
    static boolean called() {
        if (me == null) return false;
        if (Car.on()) {
            Driver.called(me);
            return true;
        }
        if (me.getSystemService(KeyguardManager.class).isKeyguardLocked() || !me.getSystemService(PowerManager.class).isInteractive()) {
            me.startActivity(new Intent(me, LockActivity.class).putExtra("called", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            return true;
        }
        Bundle b = new Bundle();
        b.putBoolean("called", true);
        me.showSession(b, 0);
        return true;
    }

    /** Opens something from the car, with the phone dark: only the phone's assistant may. */
    static boolean open(Intent i) {
        if (me == null) return false;
        try {
            me.startActivity(i);
            return true;
        } catch (RuntimeException e) {
            Journal.put(me, "wouldn't open", "error", e.getClass().getSimpleName());
            return false;
        }
    }

    /** What "Hey Nyx" depends on. She is always running while she is the assistant, so these need no service of their own. */
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) Car.opened(c);
            Drain.changed(c);
            WakeService.check(c);
        }
    };
    /** Android Auto says when it comes and goes. */
    private final BroadcastReceiver car = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Car.look(c);
        }
    };
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] d) {
            Car.look(Assistant.this);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] d) {
            Car.look(Assistant.this);
        }
    };

    @Override
    public void onReady() {
        super.onReady();
        me = this;
        Journal.put(this, "ready");
        Panel.learnNames(this);
        Mistakes.tidy(this);
        History.start(this);
        IntentFilter f = new IntentFilter();
        for (String s : new String[]{Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_BATTERY_LOW, Intent.ACTION_BATTERY_OKAY,
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT}) f.addAction(s);
        registerReceiver(changes, f, RECEIVER_NOT_EXPORTED);
        registerReceiver(car, new IntentFilter(Car.CHANGED), RECEIVER_EXPORTED);                  // it carries nothing; she asks Android Auto herself
        Car.look(this);
        getSystemService(AudioManager.class).registerAudioDeviceCallback(devices, null);          // which calls back at once, too
        WakeService.check(this);
    }

    @Override
    public void onShutdown() {
        if (me != null) {
            unregisterReceiver(changes);
            unregisterReceiver(car);
            getSystemService(AudioManager.class).unregisterAudioDeviceCallback(devices);
        }
        me = null;
        WakeService.check(this);
        super.onShutdown();
    }

    /** Some launches from the lock screen come here instead of to the session. */
    @Override
    public void onLaunchVoiceAssistFromKeyguard() {
        startActivity(new Intent(this, LockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }
}
