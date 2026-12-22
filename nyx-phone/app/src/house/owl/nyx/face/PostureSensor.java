package house.owl.nyx.face;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

/** The Android half of posture detection: the accelerometer only, while the activity is resumed. */
public final class PostureSensor implements SensorEventListener {
    private final SensorManager sensors;
    private final Sensor accelerometer;
    private final Posture posture;

    public PostureSensor(Context context, Posture.Listener listener) {
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        posture = new Posture(listener);
    }

    public boolean present() {
        return accelerometer != null;
    }

    public Posture posture() {
        return posture;
    }

    public void start() {
        if (accelerometer != null) sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
    }

    public void stop() {
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        posture.sample(event.values[0], event.values[1], event.values[2], SystemClock.elapsedRealtime());
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // The accelerometer's accuracy does not change the posture rule; raw samples are filtered above.
    }
}