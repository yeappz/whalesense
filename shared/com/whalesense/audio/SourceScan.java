// Yeapps code
package com.whalesense.audio;

public final class SourceScan {
    public static final double[] X = {0, 0, .60, .60, 0};
    public static final double[] Y = {0, .60, .60, .30, 0};
    public static final int POINTS = X.length;
    private static final int SITES = POINTS - 1;
    private static final double SEARCH_LIMIT = 4, GRID_STEP = .06;

    static boolean sameReturnLevel(double start, double returned) {
        return Math.abs(start - returned) <= 1.5;
    }

    public static final class Estimate {
        public final boolean valid;
        public final boolean hasRange;
        public final double x, y, distance, bearing, error, low, high, angleSpread;
        public final String reason;
        Estimate(boolean valid, boolean hasRange, double x, double y, double error, double low, double high, double spread, String reason) {
            this.valid = valid; this.x = x; this.y = y; this.error = error; this.low = low; this.high = high;
            this.hasRange = hasRange;
            this.angleSpread = Math.toDegrees(spread);
            this.reason = reason;
            distance = Math.hypot(x, y);
            bearing = Math.toDegrees(Math.atan2(x, y));
        }

        public Estimate relativeToHeading(double clockwiseTurn) {
            if (!valid || !Double.isFinite(clockwiseTurn) || clockwiseTurn == 0) return this;
            double radians = Math.toRadians(clockwiseTurn);
            double cosine = Math.cos(radians), sine = Math.sin(radians);
            return new Estimate(true, hasRange, x * cosine - y * sine, y * cosine + x * sine,
                    error, low, high, Math.toRadians(angleSpread), reason);
        }

    }
    private static double cost(double x, double y, double[] db) {
        double sum = 0, square = 0;
        for (int i = 0; i < SITES; i++) {
            double dx = x - X[i], dy = y - Y[i], squared = dx * dx + dy * dy;
            if (squared < .0225) return Double.POSITIVE_INFINITY;
            // Yeapps code: Each site implies a source level. A good location gives similar levels.
            double level = db[i] + 10 * Math.log10(squared);
            sum += level;
            square += level * level;
        }
        double mean = sum / SITES;
        return Math.sqrt(Math.max(0, square / SITES - mean * mean));
    }
    public static Estimate solve(double[] db) {
        if (db.length != POINTS) throw new IllegalArgumentException("Five measurements required");
        double min = 0, max = -120;
        for (double d : db) { if (!Double.isFinite(d) || d < -70 || d > -3) return rejected("Invalid level"); min = Math.min(min, d); max = Math.max(max, d); }
        if (!sameReturnLevel(db[0], db[POINTS - 1])) return rejected("Sound changed");
        if (max - min < 2) return rejected("Low variation");
        double returnDrift = Math.abs(db[0] - db[POINTS - 1]);
        db = db.clone();
        db[0] = (db[0] + db[POINTS - 1]) / 2;
        double best = Double.POSITIVE_INFINITY, bx = 0, by = 0;
        for (double x = -SEARCH_LIMIT; x <= SEARCH_LIMIT; x += GRID_STEP) {
            for (double y = -SEARCH_LIMIT; y <= SEARCH_LIMIT; y += GRID_STEP) {
            double error = cost(x, y, db); if (error < best) { best = error; bx = x; by = y; }
            }
        }
        double cx = bx, cy = by;
        for (double x = cx - GRID_STEP; x <= cx + GRID_STEP; x += .01) for (double y = cy - GRID_STEP; y <= cy + GRID_STEP; y += .01) {
            double error = cost(x, y, db); if (error < best) { best = error; bx = x; by = y; }
        }
        if (best > 1.25) return rejected("Unsteady sound");
        double bearing = Math.atan2(bx, by), low = Math.hypot(bx, by), high = low, spread = 0;
        // Yeapps code: Include other positions that fit within the measurement margin.
        for (double x = -SEARCH_LIMIT; x <= SEARCH_LIMIT; x += GRID_STEP) {
            for (double y = -SEARCH_LIMIT; y <= SEARCH_LIMIT; y += GRID_STEP) {
                if (cost(x, y, db) > best + .50 + returnDrift / 4) continue;
                double distance = Math.hypot(x, y);
                low = Math.min(low, distance);
                high = Math.max(high, distance);
                double angle = Math.atan2(x, y) - bearing;
                spread = Math.max(spread, Math.abs(Math.atan2(Math.sin(angle), Math.cos(angle))));
            }
        }
        if (spread > Math.PI / 5) return rejected("Unclear position");
        boolean range = high <= 3 && high - low <= Math.max(.65, .85 * Math.hypot(bx, by));
        return new Estimate(true, range, bx, by, best, Math.max(.10, low - .15), high + .15, spread, "Rough estimate");
    }
    private static Estimate rejected(String reason) { return new Estimate(false, false, 0, 0, 0, 0, 0, 0, reason); }

}
