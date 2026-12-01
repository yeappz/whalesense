// Yeapps code
package com.whalesense;

import java.util.Arrays;

final class WallRegistration {
    private static final double ORIGIN_TOLERANCE = .035;
    private static final double POSE_SEPARATION = .24;
    private static final double MAX_RANGE_ERROR = .10;
    private static final double MAX_RMS_ERROR = .055;
    private static final double RMS_TIE_TOLERANCE = .021;
    private static final double MIN_LEVER_METRES = .25;
    private static final double MAX_ANGLE_SPREAD_DEGREES = 10;
    private static final int MAX_HALF_DEGREES = 50;
    private static final double EPSILON = 1e-9;

    enum Status { ALIGNED, UNCERTAIN, OUT_OF_REACH, CONFLICT }

    static final class Result {
        final Status status;
        final boolean aligned, conflict;
        final double angleRadians, residualMetres, angleSpreadDegrees;
        final int agreeingEchoes, projectedEchoes;

        private Result(Status status, Score evidence, double spread) {
            this.status = status;
            aligned = status == Status.ALIGNED;
            conflict = status == Status.CONFLICT;
            angleRadians = aligned ? Math.toRadians(evidence.halfDegrees * .5) : 0;
            residualMetres = evidence == null ? Double.NaN : evidence.rms;
            angleSpreadDegrees = spread;
            agreeingEchoes = evidence == null ? 0 : evidence.matches;
            projectedEchoes = evidence == null ? 0 : evidence.projected;
        }
    }

    private WallRegistration() { }

    static final class OriginEcho {
        private long last;
        private double previous = Double.NaN;

        void clear() { last = 0; previous = Double.NaN; }

        // Yeapps code: Compare consecutive independent pings while the mic remains at the origin.
        double offer(long stamp, double expected, double trusted, double[] peaks) {
            if (stamp <= last || stamp - last < 240_000_000L && last != 0) return Double.NaN;
            double range = trusted;
            if (!(Math.abs(range - expected) <= .12)) {
                range = Double.NaN;
                double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
                if (peaks != null) for (double p : peaks) {
                    if (!(Math.abs(p - expected) <= .12)) continue;
                    low = Math.min(low, p);
                    high = Math.max(high, p);
                    if (!Double.isFinite(range) || Math.abs(p - expected) < Math.abs(range - expected)) range = p;
                }
                if (high - low > .06) range = Double.NaN;
            }
            boolean repeat = stamp - last <= 1_600_000_000L && Math.abs(range - previous) <= .06;
            previous = range;
            last = stamp;
            return repeat ? range : Double.NaN;
        }
    }

    static Result fit(double[] pathX, double[] pathY, double[] echoX, double[] echoY,
                      double[] ranges, double[] wall) {
        if (!validPath(pathX, pathY) || wall == null || wall.length != 4) return new Result(Status.UNCERTAIN, null, Double.NaN);
        Segment segment = new Segment(wall);
        if (!Double.isFinite(segment.length) || segment.length < .05) return new Result(Status.UNCERTAIN, null, Double.NaN);
        boolean crossesAtZero = crosses(pathX, pathY, segment, 0);
        Status fallback = crossesAtZero ? Status.CONFLICT : Status.UNCERTAIN;
        if (!validEchoes(echoX, echoY, ranges)) return new Result(fallback, null, Double.NaN);
        if (ranges.length > 0 && !canReach(segment, echoX, echoY, ranges)) {
            return new Result(crossesAtZero ? Status.CONFLICT : Status.OUT_OF_REACH, null, Double.NaN);
        }

        EchoEvidence evidence = new EchoEvidence(echoX, echoY, ranges);
        Score[] scores = new Score[2 * MAX_HALF_DEGREES + 1];
        Score best = null, diagnostic = null;
        for (int i = -MAX_HALF_DEGREES; i <= MAX_HALF_DEGREES; i++) {
            Score score = evidence.score(segment, i);
            scores[i + MAX_HALF_DEGREES] = score;
            if (better(score, diagnostic)) diagnostic = score;
            if (score.supported() && score.lever >= MIN_LEVER_METRES && better(score, best)) best = score;
        }
        if (best == null) return new Result(fallback, diagnostic, Double.NaN);

        int first = best.halfDegrees, last = first;
        for (Score candidate : scores) {
            if (candidate.supported() && candidate.matches >= best.matches - 1
                    && candidate.rms <= best.rms + RMS_TIE_TOLERANCE) {
                first = Math.min(first, candidate.halfDegrees);
                last = Math.max(last, candidate.halfDegrees);
            }
        }
        double spread = (last - first) * .5;
        if (spread > MAX_ANGLE_SPREAD_DEGREES || first == -MAX_HALF_DEGREES || last == MAX_HALF_DEGREES) {
            return new Result(fallback, best, spread);
        }
        if (crosses(pathX, pathY, segment, best.halfDegrees)) return new Result(Status.CONFLICT, best, spread);
        for (Score candidate : scores) {
            if (candidate.halfDegrees < first || candidate.halfDegrees > last) continue;
            if (crosses(pathX, pathY, segment, candidate.halfDegrees)) return new Result(fallback, best, spread);
        }
        return new Result(Status.ALIGNED, best, spread);
    }

    private static final class Segment {
        final double x, y, length, tx, ty;

        Segment(double[] wall) {
            x = wall[0];
            y = wall[1];
            double dx = wall[2] - x, dy = wall[3] - y;
            length = Math.hypot(dx, dy);
            tx = dx / length;
            ty = dy / length;
        }

        double along(double x, double y) { return tx * (x - this.x) + ty * (y - this.y); }
        double signedDistance(double x, double y) { return tx * (y - this.y) - ty * (x - this.x); }
        boolean includes(double along) { return along >= -EPSILON && along <= length + EPSILON; }
    }

    // Yeapps code: Rotating the walk about its starting mark preserves each microphone's radius.
    private static boolean canReach(Segment wall, double[] x, double[] y, double[] ranges) {
        double along = Math.max(0, Math.min(wall.length, wall.along(0, 0)));
        double inner = Math.hypot(wall.x + along * wall.tx, wall.y + along * wall.ty);
        double outer = Math.max(Math.hypot(wall.x, wall.y),
                Math.hypot(wall.x + wall.length * wall.tx, wall.y + wall.length * wall.ty));
        for (int i = 0; i < ranges.length; i++) {
            double radius = Math.hypot(x[i], y[i]);
            if (Math.abs(radius - ranges[i]) <= outer + MAX_RANGE_ERROR
                    && radius + ranges[i] >= inner - MAX_RANGE_ERROR) return true;
        }
        return false;
    }

    private static final class EchoEvidence {
        private final double[] x, y, ranges, errors, levers;
        private final int[] group, bestAt, accepted;

        EchoEvidence(double[] x, double[] y, double[] ranges) {
            this.x = x;
            this.y = y;
            this.ranges = ranges;
            group = new int[ranges.length];
            int[] representatives = new int[ranges.length];
            int groups = 0;
            for (int i = 0; i < ranges.length; i++) {
                int found = 0;
                for (; found < groups; found++) {
                    int at = representatives[found];
                    if (Math.hypot(x[i] - x[at], y[i] - y[at]) < POSE_SEPARATION) break;
                }
                if (found == groups) representatives[groups++] = i;
                group[i] = found;
            }
            errors = new double[groups];
            levers = new double[groups];
            bestAt = new int[groups];
            accepted = new int[groups];
        }

        Score score(Segment wall, int halfDegrees) {
            Arrays.fill(errors, Double.POSITIVE_INFINITY);
            double angle = Math.toRadians(halfDegrees * .5), c = Math.cos(angle), s = Math.sin(angle);
            for (int i = 0; i < ranges.length; i++) {
                double px = c * x[i] - s * y[i], py = s * x[i] + c * y[i];
                if (!wall.includes(wall.along(px, py))) continue;
                double error = Math.abs(ranges[i] - Math.abs(wall.signedDistance(px, py)));
                int g = group[i];
                if (error < errors[g]) {
                    errors[g] = error;
                    levers[g] = wall.tx * px + wall.ty * py;
                    bestAt[g] = i;
                }
            }
            int projected = 0, matches = 0;
            double squared = 0, leverage = 0;
            for (int i = 0; i < errors.length; i++) {
                if (Double.isFinite(errors[i])) projected++;
                if (errors[i] > MAX_RANGE_ERROR) continue;
                int at = bestAt[i];
                boolean distinct = true;
                for (int j = 0; j < matches; j++) {
                    int other = accepted[j];
                    double dx = x[at] - x[other], dy = y[at] - y[other];
                    if (dx * dx + dy * dy < POSE_SEPARATION * POSE_SEPARATION) { distinct = false; break; }
                }
                if (!distinct) continue;
                accepted[matches] = at;
                matches++;
                squared += errors[i] * errors[i];
                leverage += levers[i] * levers[i];
            }
            return new Score(halfDegrees, matches, projected, Math.sqrt(squared / matches), Math.sqrt(leverage / matches));
        }
    }

    private static final class Score {
        final int halfDegrees, matches, projected;
        final double rms, lever;

        Score(int halfDegrees, int matches, int projected, double rms, double lever) {
            this.halfDegrees = halfDegrees;
            this.matches = matches;
            this.projected = projected;
            this.rms = rms;
            this.lever = lever;
        }

        boolean supported() { return matches >= 2 && 3 * matches >= 2 * projected && rms <= MAX_RMS_ERROR; }
    }

    private static boolean better(Score a, Score b) {
        return a.matches > 0 && (b == null || a.matches > b.matches || a.matches == b.matches
                && (a.rms < b.rms || a.rms == b.rms && Math.abs(a.halfDegrees) < Math.abs(b.halfDegrees)));
    }

    private static boolean crosses(double[] x, double[] y, Segment wall, int halfDegrees) {
        double angle = Math.toRadians(halfDegrees * .5), c = Math.cos(angle), s = Math.sin(angle);
        double previousAlong = 0, previousSide = 0;
        for (int i = 0; i < x.length; i++) {
            double px = c * x[i] - s * y[i], py = s * x[i] + c * y[i];
            double along = wall.along(px, py), side = wall.signedDistance(px, py);
            if (Math.abs(side) <= EPSILON && wall.includes(along)) return true;
            if (i > 0) {
                if (previousSide * side < 0) {
                    double crossed = previousAlong + (along - previousAlong) * previousSide / (previousSide - side);
                    if (wall.includes(crossed)) return true;
                } else if (Math.abs(previousSide) <= EPSILON && Math.abs(side) <= EPSILON
                        && Math.min(previousAlong, along) <= wall.length && Math.max(previousAlong, along) >= 0) return true;
            }
            previousAlong = along;
            previousSide = side;
        }
        return false;
    }

    private static boolean validPath(double[] x, double[] y) {
        return validCoordinates(x, y) && x.length > 0 && Math.hypot(x[0], y[0]) <= ORIGIN_TOLERANCE;
    }

    private static boolean validCoordinates(double[] x, double[] y) {
        if (x == null || y == null || x.length != y.length) return false;
        for (int i = 0; i < x.length; i++) {
            if (!Double.isFinite(x[i]) || !Double.isFinite(y[i])) return false;
        }
        return true;
    }

    private static boolean validEchoes(double[] x, double[] y, double[] ranges) {
        if (!validCoordinates(x, y) || ranges == null || ranges.length != x.length) return false;
        for (double range : ranges) {
            if (!(range >= .45 && range <= 5)) return false;
        }
        return true;
    }
}
