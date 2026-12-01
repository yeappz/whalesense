// Yeapps code
package com.whalesense.audio;

public final class Spectrum {
    public static double[] profile(short[] samples, int rate) {
        int[] positions = new int[3];
        for (int part = 0; part < positions.length; part++) positions[part] = (2 * part + 1) * samples.length / 6;
        return profileAt(samples, rate, positions, null);
    }

    private static double[] profileAt(short[] samples, int rate, int[] positions, double[] power) {
        double[] energy = new double[7];
        for (int start : positions) {
            double[] bins = analyze(java.util.Arrays.copyOfRange(samples, start, start + 1024), rate);
            if (power != null) {
                for (int i = 1; i < power.length; i++) power[i] += Math.pow(10, bins[i + 2] / 10) / positions.length;
            }
            for (int b = 0; b < energy.length; b++) {
                int low = (125 << b) * 1024 / rate, high = (250 << b) * 1024 / rate;
                for (int bin = low; bin < Math.min(high, bins.length - 2); bin++) {
                    energy[b] += Math.pow(10, bins[bin + 2] / 10);
                }
            }
        }
        double sum = 0;
        for (double value : energy) sum += value;
        for (int i = 0; i < energy.length; i++) energy[i] /= sum;
        return energy;
    }

    static final class ScanReading {
        final double db;
        final double[] profile;
        final double[] power;

        ScanReading(double db, double[] profile, double[] power) {
            this.db = db;
            this.profile = profile;
            this.power = power;
        }
    }

    static ScanReading scanReading(short[] samples, int rate) {
        return scanReading(samples, rate, false);
    }

    static ScanReading scanReading(short[] samples, int rate, boolean captureTones) {
        int length = rate / 20, frames = samples.length / length;
        if (length < 1024 || frames < 12) return null;
        double[] levels = new double[frames];
        int[] strongest = new int[6];
        java.util.Arrays.fill(strongest, -1);
        double previous = 0, filtered = 0, pole = Math.exp(-2 * Math.PI * 125 / rate);
        for (int frame = 0; frame < frames; frame++) {
            double power = 0;
            for (int i = frame * length; i < (frame + 1) * length; i++) {
                double sample = samples[i] / 32768.0;
                filtered = pole * (filtered + sample - previous);
                previous = sample;
                power += filtered * filtered;
            }
            levels[frame] = power / length;
            for (int i = 0; i < strongest.length; i++) {
                if (strongest[i] != -1 && levels[strongest[i]] > levels[frame]) continue;
                System.arraycopy(strongest, i, strongest, i + 1, strongest.length - i - 1);
                strongest[i] = frame;
                break;
            }
        }
        double peak = levels[strongest[0]], sixth = levels[strongest[strongest.length - 1]];
        if (sixth < peak * .25) return null;
        double signal = 0;
        int[] positions = new int[strongest.length];
        for (int i = 0; i < strongest.length; i++) {
            signal += levels[strongest[i]];
            positions[i] = strongest[i] * length + (length - 1024) / 2;
        }
        signal /= strongest.length;
        java.util.Arrays.sort(levels);
        double floor = levels[frames / 5];
        if (signal >= floor * 4) signal -= floor;
        else if (signal > levels[frames / 2] * 2) return null;
        double db = 10 * Math.log10(Math.max(1e-12, signal));
        if (db < -70) return null;
        double[] power = captureTones ? new double[512] : null;
        return new ScanReading(db, profileAt(samples, rate, positions, power), power);
    }

    static final class ToneSet {
        private final int[] bins;
        private final double[] baseline;

        private ToneSet(int[] bins, double[] baseline) {
            this.bins = bins;
            this.baseline = baseline;
        }

        static ToneSet from(double[] power) {
            if (power == null) return null;
            int[] bins = new int[12];
            double[] baseline = new double[bins.length];
            int count = 0;
            for (; count < bins.length; count++) {
                int best = -1;
                double strongest = 0;
                for (int bin = 18; bin <= 130; bin++) {
                    if (power[bin] <= power[bin - 1] || power[bin] <= power[bin + 1]) continue;
                    boolean separated = true;
                    for (int used = 0; used < count; used++) separated &= Math.abs(bins[used] - bin) > 7;
                    if (!separated) continue;
                    double level = level(power, bin);
                    if (level > strongest) { strongest = level; best = bin; }
                }
                if (best == -1 || (count > 0 && strongest < baseline[0] * .025)) break;
                bins[count] = best;
                baseline[count] = strongest;
            }
            return count < 3 ? null : new ToneSet(java.util.Arrays.copyOf(bins, count),
                    java.util.Arrays.copyOf(baseline, count));
        }

        double change(double[] power) {
            if (power == null) return Double.NaN;
            double[] changes = new double[bins.length];
            int count = 0;
            for (int i = 0; i < bins.length; i++) {
                double actual = level(power, bins[i]);
                if (actual > 0) changes[count++] = 10 * Math.log10(actual / baseline[i]);
            }
            if (count < Math.max(3, (bins.length * 2 + 2) / 3)) return Double.NaN;
            java.util.Arrays.sort(changes, 0, count);
            return (changes[count / 2] + changes[(count - 1) / 2]) * .5;
        }

        private static double level(double[] power, int bin) {
            double noise = (power[bin - 5] + power[bin - 4] + power[bin + 4] + power[bin + 5]) / 4;
            if (power[bin] < Math.max(1e-9, 7 * noise)) return 0;
            return power[bin - 1] + power[bin] + power[bin + 1] - 3 * noise;
        }
    }

    public static boolean similar(double[] first, double[] second) {
        if (first == null || second == null || first.length != second.length) return false;
        double overlap = 0;
        for (int i = 0; i < first.length; i++) overlap += Math.sqrt(first[i] * second[i]);
        return overlap >= .88;
    }

    public static double[] analyze(short[] samples, int rate) {
        int n = samples.length;
        if (n < 2 || (n & (n - 1)) != 0 || rate <= 0) throw new IllegalArgumentException();
        double[] re = new double[n], im = new double[n];
        double sum = 0, mean = 0;
        for (short s : samples) { mean += s; sum += (double)s * s; }
        mean /= n;
        for (int i = 0; i < n; i++) re[i] = (samples[i] - mean) / 32768.0 * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1)));
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double angle = -2 * Math.PI / len;
            for (int base = 0; base < n; base += len) {
                for (int j = 0; j < len / 2; j++) {
                    double c = Math.cos(angle * j), s = Math.sin(angle * j);
                    int a = base + j, b = a + len / 2;
                    double r = re[b] * c - im[b] * s, v = re[b] * s + im[b] * c;
                    re[b] = re[a] - r; im[b] = im[a] - v; re[a] += r; im[a] += v;
                }
            }
        }
        double max = 0; int peak = 0;
        double[] result = new double[n / 2 + 2];
        result[0] = Math.max(-120, 20 * Math.log10(Math.max(1e-6, Math.sqrt(sum / n) / 32768)));
        for (int i = 1; i < n / 2; i++) {
            double mag = Math.hypot(re[i], im[i]) * 4 / n;
            result[i + 2] = Math.max(-120, 20 * Math.log10(Math.max(1e-6, mag)));
            if (mag > max && i * (double)rate / n >= 30) { max = mag; peak = i; }
        }
        result[1] = max > 0.0001 ? peak * (double)rate / n : 0;
        return result;
    }
}
