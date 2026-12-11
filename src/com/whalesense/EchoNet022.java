// Yeapps code
package com.whalesense;

import java.util.Arrays;

public final class EchoNet022 {
    public static final int FIRST_BIN = 60;
    public static final int BINS = 781;
    public static final int RATE = 48000;

    private EchoNet022() {}

    public static float normalize(double residual, double direct) {
        return (float) ((Math.log10(Math.abs(residual) / direct + 1e-4) + 4) / 4);
    }

    public static double[] ranges(float[] probabilities) {
        if (probabilities == null || probabilities.length != BINS) return null;
        for (float value : probabilities) if (!Float.isFinite(value)) return null;
        int[] peaks = new int[4];
        double[] ranges = new double[peaks.length];
        int count = 0;
        while (count < peaks.length) {
            int best = -1;
            float score = .5f;
            for (int i = 1; i < BINS - 1; i++) {
                float value = probabilities[i];
                if (value <= score || value < probabilities[i - 1] || value <= probabilities[i + 1]) continue;
                boolean separate = true;
                for (int j = 0; j < count; j++) if (Math.abs(peaks[j] - i) < 12) separate = false;
                if (separate) {
                    best = i;
                    score = value;
                }
            }
            if (best < 0) break;
            double left = probabilities[best - 1], right = probabilities[best + 1];
            double offset = .5 * (left - right) / (left - 2 * score + right);
            peaks[count] = best;
            ranges[count++] = (FIRST_BIN + best + offset) * 343.0 / (2 * RATE);
        }
        return Arrays.copyOf(ranges, count);
    }
}
