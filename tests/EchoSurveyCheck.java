// Yeapps code
package com.whalesense;

import java.util.Arrays;

public final class EchoSurveyCheck {
    private static final double[] X = {0, 0, .60, .60, 0};
    private static final double[] Y = {0, .60, .60, .30, 0};

    public static void main(String[] args) {
        double[] front = distances(X, Y, 0, 1, 1.40);
        front[0] += .008;
        front[1] -= .011;
        front[4] += .010;
        EchoSurvey.Fit straight = EchoSurvey.fit(X, Y, front);
        require(straight != null && straight.normalY > .996 && Math.abs(straight.offsetMetres - 1.40) < .025
                && straight.residualMetres < .02, "front wall with small measurement noise");
        assertSupportedSpan(straight, X, Y);

        EchoSurvey.Fit diagonal = EchoSurvey.fit(X, Y, distances(X, Y, .60, .80, 1.6));
        require(diagonal != null && Math.abs(diagonal.normalX - .60) < .001 && Math.abs(diagonal.normalY - .80) < .001
                && Math.abs(diagonal.offsetMetres - 1.6) < .001, "angled wall with a unit normal");
        assertSupportedSpan(diagonal, X, Y);
        EchoSurvey.Fit side = EchoSurvey.fit(X, Y, distances(X, Y, -1, 0, .90));
        require(side != null && side.normalX < -.999 && Math.abs(side.offsetMetres - .90) < .001, "left-side wall");
        assertSupportedSpan(side, X, Y);

        require(EchoSurvey.fit(X, Y, new double[]{1.5, 1.5, 1.5, 1.5, 1.5}) == null, "constant returns do not define a wall");
        require(EchoSurvey.fit(X, Y, distances(X, Y, 0, 1, 5.55)) == null, "no extrapolation beyond measured scope");
        require(EchoSurvey.fit(X, Y, distances(X, Y, 0, 1.39, 1.8)) == null, "nonphysical range gradient");
        double[] changed = front.clone();
        changed[4] += .18;
        require(EchoSurvey.fit(X, Y, changed) == null, "closing measurement must return to the same echo");
        changed = front.clone();
        changed[3] -= .23;
        require(EchoSurvey.fit(X, Y, changed) == null, "an interior return from a different reflector is inconsistent");
        changed = front.clone();
        changed[2] = Double.NaN;
        require(EchoSurvey.fit(X, Y, changed) == null, "a missing range does not create a fit");
        double[] collinearX = {0, .20, .40, .60, 0}, collinearY = {0, .02, 0, .02, 0};
        require(EchoSurvey.fit(collinearX, collinearY, distances(collinearX, collinearY, 1, 0, 1.4)) == null,
                "a nearly straight survey leaves normal ambiguity");
        double[] noClosureX = {0, 0, .60, .60, .12};
        require(EchoSurvey.fit(noClosureX, Y, distances(noClosureX, Y, 0, 1, 1.4)) == null, "survey positions must close");
        walking();
        walkingWalls();
        System.out.println("PASS closed and walking wall fits, separate segments and unsupported gaps.");
    }

    private static void walking() {
        double[] x = {0, .45, .90, 1.35, 1.35, 1.35, .90, -.60};
        double[] y = {0, 0, 0, .10, .60, 1.10, 1.30, 1.30};
        double[] ranges = distances(x, y, .60, .80, 2.60);
        for (int i = 0; i < ranges.length; i++) ranges[i] += (i % 3 - 1) * .04;
        EchoSurvey.Fit fit = EchoSurvey.fitWalking(x, y, ranges);
        require(fit != null && Math.abs(fit.normalX - .60) < .05 && Math.abs(fit.normalY - .80) < .05
                && Math.abs(fit.offsetMetres - 2.60) < .07, "open walking path with small stride error");
        assertSupportedSpan(fit, x, y);

        ranges[7] += .75;
        EchoSurvey.Fit supported = EchoSurvey.fitWalking(x, y, ranges);
        require(supported != null && Math.abs(supported.normalX - .60) < .05 && Math.abs(supported.offsetMetres - 2.60) < .07,
                "a well supported wall survives one distant reflector");
        assertSupportedSpan(supported, Arrays.copyOf(x, 7), Arrays.copyOf(y, 7));

        double[] mixed = distances(x, y, .60, .80, 2.60);
        double[] other = distances(x, y, -1, 0, 2.80);
        System.arraycopy(other, 4, mixed, 4, 4);
        require(EchoSurvey.fitWalking(x, y, mixed) == null, "two competing reflectors have no consensus");
        double[] narrowX = {0, .45, .90, 1.35, 1.80, 2.25, 2.70};
        double[] narrowY = {0, .03, -.02, .04, -.01, -.06, .06};
        require(EchoSurvey.fitWalking(narrowX, narrowY, distances(narrowX, narrowY, .60, .80, 2.60)) == null,
                "long straight walking does not resolve mirror ambiguity");
        double[] duplicateX = {0, .75, .75, 0, .01, .74, .74, .01};
        double[] duplicateY = {0, 0, .75, .75, .01, .01, .74, .74};
        require(EchoSurvey.fitWalking(duplicateX, duplicateY, distances(duplicateX, duplicateY, 0, 1, 2.0)) == null,
                "repeated stationary poses cannot provide five independent echoes");
    }

    private static void walkingWalls() {
        double[] localX = {0, .45, .90, 1.35, 1.35, 1.35, .90, .20, 0};
        double[] localY = {0, 0, 0, .10, .60, 1.10, 1.30, 1.30, .80};
        int group = localX.length;
        double[] x = new double[2 * group], y = new double[2 * group], ranges = new double[2 * group];
        for (int i = 0; i < group; i++) {
            x[i] = localX[i];
            y[i] = localY[i];
            ranges[i] = 2.8 - y[i];
            x[i + group] = localX[i] + 2.5;
            y[i + group] = localY[i] + .2;
            ranges[i + group] = 5 - x[i + group];
        }
        double[][] segments = EchoSurvey.fitWalkingWalls(x, y, ranges);
        require(segments.length == 2 && horizontal(segments[0], 2.8, 0, 1.35)
                        && Math.abs(segments[1][0] - 5) < .04 && Math.abs(segments[1][2] - 5) < .04
                        && Math.abs(segments[1][1] - .20) < .04 && Math.abs(segments[1][3] - 1.50) < .04,
                "two independent reflectors produce separate segments with measured endpoints");

        for (int i = group; i < ranges.length; i++) ranges[i] = 2.8 - y[i];
        segments = EchoSurvey.fitWalkingWalls(x, y, ranges);
        require(segments.length == 2 && horizontal(segments[0], 2.8, 0, 1.35)
                        && horizontal(segments[1], 2.8, 2.5, 3.85),
                "an unsupported gap stays open even when two wall segments line up");

        for (int i = group; i < x.length; i++) x[i] -= 2.00;
        segments = EchoSurvey.fitWalkingWalls(x, y, ranges);
        require(segments.length == 1 && horizontal(segments[0], 2.8, 0, 1.85),
                "agreeing segments with overlapping support share one wall");

        require(EchoSurvey.fitWalkingWalls(new double[]{0, .6}, new double[]{0, .6}, new double[]{1, 1.4}).length == 0,
                "two echo points stay separate readings");
        double[] narrowX = {0, .4, .8, 1.2, 1.6, 2, 2.4, 2.8, 3.2, 3.6};
        double[] narrowY = new double[narrowX.length];
        require(EchoSurvey.fitWalkingWalls(narrowX, narrowY, distances(narrowX, narrowY, .80, .60, 4.0)).length == 0,
                "a single-axis walk cannot determine a wall side");
    }

    private static boolean horizontal(double[] segment, double y, double start, double end) {
        return Math.abs(segment[1] - y) < .04 && Math.abs(segment[3] - y) < .04
                && Math.abs(Math.min(segment[0], segment[2]) - start) < .04
                && Math.abs(Math.max(segment[0], segment[2]) - end) < .04;
    }

    private static double[] distances(double[] x, double[] y, double nx, double ny, double offset) {
        double[] result = new double[x.length];
        for (int i = 0; i < result.length; i++) result[i] = offset - nx * x[i] - ny * y[i];
        return result;
    }

    private static void assertSupportedSpan(EchoSurvey.Fit fit, double[] x, double[] y) {
        double tx = -fit.normalY, ty = fit.normalX;
        double lower = Double.POSITIVE_INFINITY, upper = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < x.length; i++) {
            double coordinate = tx * x[i] + ty * y[i];
            lower = Math.min(lower, coordinate);
            upper = Math.max(upper, coordinate);
        }
        require(Math.abs(fit.x1 * tx + fit.y1 * ty - lower) < .001
                && Math.abs(fit.x2 * tx + fit.y2 * ty - upper) < .001, "fit ends at the surveyed tangent extent");
        require(Math.abs(fit.x1 * fit.normalX + fit.y1 * fit.normalY - fit.offsetMetres) < .001
                && Math.abs(fit.x2 * fit.normalX + fit.y2 * fit.normalY - fit.offsetMetres) < .001, "both endpoints lie on the fitted wall");
    }

    private static void require(boolean good, String title) {
        if (!good) throw new AssertionError(title);
    }
}
