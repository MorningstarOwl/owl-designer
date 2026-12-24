package house.owl.nyx.face;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

/**
 * The Android half of the ambient dim: the light sensor only, while the activity is resumed, ~5 readings a second.
 * The decision itself is in {@link Ambient}; this class only carries samples to it.
 *
 * <p>Callbacks arrive on the main thread (registered without a handler), which is where the face's own tick and
 * the admin API's test hooks run, so {@link Ambient} needs no posting of its own.
 */
public final class AmbientSensor implements SensorEventListener {
    private final SensorManager sensors;
    private final Sensor light;
    private final Ambient ambient;

    public AmbientSensor(Context context, Ambient ambient) {
        this.ambient = ambient;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        light = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
    }

    public boolean present() {
        return light != null;
    }

    public Ambient ambient() {
        return ambient;
    }

    public void start() {
        if (light != null) sensors.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL);
    }

    public void stop() {
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_LIGHT) return;
        if (event.values == null || event.values.length == 0) return;
        ambient.sample(event.values[0], SystemClock.elapsedRealtime());
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // A light sensor's accuracy rating says nothing about the room; the readings are filtered in Ambient.
    }
}
