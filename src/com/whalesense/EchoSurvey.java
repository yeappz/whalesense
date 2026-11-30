// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class EchoSurvey {
    private static final double MIN_RANGE = .45;
    private static final double MAX_RANGE = 5.0;
    private static final double RETURN_TOLERANCE = .12;
    private static final double MAX_RMS_ERROR = .055;
    private static final double MAX_SAMPLE_ERROR = .10;
    private static final double WALK_POSITION_SPACING = .20;
    private static final double WALK_SAMPLE_ERROR = .16;
    private static final double WALK_RMS_ERROR = .085;
    private static final double MAX_WALL_SAMPLE_GAP = .95;
    private static final int WALK_ANGLES = 180;
    private static final int[] WALL_WINDOWS = {5, 6, 8, 12, 18, 26, 36};

    static final class Fit {
        final double x1, y1, x2, y2;
        final double normalX, normalY, offsetMetres, residualMetres;

        private Fit(double x1, double y1, double x2, double y2, double normalX, double normalY,
                    double offsetMetres, double residualMetres) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.normalX = normalX;
            this.normalY = normalY;
            this.offsetMetres = offsetMetres;
            this.residualMetres = residualMetres;
        }
    }

    private EchoSurvey() { }

    // Yeapps code: Distances must describe the same reflector, with a return to the first measurement position.
    static Fit fit(double[] x, double[] y, double[] ranges) {
        int count = ranges.length;
        if (count < 5 || count != x.length || count != y.length) return null;
        int distinct = 0;
        for (int i = 0; i < count; i++) {
            if (!valid(x[i], y[i], ranges[i])) return null;
            boolean newPosition = true;
            for (int j = 0; j < i; j++) {
                if (Math.hypot(x[i] - x[j], y[i] - y[j]) < .025) { newPosition = false; break; }
            }
            if (newPosition) distinct++;
        }
        int last = count - 1;
        if (distinct < 4 || Math.hypot(x[last] - x[0], y[last] - y[0]) > .035
                || Math.abs(ranges[last] - ranges[0]) > RETURN_TOLERANCE) return null;
        return fitSamples(x, y, ranges, count, .15, MAX_RMS_ERROR, MAX_SAMPLE_ERROR, 0);
    }

    static Fit fitWalking(double[] x, double[] y, double[] ranges) {
        int size = ranges.length;
        if (size < 5 || size != x.length || size != y.length) return null;
        double[] wx = new double[size], wy = new double[size], wr = new double[size];
        boolean[] disagrees = new boolean[size];
        int distinct = 0;
        for (int i = 0; i < size; i++) {
            if (!valid(x[i], y[i], ranges[i])) return null;
            int match = -1;
            for (int j = 0; j < distinct; j++) {
                if (Math.hypot(x[i] - wx[j], y[i] - wy[j]) < WALK_POSITION_SPACING) { match = j; break; }
            }
            if (match >= 0) {
                double separation = Math.hypot(x[i] - wx[match], y[i] - wy[match]);
                if (Math.abs(ranges[i] - wr[match]) > WALK_SAMPLE_ERROR + separation) disagrees[match] = true;
            } else {
                wx[distinct] = x[i];
                wy[distinct] = y[i];
                wr[distinct++] = ranges[i];
            }
        }
        int required = Math.max(5, distinct - distinct / 5);
        if (distinct < required) return null;

        // Yeapps code: Each trial uses the median wall offset and must explain at least 80% of independent positions.
        double[] offsets = new double[distinct], errorByAngle = new double[WALK_ANGLES];
        Arrays.fill(errorByAngle, Double.POSITIVE_INFINITY);
        int bestAngle = -1, bestCount = 0;
        double bestError = Double.POSITIVE_INFINITY, bestOffset = 0;
        for (int i = 0; i < WALK_ANGLES; i++) {
            double angle = walkingAngle(i), nx = Math.cos(angle), ny = Math.sin(angle);
            int count = 0;
            for (int j = 0; j < distinct; j++) {
                if (!disagrees[j]) offsets[count++] = wr[j] + nx * wx[j] + ny * wy[j];
            }
            if (count < required) return null;
            Arrays.sort(offsets, 0, count);
            double offset = .5 * (offsets[(count - 1) / 2] + offsets[count / 2]);
            double error = 0;
            int inliers = 0;
            for (int j = 0; j < count; j++) {
                double deviation = offsets[j] - offset;
                if (Math.abs(deviation) <= WALK_SAMPLE_ERROR) {
                    error += deviation * deviation;
                    inliers++;
                }
            }
            if (inliers < required) continue;
            double rms = Math.sqrt(error / inliers);
            errorByAngle[i] = rms;
            if (inliers > bestCount || (inliers == bestCount && rms < bestError)) {
                bestAngle = i;
                bestCount = inliers;
                bestError = rms;
                bestOffset = offset;
            }
        }
        if (bestAngle < 0 || bestError > WALK_RMS_ERROR) return null;
        for (int i = 0; i < WALK_ANGLES; i++) {
            int steps = Math.abs(i - bestAngle);
            if (Math.min(steps, WALK_ANGLES - steps) >= 15 && errorByAngle[i] <= bestError + .025) return null;
        }

        double angle = walkingAngle(bestAngle), nx = Math.cos(angle), ny = Math.sin(angle);
        int count = 0;
        for (int i = 0; i < distinct; i++) {
            if (disagrees[i] || Math.abs(wr[i] + nx * wx[i] + ny * wy[i] - bestOffset) > WALK_SAMPLE_ERROR) continue;
            wx[count] = wx[i];
            wy[count] = wy[i];
            wr[count++] = wr[i];
        }
        return fitSamples(wx, wy, wr, count, .24, WALK_RMS_ERROR, WALK_SAMPLE_ERROR, .55);
    }

    // Yeapps code: Placed echoes are ordered by the walk. Each observation can support only one local segment.
    static double[][] fitWalkingWalls(double[] x, double[] y, double[] ranges) {
        int size = ranges.length;
        if (size < 5 || size != x.length || size != y.length) return new double[0][];
        for (int i = 0; i < size; i++) {
            if (!valid(x[i], y[i], ranges[i])) return new double[0][];
        }
        double[] score = new double[size + 1];
        int[] next = new int[size];
        WallEvidence[] chosen = new WallEvidence[size];
        for (int first = size - 1; first >= 0; first--) {
            next[first] = first + 1;
            score[first] = score[first + 1];
            for (int length : WALL_WINDOWS) {
                int end = first + length;
                if (end > size) break;
                if (length < 6) continue;
                if (!hasWidth(x, y, first, end)) continue;
                Fit fit = fitWalking(Arrays.copyOfRange(x, first, end - 1), Arrays.copyOfRange(y, first, end - 1),
                        Arrays.copyOfRange(ranges, first, end - 1));
                if (fit == null || !supports(fit, x[end - 1], y[end - 1], ranges[end - 1])) continue;
                boolean independent = true;
                for (int j = first; j < end - 1; j++) {
                    if (Math.hypot(x[j] - x[end - 1], y[j] - y[end - 1]) < WALK_POSITION_SPACING) independent = false;
                }
                if (!independent) continue;
                int[] readings = supportedBy(fit, x, y, ranges, first, end);
                if (!connectedSpan(fit, readings, x, y)) continue;
                double value = score[end] + readings.length - 2.5 - fit.residualMetres / WALK_RMS_ERROR;
                if (value > score[first]) {
                    score[first] = value;
                    chosen[first] = new WallEvidence(extend(fit, readings, x, y), readings);
                    next[first] = end;
                }
            }
        }
        List<WallEvidence> walls = new ArrayList<>();
        for (int first = 0; first < size; first = next[first]) {
            WallEvidence wall = chosen[first];
            if (wall == null) continue;
            for (int i = walls.size() - 1; i >= 0; i--) {
                WallEvidence merged = merge(walls.get(i), wall, x, y, ranges);
                if (merged != null) {
                    walls.remove(i);
                    wall = merged;
                }
            }
            walls.add(wall);
        }
        double[][] segments = new double[walls.size()][];
        for (int i = 0; i < segments.length; i++) segments[i] = endpoints(walls.get(i).fit);
        return segments;
    }

    // Yeapps code: Extend the verified plane only across observed perpendicular footpoints.
    private static Fit extend(Fit fit, int[] readings, double[] x, double[] y) {
        double tx = -fit.normalY, ty = fit.normalX;
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int i : readings) {
            double along = tx * x[i] + ty * y[i];
            low = Math.min(low, along);
            high = Math.max(high, along);
        }
        double ox = fit.normalX * fit.offsetMetres, oy = fit.normalY * fit.offsetMetres;
        return new Fit(ox + tx * low, oy + ty * low, ox + tx * high, oy + ty * high,
                fit.normalX, fit.normalY, fit.offsetMetres, fit.residualMetres);
    }

    private static final class WallEvidence {
        final Fit fit;
        final int[] readings;

        WallEvidence(Fit fit, int[] readings) {
            this.fit = fit;
            this.readings = readings;
        }
    }

    private static boolean hasWidth(double[] x, double[] y, int first, int end) {
        double meanX = 0, meanY = 0;
        int count = end - first;
        for (int i = first; i < end; i++) {
            meanX += (x[i] - x[first]) / count;
            meanY += (y[i] - y[first]) / count;
        }
        double xx = 0, yy = 0, xy = 0;
        for (int i = first; i < end; i++) {
            double dx = x[i] - x[first] - meanX, dy = y[i] - y[first] - meanY;
            xx += dx * dx;
            yy += dy * dy;
            xy += dx * dy;
        }
        double minor = .5 * (xx + yy - Math.hypot(xx - yy, 2 * xy));
        return minor >= .16 * .16 * count;
    }

    private static int[] supportedBy(Fit fit, double[] x, double[] y, double[] ranges, int first, int end) {
        int[] selected = new int[end - first];
        int count = 0;
        for (int i = first; i < end; i++) {
            if (!supports(fit, x[i], y[i], ranges[i])) continue;
            boolean distinct = true;
            for (int j = 0; j < count; j++) {
                int at = selected[j];
                if (Math.hypot(x[i] - x[at], y[i] - y[at]) < WALK_POSITION_SPACING) { distinct = false; break; }
            }
            if (distinct) selected[count++] = i;
        }
        return Arrays.copyOf(selected, count);
    }

    private static boolean supports(Fit fit, double x, double y, double range) {
        return Math.abs(range + fit.normalX * x + fit.normalY * y - fit.offsetMetres) <= WALK_SAMPLE_ERROR;
    }

    private static boolean connectedSpan(Fit fit, int[] readings, double[] x, double[] y) {
        if (readings.length < 5) return false;
        double[] along = new double[readings.length];
        for (int i = 0; i < readings.length; i++) {
            int index = readings[i];
            along[i] = -fit.normalY * x[index] + fit.normalX * y[index];
        }
        Arrays.sort(along);
        for (int i = 1; i < along.length; i++) {
            if (along[i] - along[i - 1] > MAX_WALL_SAMPLE_GAP) return false;
        }
        return true;
    }

    private static WallEvidence merge(WallEvidence a, WallEvidence b, double[] x, double[] y, double[] ranges) {
        Fit first = a.fit, second = b.fit;
        if (first.normalX * second.normalX + first.normalY * second.normalY < .985) return null;
        if (Math.abs(first.normalX * second.x1 + first.normalY * second.y1 - first.offsetMetres) > .13
                || Math.abs(first.normalX * second.x2 + first.normalY * second.y2 - first.offsetMetres) > .13) return null;
        double tx = -first.normalY, ty = first.normalX;
        double aStart = tx * first.x1 + ty * first.y1, aEnd = tx * first.x2 + ty * first.y2;
        double bStart = tx * second.x1 + ty * second.y1, bEnd = tx * second.x2 + ty * second.y2;
        if (Math.min(aEnd, bEnd) - Math.max(aStart, bStart) < .05) return null;

        int[] readings = Arrays.copyOf(a.readings, a.readings.length + b.readings.length);
        System.arraycopy(b.readings, 0, readings, a.readings.length, b.readings.length);
        Arrays.sort(readings);
        double[] px = new double[readings.length], py = new double[readings.length], pr = new double[readings.length];
        for (int i = 0; i < readings.length; i++) {
            int index = readings[i];
            px[i] = x[index];
            py[i] = y[index];
            pr[i] = ranges[index];
        }
        Fit fit = fitWalking(px, py, pr);
        if (fit == null || !connectedSpan(fit, readings, x, y)) return null;
        for (int i = 0; i < readings.length; i++) {
            if (!supports(fit, px[i], py[i], pr[i])) return null;
        }
        return new WallEvidence(fit, readings);
    }

    private static double[] endpoints(Fit fit) {
        return new double[]{fit.x1, fit.y1, fit.x2, fit.y2};
    }

    private static double walkingAngle(int index) {
        return index * (2 * Math.PI / WALK_ANGLES);
    }

    private static boolean valid(double x, double y, double range) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(range) && range >= MIN_RANGE && range <= MAX_RANGE;
    }

    private static Fit fitSamples(double[] x, double[] y, double[] ranges, int count, double minorSpread,
                                  double rmsLimit, double sampleLimit, double tangentSpan) {
        double meanX = 0, meanY = 0, meanRange = 0;
        for (int i = 0; i < count; i++) {
            meanX += x[i];
            meanY += y[i];
            meanRange += ranges[i];
        }
        meanX /= count;
        meanY /= count;
        meanRange /= count;

        double xx = 0, yy = 0, xy = 0, xr = 0, yr = 0, rr = 0;
        for (int i = 0; i < count; i++) {
            double px = x[i] - meanX, py = y[i] - meanY, range = ranges[i] - meanRange;
            xx += px * px;
            yy += py * py;
            xy += px * py;
            xr += px * range;
            yr += py * range;
            rr += range * range;
        }
        double minor = .5 * (xx + yy - Math.hypot(xx - yy, 2 * xy));
        if (!(minor >= minorSpread * minorSpread * count)) return null;
        double determinant = xx * yy - xy * xy;
        double gradientX = (yy * xr - xy * yr) / determinant;
        double gradientY = (xx * yr - xy * xr) / determinant;
        double gradient = Math.hypot(gradientX, gradientY);
        if (!(gradient >= .80 && gradient <= 1.20)) return null;

        double bestAngle = 0, bestError = Double.POSITIVE_INFINITY;
        for (int degree = -180; degree < 180; degree++) {
            double angle = Math.toRadians(degree);
            double error = squaredError(angle, xx, yy, xy, xr, yr, rr);
            if (error < bestError) { bestError = error; bestAngle = angle; }
        }
        double low = bestAngle - Math.toRadians(1), high = bestAngle + Math.toRadians(1);
        for (int i = 0; i < 12; i++) {
            double a = low + (high - low) / 3, b = high - (high - low) / 3;
            if (squaredError(a, xx, yy, xy, xr, yr, rr) <= squaredError(b, xx, yy, xy, xr, yr, rr)) high = b;
            else low = a;
        }
        double angle = .5 * (low + high), nx = Math.cos(angle), ny = Math.sin(angle);
        double offset = meanRange + nx * meanX + ny * meanY;
        double residual = Math.sqrt(Math.max(0, squaredError(angle, xx, yy, xy, xr, yr, rr) / count));
        if (residual > rmsLimit) return null;

        double tx = -ny, ty = nx;
        double first = Double.POSITIVE_INFINITY, end = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            if (Math.abs(ranges[i] - (offset - nx * x[i] - ny * y[i])) > sampleLimit) return null;
            double along = tx * x[i] + ty * y[i];
            first = Math.min(first, along);
            end = Math.max(end, along);
        }
        if (end - first < tangentSpan) return null;
        return new Fit(nx * offset + first * tx, ny * offset + first * ty,
                nx * offset + end * tx, ny * offset + end * ty, nx, ny, offset, residual);
    }

    private static double squaredError(double angle, double xx, double yy, double xy, double xr, double yr, double rr) {
        double nx = Math.cos(angle), ny = Math.sin(angle);
        return rr + nx * nx * xx + ny * ny * yy + 2 * (nx * ny * xy + nx * xr + ny * yr);
    }
}
