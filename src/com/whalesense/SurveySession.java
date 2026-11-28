// Yeapps code
package com.whalesense;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

final class SurveySession {
    enum Mode { SOUND, ECHO }

    private static final double[] X = {0, 0, .60, .60, 0}, Y = {0, .60, .60, .30, 0};
    private static final String[] MOVES = {"Start", "60 cm forward", "60 cm right", "30 cm back", "Return to start"};
    private static final long SETTLE_NS = 300_000_000L, SOUND_WINDOW_NS = 3_000_000_000L;
    private static final long SOUND_MIN_HOP_NS = 925_000_000L;
    private static final long ECHO_INTERVAL_NS = 250_000_000L, TIMEOUT_NS = 16_000_000_000L;
    private static final double SOUND_SPREAD = 1.7, ECHO_SPREAD = .18;

    private final Mode mode;
    private final double[] readings = new double[X.length];
    private final double[] echoes = new double[5], sorted = new double[5];
    private String label, pendingLabel, status = "Measure";
    private int step, echoCount, nextEcho, received, usable;
    private boolean collecting, soundSeen;
    private long started, pendingTime, lastSound, lastEcho;
    private double pendingDb;

    SurveySession(Mode mode, String selectedLabel) {
        this.mode = Objects.requireNonNull(mode);
        label = mode == Mode.SOUND ? normalize(selectedLabel) : null;
        Arrays.fill(readings, Double.NaN);
    }

    static int stopCount() { return X.length; }
    static double x(int step) { return X[step]; }
    static double y(int step) { return Y[step]; }
    static String instruction(int step) { return step >= X.length ? "Complete" : MOVES[step]; }

    int step() { return step; }
    boolean collecting() { return collecting; }
    boolean complete() { return step == X.length; }
    String status() { return status; }
    String label() { return label; }
    double[] readings() { return readings.clone(); }
    public String diagnostics() {
        return String.format(Locale.US, "%s: %d usable / %d received", mode, usable, received);
    }

    boolean begin(long nowNanos) {
        if (collecting || complete()) return false;
        started = nowNanos;
        pendingLabel = null;
        echoCount = nextEcho = received = usable = 0;
        soundSeen = false;
        status = "Hold still";
        collecting = true;
        return true;
    }

    boolean timeout(long nowNanos) {
        return collecting && nowNanos - started >= TIMEOUT_NS && interrupt("Retry");
    }

    boolean interrupt(String reason) {
        if (!collecting) return false;
        collecting = false;
        status = retryStatus(reason);
        return true;
    }

    boolean retryLast(String reason) {
        if (!complete()) return false;
        readings[--step] = Double.NaN;
        status = retryStatus(reason);
        return true;
    }

    private static String retryStatus(String reason) { return reason == null || reason.isEmpty() ? "Retry" : reason; }

    // Yeapps code: The label comes from a full model window. The measured level uses its final second.
    boolean offerSound(String qualifiedLabel, double db, boolean clipped, long windowEndNanos) {
        if (mode != Mode.SOUND || !collecting) return false;
        received++;
        if (!inWindow(windowEndNanos, SETTLE_NS + SOUND_WINDOW_NS)
                || soundSeen && windowEndNanos - lastSound <= 0) return false;
        soundSeen = true;
        lastSound = windowEndNanos;
        if (clipped) {
            pendingLabel = null;
            status = "Input clipped";
            return false;
        }
        String heard = normalize(qualifiedLabel);
        if (heard == null || !Double.isFinite(db) || db < -90 || db > 0) {
            status = "Waiting for sound";
            return false;
        }
        if (label != null && !label.equals(heard)) {
            pendingLabel = null;
            status = "Match source";
            return false;
        }
        // Yeapps code: The one-second sample hop is fixed. Android block timestamps can jitter around that cadence.
        if (pendingLabel != null && windowEndNanos - pendingTime < SOUND_MIN_HOP_NS) return false;
        usable++;
        boolean same = heard.equals(pendingLabel);
        if (same && Math.abs(db - pendingDb) <= SOUND_SPREAD) {
            label = heard;
            return accept((db + pendingDb) / 2);
        }
        pendingLabel = heard;
        pendingDb = db;
        pendingTime = windowEndNanos;
        status = same ? "Level changed" : "Checking sound";
        return false;
    }

    // Yeapps code: Echo values must be verified returns from separate bursts.
    boolean offerEcho(double metres, long measuredNanos) {
        if (mode != Mode.ECHO || !collecting) return false;
        received++;
        if (!inWindow(measuredNanos, SETTLE_NS) || !Double.isFinite(metres) || metres < .45 || metres > 5
                || echoCount > 0 && measuredNanos - lastEcho < ECHO_INTERVAL_NS) return false;
        usable++;
        lastEcho = measuredNanos;
        echoes[nextEcho] = metres;
        nextEcho = (nextEcho + 1) % echoes.length;
        echoCount = Math.min(echoCount + 1, echoes.length);
        status = "Checking echo";
        if (echoCount < 3) return false;
        System.arraycopy(echoes, 0, sorted, 0, echoCount);
        Arrays.sort(sorted, 0, echoCount);
        int best = -1;
        double tightest = ECHO_SPREAD;
        for (int i = 0; i + 2 < echoCount; i++) {
            double spread = sorted[i + 2] - sorted[i];
            if (spread <= tightest) { best = i; tightest = spread; }
        }
        return best >= 0 && accept(sorted[best + 1]);
    }

    private boolean inWindow(long observed, long earliest) {
        long fromStart = observed - started;
        return fromStart >= earliest && fromStart < TIMEOUT_NS;
    }

    private boolean accept(double reading) {
        readings[step++] = reading;
        collecting = false;
        status = complete() ? "Complete" : "Measure";
        return true;
    }

    private static String normalize(String name) {
        if (name == null) return null;
        String value = name.trim().toLowerCase(Locale.ROOT);
        return value.isEmpty() ? null : value;
    }
}
