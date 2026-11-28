// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class StationaryEchoes {
    static final long EXPIRATION_NS = 1_800_000_000L;
    private static final long BETWEEN_CAPTURES_NS = 260_000_000L;
    private static final long CAPTURE_WINDOW_NS = 2_100_000_000L;
    private static final int HISTORY = 5, MIN_VOTES = 3, RAW_PEAKS = 8, MAX_LIVE = 4;
    private static final double CLUSTER_SPAN = .055, DISTINCT_RANGES = .075;

    private static final class Cluster {
        final double metres, spread;
        final int votes;

        Cluster(double metres, double spread, int votes) {
            this.metres = metres;
            this.spread = spread;
            this.votes = votes;
        }
    }

    private static final class Hit {
        final double metres;
        final long stamp;

        Hit(double metres, long stamp) {
            this.metres = metres;
            this.stamp = stamp;
        }
    }

    private static final Comparator<Cluster> PRIORITY = Comparator
            .comparingInt((Cluster cluster) -> cluster.votes).reversed()
            .thenComparingDouble(cluster -> cluster.spread)
            .thenComparingDouble(cluster -> cluster.metres);

    private final double[][] peaks = new double[HISTORY][RAW_PEAKS + 1];
    private final int[] sizes = new int[HISTORY];
    private final long[] stamps = new long[HISTORY];
    private List<Hit> live = new ArrayList<>(MAX_LIVE);
    private int next, captures;
    private long lastCapture;

    // Yeapps code: A finite trusted range has already passed the upstream repeat check.
    boolean offer(double trustedRange, double[] candidateRanges, long stamp) {
        if (captures > 0 && stamp - lastCapture < BETWEEN_CAPTURES_NS) return false;
        int newest = next;
        next = (next + 1) % HISTORY;
        captures = Math.min(captures + 1, HISTORY);
        lastCapture = stamps[newest] = stamp;
        double[] burst = peaks[newest];
        boolean trusted = valid(trustedRange);
        int size = 0;
        if (trusted) burst[size++] = trustedRange;
        if (candidateRanges != null) {
            int limit = size + RAW_PEAKS;
            for (double candidate : candidateRanges) {
                if (valid(candidate) && !contains(burst, size, candidate)) burst[size++] = candidate;
                if (size == limit) break;
            }
        }
        sizes[newest] = size;

        List<Cluster> confirmed = new ArrayList<>();
        if (trusted) confirmed.add(new Cluster(trustedRange, 0, HISTORY + 1));
        if (size > 0) {
            for (int i = 0; i < captures; i++) {
                if (!inCaptureWindow(stamp, stamps[i])) continue;
                for (int p = 0; p < sizes[i]; p++) {
                    Cluster repeat = confirm(peaks[i][p], newest, stamp);
                    if (repeat != null) confirmed.add(repeat);
                }
            }
        }
        confirmed.sort(PRIORITY);
        List<Hit> refreshed = new ArrayList<>(MAX_LIVE);
        for (Cluster cluster : confirmed) {
            if (refreshed.size() == MAX_LIVE) break;
            if (distinct(refreshed, cluster.metres)) refreshed.add(new Hit(cluster.metres, stamp));
        }
        for (Hit older : live) {
            if (refreshed.size() == MAX_LIVE) break;
            if (fresh(stamp, older.stamp) && distinct(refreshed, older.metres)) refreshed.add(older);
        }
        live = refreshed;
        return true;
    }

    double[] ranges(long now) {
        double[] values = new double[live.size()];
        int count = 0;
        for (Hit hit : live) {
            if (fresh(now, hit.stamp)) values[count++] = hit.metres;
        }
        Arrays.sort(values, 0, count);
        return count == values.length ? values : Arrays.copyOf(values, count);
    }

    void clear() {
        next = captures = 0;
        live.clear();
    }

    private Cluster confirm(double low, int newest, long stamp) {
        // Yeapps code: A fixed span and one vote per ping prevent chaining or duplicated peaks.
        double centre = low + CLUSTER_SPAN / 2;
        double sum = 0, minimum = Double.POSITIVE_INFINITY, maximum = Double.NEGATIVE_INFINITY;
        int votes = 0;
        boolean newestAgrees = false;
        for (int i = 0; i < captures; i++) {
            if (!inCaptureWindow(stamp, stamps[i])) continue;
            double closest = Double.NaN, error = Double.POSITIVE_INFINITY;
            for (int p = 0; p < sizes[i]; p++) {
                double peak = peaks[i][p];
                if (peak < low || peak - low > CLUSTER_SPAN) continue;
                double distance = Math.abs(peak - centre);
                if (distance < error) {
                    error = distance;
                    closest = peak;
                }
            }
            if (!Double.isFinite(closest)) continue;
            votes++;
            sum += closest;
            minimum = Math.min(minimum, closest);
            maximum = Math.max(maximum, closest);
            newestAgrees |= i == newest;
        }
        return newestAgrees && votes >= MIN_VOTES ? new Cluster(sum / votes, maximum - minimum, votes) : null;
    }

    private static boolean contains(double[] values, int length, double candidate) {
        for (int i = 0; i < length; i++) if (values[i] == candidate) return true;
        return false;
    }

    private static boolean distinct(List<Hit> hits, double metres) {
        for (Hit hit : hits) if (Math.abs(metres - hit.metres) < DISTINCT_RANGES) return false;
        return true;
    }

    private static boolean fresh(long now, long stamp) {
        long age = now - stamp;
        return age >= 0 && age < EXPIRATION_NS;
    }

    private static boolean inCaptureWindow(long now, long stamp) {
        long age = now - stamp;
        return age >= 0 && age <= CAPTURE_WINDOW_NS;
    }

    private static boolean valid(double metres) {
        return metres >= .45 && metres <= 5.0;
    }
}
