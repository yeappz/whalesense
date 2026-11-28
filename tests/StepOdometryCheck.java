// Yeapps code
package com.whalesense;

public final class StepOdometryCheck {
    public static void main(String[] args) {
        followsHeadingAndStride();
        rejectsUnconfirmedMotion();
        System.out.println("PASS walking path cadence, turns, sensor gaps, and handling rejection");
    }

    private static void followsHeadingAndStride() {
        StepOdometry walk = new StepOdometry(.65);
        samples(walk, 0, 400, 0, 200);
        at(walk, 0, 0, 0, "an isolated footfall stays pending");
        samples(walk, 420, 1000, 0, 760);
        at(walk, 0, 1.30, 2, "second plausible peak confirms the opening steps");
        samples(walk, 1020, 1600, 90, 1320);
        at(walk, .65, 1.30, 3, "clockwise turn moves right on the map");
        samples(walk, 1620, 3000, 180, 2800);
        at(walk, .65, 1.30, 3, "following a long pause a new peak requires confirmation");
        samples(walk, 3020, 3600, 180, 3360);
        at(walk, .65, 0, 5, "heading reversal follows the same stride");
        walk.reset();
        at(walk, 0, 0, 0, "reset clears the route and pending motion");
    }

    private static void rejectsUnconfirmedMotion() {
        StepOdometry walk = new StepOdometry(.72);
        for (long time = 0; time <= 1200; time += 20) {
            walk.offer(time * 1_000_000L, time == 240 || time == 800 ? 4 : 0, 0);
        }
        at(walk, 0, 0, 0, "isolated short handling impulses do not become walking");
        samples(walk, 1220, 1920, 0, 1460, 1700);
        at(walk, 0, 0, 0, "unreasonably short spacing cannot start a route");
        samples(walk, 1940, 2500, Double.NaN, 2220);
        at(walk, 0, 0, 0, "no heading means no estimated displacement");
        samples(walk, 2520, 2960, 0, 2740);
        at(walk, 0, 0, 0, "heading loss clears the first candidate");
        samples(walk, 3300, 3800, 0, 3480);
        at(walk, 0, 0, 0, "a gap in samples cannot bridge two candidates");
        samples(walk, 3820, 4380, -90, 4020);
        at(walk, -.72, .72, 2, "continuous samples confirm walking after recovery");
        if (walk.offer(4100 * 1_000_000L, 8, 45)) throw new AssertionError("stale sample changed the route");
    }

    private static void samples(StepOdometry walk, long start, long end, double heading, long... peaks) {
        for (long time = start; time <= end; time += 20) {
            double acceleration = 0;
            for (long peak : peaks) acceleration = Math.max(acceleration, 2.8 * (1 - Math.abs(time - peak) / 100.0));
            walk.offer(time * 1_000_000L, acceleration, heading);
        }
    }

    private static void at(StepOdometry walk, double x, double y, int steps, String description) {
        if (walk.steps() != steps || Math.abs(walk.x() - x) > 1e-9 || Math.abs(walk.y() - y) > 1e-9) {
            throw new AssertionError(description + ": " + walk.steps() + " steps at " + walk.x() + ", " + walk.y());
        }
    }
}
