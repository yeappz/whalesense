// Yeapps code
package com.whalesense;

final class QuickWallSweep {
    static final int STOPS = 3;
    static final double STEP_METRES = .40;
    static final double[] X = {0, STEP_METRES, STEP_METRES};
    static final double[] Y = {0, 0, -STEP_METRES};
    private static final int BOTTOM_OPENING_DEGREES = 65;
    private static final double MIN_RANGE = .45, MAX_RANGE = 5.0;
    private static final double MAX_RMS_ERROR = .032, MAX_SAMPLE_ERROR = .045;
    private static final double MAX_SPREAD_DEGREES = 16, MAX_SPREAD_METRES = .12;

    static final class Fit {
        final double bearingDegrees, distanceMetres;
        final double x1, y1, x2, y2, normalX, normalY, residualMetres;
        final double[] measuredRanges;

        private Fit(double angle, double distance, double residual, double origin, double right, double bottomRight) {
            normalX = Math.sin(angle);
            normalY = -Math.cos(angle);
            bearingDegrees = Math.toDegrees(Math.atan2(normalX, normalY));
            distanceMetres = distance;
            residualMetres = residual;
            measuredRanges = new double[]{origin, right, bottomRight};
            double tangentX = -normalY, tangentY = normalX;
            double start = 0, end = 0;
            for (int i = 1; i < STOPS; i++) {
                double along = tangentX * X[i] + tangentY * Y[i];
                start = Math.min(start, along);
                end = Math.max(end, along);
            }
            x1 = normalX * distance + tangentX * start;
            y1 = normalY * distance + tangentY * start;
            x2 = normalX * distance + tangentX * end;
            y2 = normalY * distance + tangentY * end;
        }
    }

    private QuickWallSweep() { }

    // Yeapps code: Rows contain repeatable ranges at the origin, right, and bottom-right mic positions.
    static Fit fit(double[][] rangesByPose) {
        if (rangesByPose == null || rangesByPose.length != STOPS) return null;
        for (double[] ranges : rangesByPose) {
            if (ranges == null || ranges.length == 0) return null;
        }
        Fit best = null;
        double lowDistance = Double.POSITIVE_INFINITY, highDistance = Double.NEGATIVE_INFINITY;
        double lowAngle = Double.POSITIVE_INFINITY, highAngle = Double.NEGATIVE_INFINITY;
        for (double origin : rangesByPose[0]) {
            if (!validRange(origin)) continue;
            for (double right : rangesByPose[1]) {
                if (!validRange(right) || Math.abs(right - origin) > 1.22 * STEP_METRES) continue;
                double prediction = predictLast(origin, right);
                for (double bottomRight : rangesByPose[2]) {
                    if (!Double.isFinite(prediction) || Math.abs(prediction - bottomRight) > .16) continue;
                    if (!validRange(bottomRight)) continue;
                    Fit candidate = fitCandidate(origin, right, bottomRight);
                    if (candidate == null) continue;
                    double angle = Math.toDegrees(Math.atan2(candidate.normalX, -candidate.normalY));
                    lowAngle = Math.min(lowAngle, angle);
                    highAngle = Math.max(highAngle, angle);
                    lowDistance = Math.min(lowDistance, candidate.distanceMetres);
                    highDistance = Math.max(highDistance, candidate.distanceMetres);
                    if (highAngle - lowAngle > MAX_SPREAD_DEGREES || highDistance - lowDistance > MAX_SPREAD_METRES) return null;
                    if (best == null || candidate.residualMetres < best.residualMetres) best = candidate;
                }
            }
        }
        return best;
    }

    // Yeapps code: The first lateral slide determines nx; the wall faces the bottom-edge sector.
    static double predictLast(double origin, double right) {
        double nx = (origin - right) / STEP_METRES;
        if (Math.abs(nx) > Math.sin(Math.toRadians(BOTTOM_OPENING_DEGREES))) return Double.NaN;
        return right - STEP_METRES * Math.sqrt(1 - nx * nx);
    }

    private static Fit fitCandidate(double origin, double right, double bottomRight) {
        double nx = (origin - right) / STEP_METRES, ny = (bottomRight - right) / STEP_METRES;
        double norm = Math.hypot(nx, ny);
        if (norm < .78 || norm > 1.22 || ny >= 0) return null;
        double rawAngle = Math.toDegrees(Math.atan2(nx, -ny));
        if (Math.abs(rawAngle) > BOTTOM_OPENING_DEGREES) return null;

        double rightChange = right - origin, bottomRightChange = bottomRight - origin;
        double bestError = Double.POSITIVE_INFINITY;
        int bestDegree = 0;
        for (int degree = -BOTTOM_OPENING_DEGREES; degree <= BOTTOM_OPENING_DEGREES; degree++) {
            double error = squaredError(Math.toRadians(degree), rightChange, bottomRightChange);
            if (error < bestError) {
                bestDegree = degree;
                bestError = error;
            }
        }
        double low = Math.toRadians(Math.max(-BOTTOM_OPENING_DEGREES, bestDegree - 1));
        double high = Math.toRadians(Math.min(BOTTOM_OPENING_DEGREES, bestDegree + 1));
        for (int iteration = 0; iteration < 16; iteration++) {
            double a = (2 * low + high) / 3, b = (low + 2 * high) / 3;
            if (squaredError(a, rightChange, bottomRightChange) <= squaredError(b, rightChange, bottomRightChange)) high = b;
            else low = a;
        }
        double angle = (low + high) / 2;
        double residual = Math.sqrt(squaredError(angle, rightChange, bottomRightChange) / STOPS);
        if (residual > MAX_RMS_ERROR) return null;
        double r1 = rightChange + STEP_METRES * Math.sin(angle);
        double r2 = bottomRightChange + STEP_METRES * (Math.sin(angle) + Math.cos(angle));
        double average = (r1 + r2) / STOPS;
        double distance = origin + average;
        if (!validRange(distance) || Math.max(Math.abs(average),
                Math.max(Math.abs(r1 - average), Math.abs(r2 - average))) > MAX_SAMPLE_ERROR) return null;
        return new Fit(angle, distance, residual, origin, right, bottomRight);
    }

    private static double squaredError(double angle, double rightChange, double bottomRightChange) {
        double side = STEP_METRES * Math.sin(angle);
        double r1 = rightChange + side;
        double r2 = bottomRightChange + side + STEP_METRES * Math.cos(angle);
        return (r1 * r1 + r2 * r2 + (r1 - r2) * (r1 - r2)) / STOPS;
    }

    private static boolean validRange(double range) {
        return range >= MIN_RANGE && range <= MAX_RANGE;
    }
}
