// Yeapps code
package com.whalesense;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

final class SurveyPose implements SensorEventListener {
    interface WalkInput { void sample(long timeNanos, double acceleration, double heading); }
    private static final long FRESH_NS = 800_000_000L;
    private static final long SETTLE_NS = 450_000_000L;
    private static final float FACE_UP = .88f;
    private static final double MAX_HEADING_ERROR = Math.toRadians(18);

    private final SensorManager manager;
    private final Sensor accelerometer, magnetometer, rotationVector;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listener;
    private final Runnable dispatch = this::dispatch;
    private final float[] gravity = new float[3], field = new float[3];
    private final float[] rotation = new float[9], magneticRotation = new float[9];
    private boolean started, listeningMotion, listeningField, listeningRotation;
    private boolean rotationReliable, fieldReliable, fieldNormal;
    private long accelTime, fieldTime, rotationTime, settleUntil;
    private boolean sentMoving, sentFlat, sentFlatKnown;
    private double sentHeading = Double.NaN;
    private WalkInput walking;

    SurveyPose(Context context, Runnable listener) {
        this.listener = listener;
        manager = context.getSystemService(SensorManager.class);
        accelerometer = sensor(Sensor.TYPE_ACCELEROMETER);
        magnetometer = sensor(Sensor.TYPE_MAGNETIC_FIELD);
        Sensor fused = sensor(Sensor.TYPE_ROTATION_VECTOR);
        rotationVector = fused == null ? sensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) : fused;
    }

    private Sensor sensor(int type) {
        return manager == null ? null : manager.getDefaultSensor(type);
    }

    void start() {
        if (started || manager == null) return;
        started = true;
        listeningMotion = register(accelerometer);
        listeningField = register(magnetometer);
        listeningRotation = register(rotationVector);
        if (listeningMotion || listeningRotation) handler.post(dispatch);
    }

    private boolean register(Sensor sensor) {
        return sensor != null && manager.registerListener(this, sensor,
                sensor == accelerometer ? SensorManager.SENSOR_DELAY_GAME : SensorManager.SENSOR_DELAY_UI, handler);
    }

    void walking(WalkInput listener) { walking = listener; }

    void stop() {
        if (!started) return;
        started = false;
        manager.unregisterListener(this);
        handler.removeCallbacks(dispatch);
        listeningMotion = listeningField = listeningRotation = false;
        rotationReliable = fieldReliable = fieldNormal = false;
        accelTime = fieldTime = rotationTime = settleUntil = 0;
        sentMoving = sentFlat = sentFlatKnown = false;
        sentHeading = Double.NaN;
    }

    boolean motionAvailable() { return started ? listeningMotion : accelerometer != null; }

    boolean headingSupported() {
        return started ? listeningRotation || listeningMotion && listeningField
                : rotationVector != null || accelerometer != null && magnetometer != null;
    }

    boolean moving() {
        long now = SystemClock.elapsedRealtimeNanos();
        return fresh(accelTime, now) && now < settleUntil;
    }

    boolean flatKnown() {
        long now = SystemClock.elapsedRealtimeNanos();
        return fresh(accelTime, now) || fresh(rotationTime, now);
    }

    boolean flat() { return flatAt(SystemClock.elapsedRealtimeNanos()); }

    private boolean flatAt(long now) {
        if (fresh(accelTime, now)) {
            double gravityStrength = norm(gravity);
            return gravityStrength >= 5 && gravity[2] >= FACE_UP * gravityStrength;
        }
        return fresh(rotationTime, now) && rotation[8] >= FACE_UP;
    }

    double heading() {
        long now = SystemClock.elapsedRealtimeNanos();
        if (!flatAt(now) || fresh(fieldTime, now) && !fieldNormal) return Double.NaN;
        if (fresh(rotationTime, now) && rotationReliable && rotation[8] >= FACE_UP) return azimuth(rotation);
        if (fresh(accelTime, now) && fresh(fieldTime, now) && fieldReliable
                && SensorManager.getRotationMatrix(magneticRotation, null, gravity, field)) {
            return azimuth(magneticRotation);
        }
        return Double.NaN;
    }

    private static double azimuth(float[] matrix) {
        double degrees = Math.toDegrees(Math.atan2(matrix[1], matrix[4]));
        return degrees < 0 ? degrees + 360 : degrees;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!started || event.values.length < 3 || !Float.isFinite(event.values[0])
                || !Float.isFinite(event.values[1]) || !Float.isFinite(event.values[2])) return;
        long now = SystemClock.elapsedRealtimeNanos();
        long time = Math.min(now, event.timestamp);
        if (!fresh(time, now)) return;
        switch (event.sensor.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
                acceptAcceleration(event.values, time);
                break;
            case Sensor.TYPE_MAGNETIC_FIELD:
                if (time < fieldTime) return;
                System.arraycopy(event.values, 0, field, 0, field.length);
                fieldTime = time;
                fieldReliable = event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM;
                double strength = norm(field);
                fieldNormal = strength >= 20 && strength <= 75;
                break;
            case Sensor.TYPE_ROTATION_VECTOR:
            case Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR:
                if (time < rotationTime || event.values.length > 3 && !Float.isFinite(event.values[3])) return;
                SensorManager.getRotationMatrixFromVector(rotation, event.values);
                rotationTime = time;
                float error = event.values.length > 4 ? event.values[4] : -1;
                rotationReliable = error >= 0 ? error <= MAX_HEADING_ERROR
                        && (error > 0 || event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM)
                        : event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM;
                break;
            default:
                break;
        }
    }

    private void acceptAcceleration(float[] sample, long time) {
        if (time <= accelTime) return;
        double vertical = Double.NaN;
        if (!fresh(accelTime, time)) {
            System.arraycopy(sample, 0, gravity, 0, gravity.length);
            settleUntil = time + SETTLE_NS;
        } else {
            double discrepancy = 0, projection = 0, strength = norm(gravity);
            float blend = (float) ((time - accelTime) / (220_000_000.0 + time - accelTime));
            for (int i = 0; i < gravity.length; i++) {
                float difference = sample[i] - gravity[i];
                discrepancy += difference * difference;
                projection += difference * gravity[i];
                gravity[i] += blend * difference;
            }
            if (discrepancy >= .48 * .48 || Math.abs(norm(sample) - SensorManager.GRAVITY_EARTH) > .7) {
                settleUntil = time + SETTLE_NS;
            }
            if (strength >= 5) vertical = projection / strength;
        }
        accelTime = time;
        if (walking != null && Double.isFinite(vertical)) {
            walking.sample(System.nanoTime() + time - SystemClock.elapsedRealtimeNanos(), vertical, heading());
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) return;
        if (sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) fieldReliable = false;
        if (sensor == rotationVector) rotationReliable = false;
    }

    private void dispatch() {
        if (!started) return;
        double degrees = heading();
        boolean moving = moving(), flat = flat(), known = flatKnown();
        if (moving != sentMoving || flat != sentFlat || known != sentFlatKnown
                || headingChanged(sentHeading, degrees)) {
            sentHeading = degrees;
            sentMoving = moving;
            sentFlat = flat;
            sentFlatKnown = known;
            listener.run();
        }
        if (started) handler.postDelayed(dispatch, 125);
    }

    private static boolean headingChanged(double previous, double current) {
        if (Double.isNaN(previous) || Double.isNaN(current)) return Double.isNaN(previous) != Double.isNaN(current);
        return Math.abs(Math.IEEEremainder(current - previous, 360)) >= 1;
    }

    private static boolean fresh(long time, long now) { return time > 0 && now - time < FRESH_NS; }

    private static double norm(float[] vector) {
        return Math.sqrt(vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2]);
    }
}
