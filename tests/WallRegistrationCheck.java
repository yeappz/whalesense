// Yeapps code
package com.whalesense;

public final class WallRegistrationCheck {
    private static final double[] WALL = {-1.5, -1.7, 2.5, -1.7};
    private static final double[] PATH_X = {0, .4, .65, 1.15, 2.1}, PATH_Y = {0, .35, .35, .53, .60};
    private static final double[] ECHO_X = {.43, .92, 1.48}, ECHO_Y = {-.12, .28, .54};

    public static void main(String[] args) {
        WallRegistration.Result right = registration(11);
        require(right.aligned && !right.conflict && right.agreeingEchoes == 3 && right.projectedEchoes == 3
                && Math.abs(Math.toDegrees(right.angleRadians) - 11) <= .5
                && right.angleSpreadDegrees < 10 && right.residualMetres < .012, "three ranges recover a small heading error");
        WallRegistration.Result left = registration(-9);
        require(left.aligned && Math.abs(Math.toDegrees(left.angleRadians) + 9) <= .5,
                "correction uses signed planar rotation");
        WallRegistration.Result zero = registration(0);
        require(zero.aligned && zero.angleRadians == 0, "zero heading shift can be confirmed");

        double[] repeatedX = {0, .03, -.02}, repeatedY = {0, .01, -.04};
        WallRegistration.Result repeated = fit(PATH_X, PATH_Y, repeatedX, repeatedY,
                ranges(repeatedX, repeatedY, 11), WALL);
        require(!repeated.aligned && !repeated.conflict && repeated.angleRadians == 0
                && repeated.agreeingEchoes == 1, "nearby repeated echoes are only one position");
        double[] clusteredX = {.65, .879, .891}, clusteredY = {.35, .35, .35};
        double[] clusteredRanges = ranges(clusteredX, clusteredY, 11);
        clusteredRanges[0] = 4.4;
        WallRegistration.Result clustered = fit(PATH_X, PATH_Y, clusteredX, clusteredY, clusteredRanges, WALL);
        require(!clustered.aligned && clustered.agreeingEchoes == 1,
                "matched positions on either side of a grouping boundary are still one location");
        double[] distantX = {3.8, 4.4, 5.5};
        WallRegistration.Result distant = fit(PATH_X, PATH_Y, distantX, ECHO_Y,
                ranges(distantX, ECHO_Y, 11), WALL);
        require(!distant.aligned && distant.agreeingEchoes == 0 && distant.angleRadians == 0,
                "correct distances outside the finite wall do not align");
        double[] noLeverX = {0, 0}, noLeverY = {-.2, .4};
        WallRegistration.Result noLever = fit(PATH_X, PATH_Y, noLeverX, noLeverY,
                ranges(noLeverX, noLeverY, 4), WALL);
        require(!noLever.aligned && noLever.angleRadians == 0,
                "multiple echoes without useful rotational geometry do not confirm heading");

        double[] multipleX = {.43, .43, .92, .92, 1.48, 1.48};
        double[] multipleY = {-.12, -.12, .28, .28, .54, .54};
        double[] multipleRanges = new double[multipleX.length];
        double[] first = ranges(ECHO_X, ECHO_Y, -11), second = ranges(ECHO_X, ECHO_Y, 11);
        for (int i = 0; i < ECHO_X.length; i++) {
            multipleRanges[2 * i] = first[i];
            multipleRanges[2 * i + 1] = second[i];
        }
        WallRegistration.Result ambiguous = fit(PATH_X, PATH_Y, multipleX, multipleY, multipleRanges, WALL);
        require(!ambiguous.aligned && ambiguous.angleRadians == 0 && ambiguous.angleSpreadDegrees > 20,
                "distinct plausible angle clusters withhold registration");
        require(!registration(25).aligned, "a solution forced to the search bound remains uncertain");
        double[] shortWall = {-.2,-1.2,.2,-1.2};
        require(fit(PATH_X, PATH_Y, new double[]{0,4}, new double[]{5,6}, new double[]{.7,.7}, shortWall).status
                == WallRegistration.Status.OUT_OF_REACH, "short echoes far from the anchor cannot reach it at any heading");
        require(fit(PATH_X, PATH_Y, new double[]{0}, new double[]{0}, new double[]{1.2}, shortWall).status
                == WallRegistration.Status.UNCERTAIN, "one compatible origin echo has no bearing");
        WallRegistration.OriginEcho origin = new WallRegistration.OriginEcho();
        require(Double.isNaN(origin.offer(8_000_000_000L, 1.2, Double.NaN, new double[]{1.18})), "late first ping");
        require(Double.isNaN(origin.offer(8_050_000_000L, 1.2, 1.18, null)), "duplicate ping");
        require(origin.offer(8_500_000_000L, 1.2, 1.19, null) == 1.19, "late trusted range can confirm after warm-up");
        origin.clear();
        require(Double.isNaN(origin.offer(9_000_000_000L, 1.2, Double.NaN, new double[]{1.11,1.28})), "competing peaks");
        require(Double.isNaN(origin.offer(9_450_000_000L, 1.2, 1.2, null)), "ambiguous ping cannot corroborate a return");

        double[] throughX = {0, .2, 0}, throughY = {0, -1, -2.4};
        WallRegistration.Result throughWall = fit(throughX, throughY, ECHO_X, ECHO_Y, ranges(ECHO_X, ECHO_Y, 11), WALL);
        require(throughWall.conflict && throughWall.angleRadians == 0 && throughWall.agreeingEchoes == 3,
                "even agreeing ranges cannot align a path through supported wall evidence");
        WallRegistration.Result noEcho = fit(throughX, throughY, null, null, null, WALL);
        require(noEcho.conflict && noEcho.angleRadians == 0, "zero fallback can flag an existing path-wall conflict");
        double[] outsideX = {0, 3.1, 3.1}, outsideY = {0, 0, -2.4};
        WallRegistration.Result aroundEnd = fit(outsideX, outsideY, null, null, null, WALL);
        require(!aroundEnd.conflict && !aroundEnd.aligned, "crossing past an endpoint does not intersect the known wall");
        System.out.println("PASS anchored rotation, angular ambiguity, finite span, independent echoes and wall crossing.");
    }

    private static WallRegistration.Result registration(double angle) {
        return fit(PATH_X, PATH_Y, ECHO_X, ECHO_Y, ranges(ECHO_X, ECHO_Y, angle), WALL);
    }

    private static WallRegistration.Result fit(double[] x, double[] y, double[] echoX, double[] echoY,
                                               double[] ranges, double[] wall) {
        return WallRegistration.fit(x, y, echoX, echoY, ranges, wall);
    }

    private static double[] ranges(double[] x, double[] y, double degrees) {
        double sine = Math.sin(Math.toRadians(degrees)), cosine = Math.cos(Math.toRadians(degrees));
        double[] ranges = new double[x.length];
        for (int i = 0; i < x.length; i++) ranges[i] = Math.abs(sine * x[i] + cosine * y[i] - WALL[1]);
        return ranges;
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
