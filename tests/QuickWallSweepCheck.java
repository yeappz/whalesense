// Yeapps code
package com.whalesense;

public final class QuickWallSweepCheck {
    public static void main(String[] args) {
        QuickWallSweep.Fit bottom = QuickWallSweep.fit(ranges(0, -1, 1.30));
        require(bottom != null && Math.abs(Math.abs(bottom.bearingDegrees) - 180) < .03
                && Math.abs(bottom.distanceMetres - 1.30) < .001, "wall toward the bottom edge");
        assertEndpoints(bottom);

        double[][] right = ranges(.6, -.8, 1.60);
        right[0] = new double[]{3.2, right[0][0] + .009, Double.NaN};
        right[1] = new double[]{3.2, right[1][0] - .009};
        right[2] = new double[]{right[2][0] + .012, 3.2};
        QuickWallSweep.Fit angle = QuickWallSweep.fit(right);
        require(angle != null && Math.abs(angle.bearingDegrees - 143.13) < 4
                && Math.abs(angle.distanceMetres - 1.60) < .035 && angle.residualMetres < .02,
                "signed right bearing with distractor peaks and range noise");
        assertEndpoints(angle);

        QuickWallSweep.Fit left = QuickWallSweep.fit(ranges(-.8, -.6, 1.60));
        require(left != null && Math.abs(left.bearingDegrees + 126.87) < .03
                && Math.abs(left.distanceMetres - 1.60) < .001, "signed left bearing");
        assertEndpoints(left);

        require(QuickWallSweep.fit(ranges(0, 1, 1.3)) == null, "top-edge wall is outside the sweep sector");
        require(QuickWallSweep.fit(ranges(.99, -Math.sqrt(1 - .99 * .99), 1.3)) == null, "side-edge wall is outside the sweep sector");
        require(QuickWallSweep.fit(new double[][]{{1.30}, {1.32}, {1.30}}) == null, "unchanged range has no wall geometry");
        require(QuickWallSweep.fit(new double[][]{{1.30}, {}, {0.90}}) == null, "missing pose cannot establish geometry");
        require(QuickWallSweep.fit(new double[][]{{1.30}, {1.30}, {.40}}) == null, "unvalidated distances are rejected");
        require(QuickWallSweep.fit(combine(ranges(0, -1, 1.30), ranges(.6, -.8, 2.25))) == null,
                "two distinct feasible walls are ambiguous");
        require(QuickWallSweep.fit(combine(ranges(-.6, -.8, 1.30), ranges(.6, -.8, 1.30))) == null,
                "different angles to walls at the same starting range remain ambiguous");
        require(QuickWallSweep.fit(combine(ranges(0, -1, 1.30), ranges(0, -1, 1.31))) != null,
                "closely agreeing peak estimates support the same wall");
        System.out.println("PASS quick wall sweep bearings, distances, measured endpoints, peak ambiguity and unsupported poses.");
    }

    private static double[][] ranges(double nx, double ny, double distance) {
        double step = QuickWallSweep.STEP_METRES;
        return new double[][]{{distance}, {distance - step * nx}, {distance - step * nx + step * ny}};
    }

    private static double[][] combine(double[][] a, double[][] b) {
        double[][] all = new double[QuickWallSweep.STOPS][2];
        for (int i = 0; i < all.length; i++) {
            all[i][0] = a[i][0];
            all[i][1] = b[i][0];
        }
        return all;
    }

    private static void assertEndpoints(QuickWallSweep.Fit fit) {
        double tx = -fit.normalY, ty = fit.normalX;
        double atRight = QuickWallSweep.STEP_METRES * tx;
        double atBottomRight = QuickWallSweep.STEP_METRES * (tx - ty);
        double first = Math.min(0, Math.min(atRight, atBottomRight));
        double last = Math.max(0, Math.max(atRight, atBottomRight));
        require(Math.abs(fit.x1 * tx + fit.y1 * ty - first) < .001
                && Math.abs(fit.x2 * tx + fit.y2 * ty - last) < .001, "ends remain within measured tangent span");
        require(Math.abs(fit.normalX * fit.x1 + fit.normalY * fit.y1 - fit.distanceMetres) < .001
                && Math.abs(fit.normalX * fit.x2 + fit.normalY * fit.y2 - fit.distanceMetres) < .001,
                "both ends lie on the supported wall");
    }

    private static void require(boolean passed, String title) {
        if (!passed) throw new AssertionError(title);
    }
}
