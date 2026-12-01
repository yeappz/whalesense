// Yeapps code
package com.whalesense;

import java.util.ArrayDeque;
import java.util.Arrays;

final class EchoCorrection {
    private static final double MIN_RANGE = .45, MAX_RANGE = 5, GATE = .13;
    private static final long HOLD_NS = 1_500_000_000L;
    private final ArrayDeque<Forecast> history = new ArrayDeque<>();
    private Forecast current;
    private long lastReading, matchedAt;
    private double measured, matchedX, matchedY, returnX, returnY;

    private static final class Forecast {
        final double x, y, hitX, hitY, range;
        final double[] wall;
        final long time;

        Forecast(double x, double y, double hx, double hy, double[] wall, long time) {
            this.x = x;
            this.y = y;
            hitX = hx;
            hitY = hy;
            range = Math.hypot(hx - x, hy - y);
            this.wall = wall;
            this.time = time;
        }
    }

    void aim(double x, double y, double[][] walls, long time) {
        if (current != null && time < current.time) return;
        Forecast nearest = null;
        double second = Double.POSITIVE_INFINITY;
        for (double[] wall : walls) {
            double dx = wall[2] - wall[0], dy = wall[3] - wall[1];
            double t = ((x - wall[0]) * dx + (y - wall[1]) * dy) / (dx * dx + dy * dy);
            if (!(t >= -1e-9 && t <= 1 + 1e-9)) continue;
            Forecast f = new Forecast(x, y, wall[0] + t * dx, wall[1] + t * dy, wall, time);
            if (!(f.range >= MIN_RANGE && f.range <= MAX_RANGE)) continue;
            if (nearest == null || f.range < nearest.range) {
                if (nearest != null) second = nearest.range;
                nearest = f;
            } else second = Math.min(second, f.range);
        }
        if (nearest != null && second - nearest.range <= 2 * GATE) nearest = null;
        if (nearest == null) {
            current = null;
            history.clear();
            matchedAt = 0;
            return;
        }
        if (current != null && current.x == x && current.y == y && Arrays.equals(current.wall, nearest.wall)) return;
        current = nearest;
        history.addLast(nearest);
        if (history.size() > 16) history.removeFirst();
    }

    // Yeapps code: A placed return can arrive after its pose has left the display.
    boolean observe(double x, double y, double range, long stamp, double[][] walls) {
        if (stamp <= lastReading || !(range >= MIN_RANGE && range <= MAX_RANGE)) return false;
        lastReading = stamp;
        Forecast forecast = null;
        for (Forecast f : history) if (f.time < stamp) forecast = f;
        if (forecast == null || !(Math.hypot(x - forecast.x, y - forecast.y) <= .18)) return false;
        double[] hit = LiveWallMap.reflection(x, y, range, walls);
        if (hit == null) return false;
        for (int i = 0; i < walls.length; i++) {
            double[] w = walls[i];
            if (!Arrays.equals(w, forecast.wall)) continue;
            double dx = forecast.hitX - forecast.x, dy = forecast.hitY - forecast.y;
            double nx = dx / forecast.range, ny = dy / forecast.range;
            double expected = (forecast.hitX - x) * nx + (forecast.hitY - y) * ny;
            if (!(Math.abs(range - expected) <= GATE && Math.hypot(hit[0]-x-expected*nx, hit[1]-y-expected*ny) < .035)) return false;
            double shift = Math.max(-.03, Math.min(.03, .25 * (range - expected)));
            walls[i] = new double[]{w[0]+shift*nx, w[1]+shift*ny, w[2]+shift*nx, w[3]+shift*ny};
            measured = range;
            matchedAt = stamp;
            matchedX = hit[0];
            matchedY = hit[1];
            returnX = x + range * nx;
            returnY = y + range * ny;
            return true;
        }
        return false;
    }

    // Yeapps code: Origin, expected point and range, then optional matched range and point.
    double[] view(long now) {
        if (current == null) return new double[0];
        boolean fresh = matchedAt > 0 && now >= matchedAt && now - matchedAt <= HOLD_NS
                && Math.hypot(current.hitX - matchedX, current.hitY - matchedY) < .18;
        double[] prediction = {current.x, current.y, current.hitX, current.hitY, current.range};
        if (!fresh) return prediction;
        double[] result = Arrays.copyOf(prediction, 8);
        result[5] = measured;
        result[6] = returnX;
        result[7] = returnY;
        return result;
    }
}
