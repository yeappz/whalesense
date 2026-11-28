// Yeapps code
package com.whalesense;

public final class WalkTraceCheck {
    public static void main(String[] args) {
        interpolateAndTurn();
        stationaryEvidence();
        missingPose();
        shortLegWithHeading();
        repeatableMapping();
        System.out.println("PASS walking echo freshness, independent evidence, short legs, turns, and unique mapping ranges");
    }

    private static void interpolateAndTurn() {
        WalkTrace walk = new WalkTrace(0);
        check(!walk.echo(1.23, ms(300), ms(1100)), "echo waits for the first confirmed steps");
        check(walk.step(0, .60, ms(600)) && walk.echoCount() == 0, "one step cannot establish a steady leg");
        check(walk.step(0, 1.20, ms(1200)) && walk.echoCount() == 1,
                "the second actual timestamp resolves an already-delivered echo");
        at(walk.soundings(8), 0, 0, .30, 1.23, 300);
        check(walk.echo(1.12, ms(950), ms(1500)), "late delivery before latest step uses the older leg");
        at(walk.soundings(8), 1, 0, .95, 1.12, 950);
        check(!walk.echo(1.12, ms(950), ms(1510)) && walk.echoCount() == 2, "duplicate return cannot become another sample");
        int geometry = walk.soundingRevision();
        check(walk.echo(1.16, ms(1010), ms(1550)) && walk.soundingRevision() == geometry && walk.echoCount() == 2,
                "nearby agreeing capture refreshes the arrow without changing fit evidence");
        check(Math.abs(walk.latest().y - 1.01) < 1e-9 && walk.latest().time == ms(1010),
                "refresh uses the newer interpolated position, not the original fit point");
        at(walk.soundings(8), 1, 0, .95, 1.12, 950);
        check(!walk.echo(1.17, ms(1100), ms(1550)), "near the trailing corner waits for the following heading");
        check(walk.step(.60, 1.20, ms(1800)) && walk.echoCount() == 2, "reject placement immediately before a sharp turn");
        check(!walk.echo(.98, ms(1270), ms(1920)), "near the leading corner waits for the following heading");
        check(walk.step(1.20, 1.20, ms(2400)) && walk.echoCount() == 2, "reject placement immediately after a sharp turn");
        check(walk.echo(.92, ms(1500), ms(2400)), "center of a steady leg farther from a turn can be placed");
        at(walk.soundings(8), 2, .30, 1.20, .92, 1500);
        check(walk.step(.60, 1.20, ms(3000)) && walk.step(0, 1.20, ms(3600)), "return along the same leg");
        geometry = walk.soundingRevision();
        check(walk.echo(.99, ms(3300), ms(3600)) && walk.echoCount() == 3 && walk.soundingRevision() == geometry,
                "revisiting an agreeing position refreshes live only");
        check(walk.points() == 7 && walk.x().length == 7 && walk.echoes().length == 7
                && Double.isNaN(walk.echoes()[1]), "interpolated samples do not falsify the path anchors");
    }

    private static void stationaryEvidence() {
        WalkTrace walk = new WalkTrace(0);
        poses(walk, 0, 1000, true, true);
        check(!walk.echo(1.05, ms(600), ms(1000)), "wait past expected next-footfall window");
        poses(walk, 1100, 1500, true, true);
        check(walk.settle(ms(1500)), "settle flushes a sounding with proven stillness at its timestamp");
        at(walk.soundings(8), 0, 0, 0, 1.05, 600);
        int revision = walk.soundingRevision();
        check(walk.echo(1.10, ms(900), ms(1500)) && walk.echoCount() == 1 && walk.soundingRevision() == revision,
                "stationary return refreshes only the live sample");
        WalkTrace.Sounding latest = walk.latest();
        check(latest.time == ms(900) && latest.x == 0 && latest.y == 0 && latest.range == 1.10 && !latest.mapping,
                "latest is the actual capture timestamp and measured range");
        check(!walk.echo(1.10, ms(900), ms(1510)) && walk.soundingRevision() == revision,
                "stationary duplicate cannot refine range twice");
        poses(walk, 1600, 3500, true, true);
        check(walk.echo(1.10, ms(3000), ms(3350)) && walk.latest().time == ms(3000),
                "live arrow can refresh after the original sample's two-second expiry");
        check(!walk.echo(1.10, ms(2500), ms(3400)) && !walk.echo(1.35, ms(3200), ms(3450))
                && walk.latest().time == ms(3000), "out-of-order and contradictory returns cannot update the arrow");
        check(walk.soundingRevision() == revision && walk.echoCount() == 1 && walk.echoes()[0] == 1.05,
                "fixed-pose refresh preserves the original geometry and range");
        at(walk.soundings(8), 0, 0, 0, 1.05, 600);

        WalkTrace unobserved = new WalkTrace(0);
        check(!unobserved.echo(1, ms(650), ms(1450)) && !unobserved.settle(ms(3800)),
                "absence of steps alone cannot prove a stationary origin");
        WalkTrace handled = new WalkTrace(0);
        poses(handled, 0, 200, true, true);
        poses(handled, 300, 500, true, false);
        poses(handled, 600, 1500, true, true);
        check(!handled.echo(1, ms(1000), ms(1500)) && handled.echoCount() == 0,
                "standing still after untracked movement cannot claim the old origin");
    }

    private static void missingPose() {
        WalkTrace walk = new WalkTrace(0);
        poses(walk, 0, 700, true, false);
        poses(walk, 800, 900, false, false);
        poses(walk, 1000, 1300, true, false);
        check(walk.step(0, .60, ms(600)) && walk.step(0, 1.20, ms(1200)), "known path steps");
        check(!walk.echo(.91, ms(950), ms(1600)) && walk.echoCount() == 0,
                "no interpolation across an interval with missing heading");
        check(!walk.echo(.9, ms(350), ms(2200)) && walk.echoCount() == 0,
                "stale delivery cannot attach to old anchors");
    }

    private static void shortLegWithHeading() {
        WalkTrace walk = new WalkTrace(0);
        for (int time = 0; time <= 700; time += 100) walk.pose(ms(time), 1.0, false);
        check(walk.step(0, .60, ms(600)) && walk.echo(1.13, ms(300), ms(750)),
                "one bracket's central capture can use measured stable heading");
        at(walk.soundings(8), 0, 0, .30, 1.13, 300);
        WalkTrace turned = new WalkTrace(0);
        for (int time = 0; time <= 700; time += 100) turned.pose(ms(time), time < 300 ? 0.0 : 90.0, false);
        check(turned.step(0, .60, ms(600)) && !turned.echo(1.13, ms(300), ms(750)) && turned.latest() == null,
                "the short leg cannot invent steady compass direction");
    }

    private static void repeatableMapping() {
        WalkTrace unique = candidateWalk(new double[]{2.25, 4.9}, new double[]{1.90, 4.25},
                new double[]{1.50, 2.8});
        WalkTrace.Soundings points = unique.soundings(8);
        check(points.ranges.length == 3 && points.mapping[0] && points.mapping[1] && points.mapping[2],
                "unique repeatable chain backfills three actual capture positions");
        at(points, 0, 0, .30, 2.25, 300);
        at(points, 1, 0, .90, 1.90, 900);
        at(points, 2, 0, 1.50, 1.50, 1500);
        WalkTrace.Sounding latest = unique.latest();
        check(latest.time == ms(1500) && latest.range == 1.50 && latest.mapping, "newest confirmed mapping sample");
        check(unique.echo(1.87, ms(940), ms(1970)) && unique.echoCount() == 3
                && !unique.soundings(8).mapping[1], "verified capture supersedes mapping evidence in the same bracket only");
        at(unique.soundings(8), 1, 0, .90, 1.90, 900);
        check(unique.latest().time == ms(1500), "a delayed reinforcing observation does not rewind the arrow");

        WalkTrace ambiguous = candidateWalk(new double[]{2.25, 4.3}, new double[]{1.90, 4.1}, new double[]{1.50, 3.9});
        check(ambiguous.echoCount() == 0, "two plausible reflection chains remain ambiguous");
        WalkTrace disjoint = candidateWalk(new double[]{1.00}, new double[]{2.20}, new double[]{1.10});
        check(disjoint.echoCount() == 0, "range changes exceeding pose displacement remain unconfirmed");

        WalkTrace sameStation = new WalkTrace(0);
        poses(sameStation, 0, 1600, true, true);
        check(!sameStation.mappingEcho(new double[]{1.12}, ms(500), ms(1400))
                && !sameStation.mappingEcho(new double[]{1.12}, ms(500), ms(1450))
                && !sameStation.mappingEcho(new double[]{1.13}, ms(900), ms(1500)), "duplicate burst is insufficient");
        check(sameStation.mappingEcho(new double[]{1.14}, ms(1300), ms(1550)) && sameStation.echoCount() == 1
                && sameStation.latest().time == ms(1300), "repeated stationary echoes yield one independent sample");
        at(sameStation.soundings(8), 0, 0, 0, 1.12, 500);
    }

    private static WalkTrace candidateWalk(double[] first, double[] second, double[] third) {
        WalkTrace walk = new WalkTrace(0);
        check(walk.step(0, .60, ms(600)) && !walk.mappingEcho(first, ms(300), ms(940)), "first candidate waits");
        check(walk.step(0, 1.20, ms(1200)) && !walk.mappingEcho(second, ms(900), ms(1360)), "two candidates insufficient");
        check(walk.step(0, 1.80, ms(1800)), "third real pose");
        walk.mappingEcho(third, ms(1500), ms(1960));
        return walk;
    }

    private static void poses(WalkTrace walk, long start, long end, boolean known, boolean still) {
        for (long time = start; time <= end; time += 100) walk.pose(ms(time), known, still);
    }

    private static void at(WalkTrace.Soundings points, int index, double x, double y, double range, long time) {
        check(points.x.length > index && Math.abs(points.x[index] - x) < 1e-9
                && Math.abs(points.y[index] - y) < 1e-9 && Math.abs(points.ranges[index] - range) < 1e-9
                && points.times[index] == ms(time), "sounding uses actual capture time and interpolated position");
    }

    private static long ms(long value) { return value * 1_000_000L; }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
