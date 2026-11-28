// Yeapps code
package com.whalesense;

final class StepOdometry {
    private static final long MAX_SAMPLE_GAP = 250_000_000L;
    private static final long MIN_PULSE = 65_000_000L, MAX_PULSE = 380_000_000L;
    private static final long MIN_STEP = 320_000_000L, MAX_STEP = 1_200_000_000L;
    private static final double PULSE_EDGE = .28, MIN_PEAK = 1.15, MAX_PEAK = 9;

    private final double strideMetres;
    private final double[] committedX = new double[2], committedY = new double[2];
    private final long[] committedTime = new long[2];
    private double x, y;
    private int steps, committed;
    private boolean seen, pulse, candidate, walking;
    private long lastSample, pulseStart, peakTime, candidateTime;
    private double peak, peakHeading, candidateHeading, candidatePeak;

    StepOdometry(double strideMetres) {
        if (!Double.isFinite(strideMetres) || strideMetres < .20 || strideMetres > 1.20) {
            throw new IllegalArgumentException("Stride must be 0.20–1.20 m");
        }
        this.strideMetres = strideMetres;
    }

    double x() { return x; }
    double y() { return y; }
    int steps() { return steps; }
    int committedCount() { return committed; }
    double committedX(int index) { return committedX[index]; }
    double committedY(int index) { return committedY[index]; }
    long committedTime(int index) { return committedTime[index]; }

    void reset() {
        x = y = 0;
        steps = committed = 0;
        seen = false;
        stopCadence();
    }

    // Yeapps code: Vertical acceleration excludes gravity. Heading follows the expected direction of travel.
    boolean offer(long timeNanos, double verticalAcceleration, double relativeHeadingDegrees) {
        committed = 0;
        if (seen && timeNanos - lastSample <= 0) return false;
        if (seen && timeNanos - lastSample > MAX_SAMPLE_GAP) stopCadence();
        seen = true;
        lastSample = timeNanos;
        if (!Double.isFinite(verticalAcceleration) || !Double.isFinite(relativeHeadingDegrees)) {
            stopCadence();
            return false;
        }
        if (verticalAcceleration > PULSE_EDGE) {
            if (!pulse) {
                pulse = true;
                pulseStart = timeNanos;
                peak = 0;
            }
            if (verticalAcceleration > peak) {
                peak = verticalAcceleration;
                peakTime = timeNanos;
                peakHeading = relativeHeadingDegrees;
            }
            return false;
        }
        if (!pulse) return false;
        pulse = false;
        long duration = timeNanos - pulseStart;
        return duration >= MIN_PULSE && duration <= MAX_PULSE && peak >= MIN_PEAK && peak <= MAX_PEAK
                && acceptFootfall();
    }

    private boolean acceptFootfall() {
        long spacing = peakTime - candidateTime;
        if (candidate && spacing < MIN_STEP) return false;
        boolean consecutive = candidate && spacing <= MAX_STEP;
        if (!consecutive || (!walking && (peak * 2.8 < candidatePeak || candidatePeak * 2.8 < peak))) {
            rememberFootfall();
            walking = false;
            return false;
        }
        if (!walking) move(candidateHeading, candidateTime);
        move(peakHeading, peakTime);
        rememberFootfall();
        walking = true;
        return true;
    }

    private void rememberFootfall() {
        candidate = true;
        candidateTime = peakTime;
        candidateHeading = peakHeading;
        candidatePeak = peak;
    }

    private void move(double heading, long time) {
        double radians = Math.toRadians(Math.IEEEremainder(heading, 360));
        x += strideMetres * Math.sin(radians);
        y += strideMetres * Math.cos(radians);
        steps++;
        committedX[committed] = x;
        committedY[committed] = y;
        committedTime[committed++] = time;
    }

    private void stopCadence() { pulse = candidate = walking = false; }
}
