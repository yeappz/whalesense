// Yeapps code
package com.whalesense;

import java.util.Arrays;

final class QuickWallCapture {
    static final long TIMEOUT_NS = 9_000_000_000L;
    private static final long SETTLE_NS = 280_000_000L, BETWEEN_NS = 240_000_000L;
    private static final int BURSTS = 7, MIN_MATCHES = 3, RANGE_LIMIT = 8;
    private static final double CLUSTER_METRES = .055;
    private final double[][] stations = new double[QuickWallSweep.STOPS][];
    private final double[][] bursts = new double[BURSTS][];
    private int step, captured;
    private long start, last;
    private boolean collecting;

    int step() { return step; }
    int captured() { return captured; }
    boolean collecting() { return collecting; }
    boolean complete() { return step == stations.length; }
    double[][] ranges() { return stations.clone(); }

    boolean begin(long now) {
        if (collecting || complete()) return false;
        captured = 0;
        start = now;
        last = 0;
        collecting = true;
        return true;
    }

    void pause() { collecting = false; }

    boolean offer(double[] values, long stamp) {
        if (!collecting || stamp - start < SETTLE_NS || stamp - start >= TIMEOUT_NS
                || captured > 0 && stamp - last < BETWEEN_NS) return false;
        int size = Math.min(RANGE_LIMIT, values.length);
        bursts[captured++] = Arrays.copyOf(values, size);
        last = stamp;
        if (captured != BURSTS) return false;
        collecting = false;
        double[] candidates = consistentPeaks();
        if (candidates.length > 0) stations[step++] = candidates;
        return true;
    }

    private double[] consistentPeaks() {
        double[] peaks = new double[RANGE_LIMIT];
        int count = 0;
        for (double[] burst : bursts) {
            for (double centre : burst) {
                if (!(centre >= .45 && centre <= 5)) continue;
                int matches = 0;
                double total = 0;
                for (double[] other : bursts) {
                    double nearest = Double.NaN, error = CLUSTER_METRES;
                    for (double candidate : other) {
                        double difference = Math.abs(candidate - centre);
                        if (candidate >= .45 && candidate <= 5 && difference <= error) {
                            error = difference;
                            nearest = candidate;
                        }
                    }
                    if (Double.isFinite(nearest)) { matches++; total += nearest; }
                }
                if (matches < MIN_MATCHES) continue;
                double mean = total / matches;
                boolean duplicate = false;
                for (int i = 0; i < count; i++) if (Math.abs(peaks[i] - mean) < .075) duplicate = true;
                if (!duplicate) {
                    peaks[count++] = mean;
                    if (count == peaks.length) return Arrays.copyOf(peaks, count);
                }
            }
        }
        return Arrays.copyOf(peaks, count);
    }
}
