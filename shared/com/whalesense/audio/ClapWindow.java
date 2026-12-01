// Yeapps code
package com.whalesense.audio;

import java.util.Arrays;

final class ClapWindow {
    private static final int FRAME = 160;
    private final double[] peaks = new double[600];
    private final short[] focused = new short[96000];
    private int peak;

    short[] focus(short[] pcm) {
        Arrays.fill(peaks, 0);
        int previous = 0;
        for (int frame = 0; frame < peaks.length; frame++) {
            double energy = 0, difference = 0;
            for (int i = frame * FRAME; i < (frame + 1) * FRAME; i++) {
                int value = pcm[i];
                energy += (double) value * value;
                int change = value - previous;
                difference += (double) change * change;
                previous = value;
            }
            peaks[frame] = difference > .22 * energy ? energy / FRAME : 0;
        }
        int first = strongest(-50);
        if (first < 0) return null;
        int second = strongest(first);
        if (second < 0 || peaks[second] < peaks[first] * .08) return null;
        Arrays.fill(focused, (short) 0);
        peak = 0;
        for (int repeat = 0; repeat < 6; repeat++) {
            int from = ((repeat & 1) == 0 ? first : second) * FRAME - 3 * FRAME;
            int to = repeat * 16000 + 1400;
            int count = Math.min(6400, pcm.length - from);
            System.arraycopy(pcm, from, focused, to, count);
            for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) pcm[from + i]));
        }
        return focused;
    }

    float gain() {
        return (float) Math.max(1, Math.min(10, 10000.0 / Math.max(1, peak)));
    }

    private int strongest(int avoid) {
        int best = -1;
        for (int i = 12; i < peaks.length - 14; i++) {
            if (Math.abs(i - avoid) < 32 || peaks[i] < 900 || (best >= 0 && peaks[i] <= peaks[best])) continue;
            double before = 0, after = 0;
            for (int j = 3; j <= 12; j++) {
                before += peaks[i - j];
                after += peaks[i + j];
            }
            if (peaks[i] > 1.2 * before && peaks[i] > .5 * after) best = i;
        }
        return best;
    }
}
