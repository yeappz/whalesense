// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.List;

final class LiveWallMap {
    private static final int MAX_WALLS = 32;
    private static final double MIN_LENGTH = .05;
    private static final double MIN_ALIGNMENT = .9925;
    private static final double MAX_PLANE_SHIFT = .10;
    private static final double MIN_OVERLAP = .025;
    private static final double RANGE_TOLERANCE = .13;
    private static final double SAME_HIT_TOLERANCE = .035;
    private static final double ENDPOINT_EPSILON = 1e-9;

    private LiveWallMap() { }

    static double[][] join(double[][] previous, double[][] fitted) {
        List<double[]> walls = new ArrayList<>();
        add(walls, previous);
        add(walls, fitted);
        return walls.toArray(new double[walls.size()][]);
    }

    private static void add(List<double[]> walls, double[][] segments) {
        if (segments == null) return;
        for (double[] segment : segments) {
            if (!valid(segment)) continue;
            double[] current = segment.clone();
            int insertion = walls.size();
            for (int i = 0; i < walls.size();) {
                double[] combined = merge(walls.get(i), current);
                if (combined == null) {
                    i++;
                } else {
                    current = combined;
                    insertion = Math.min(insertion, i);
                    walls.remove(i);
                    i = 0;
                }
            }
            walls.add(insertion, current);
            if (walls.size() > MAX_WALLS) {
                int shortest = walls.size() - 1;
                double shortestLength = length(walls.get(shortest));
                for (int i = shortest - 1; i >= 0; i--) {
                    double candidateLength = length(walls.get(i));
                    if (candidateLength < shortestLength) {
                        shortest = i;
                        shortestLength = candidateLength;
                    }
                }
                walls.remove(shortest);
            }
        }
    }

    private static double[] merge(double[] existing, double[] fresh) {
        double existingLength = length(existing), freshLength = length(fresh);
        double[] base = existing, other = fresh;
        double baseLength = existingLength, otherLength = freshLength;
        if (freshLength > existingLength + MAX_PLANE_SHIFT) {
            base = fresh;
            other = existing;
            baseLength = freshLength;
            otherLength = existingLength;
        }
        double ux = (base[2] - base[0]) / baseLength, uy = (base[3] - base[1]) / baseLength;
        double vx = (other[2] - other[0]) / otherLength, vy = (other[3] - other[1]) / otherLength;
        if (Math.abs(ux * vx + uy * vy) < MIN_ALIGNMENT) return null;
        double ax = other[0] - base[0], ay = other[1] - base[1];
        double bx = other[2] - base[0], by = other[3] - base[1];
        if (Math.max(Math.abs(ux * ay - uy * ax), Math.abs(ux * by - uy * bx)) > MAX_PLANE_SHIFT) return null;
        double a = ux * ax + uy * ay, b = ux * bx + uy * by;
        double first = Math.min(a, b), last = Math.max(a, b);
        if (Math.min(baseLength, last) - Math.max(0, first) < MIN_OVERLAP) return null;
        double start = Math.min(0, first), end = Math.max(baseLength, last);
        if (start == 0 && end == baseLength) return base;
        return new double[]{base[0] + start * ux, base[1] + start * uy, base[0] + end * ux, base[1] + end * uy};
    }

    static double[] reflection(double x, double y, double range, double[][] walls) {
        if (walls == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(range) || range <= 0) return null;
        double bestError = Double.POSITIVE_INFINITY, bestX = 0, bestY = 0;
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (double[] wall : walls) {
            if (!valid(wall)) continue;
            double length = length(wall);
            double ux = (wall[2] - wall[0]) / length, uy = (wall[3] - wall[1]) / length;
            double px = x - wall[0], py = y - wall[1];
            double along = ux * px + uy * py;
            if (along < -ENDPOINT_EPSILON || along > length + ENDPOINT_EPSILON) continue;
            along = Math.max(0, Math.min(length, along));
            double error = Math.abs(range - Math.abs(ux * py - uy * px));
            if (!(error <= RANGE_TOLERANCE)) continue;
            double hitX = wall[0] + along * ux, hitY = wall[1] + along * uy;
            minX = Math.min(minX, hitX);
            minY = Math.min(minY, hitY);
            maxX = Math.max(maxX, hitX);
            maxY = Math.max(maxY, hitY);
            if (Math.hypot(maxX - minX, maxY - minY) > SAME_HIT_TOLERANCE) return null;
            if (error < bestError) {
                bestError = error;
                bestX = hitX;
                bestY = hitY;
            }
        }
        return Double.isFinite(bestError) ? new double[]{bestX, bestY} : null;
    }

    private static boolean valid(double[] wall) {
        if (wall == null || wall.length != 4) return false;
        double length = length(wall);
        return Double.isFinite(length) && length >= MIN_LENGTH;
    }

    private static double length(double[] wall) {
        return Math.hypot(wall[2] - wall[0], wall[3] - wall[1]);
    }
}
