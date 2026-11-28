// Yeapps code
package com.whalesense;

public final class LiveWallMapCheck {
    public static void main(String[] args) {
        double[][] previous = {{0, 1, .8, 1}, {1, 1, 2, 1}, {3, 0, 3, 1}};
        double[][] retained = LiveWallMap.join(previous, new double[0][]);
        require(retained.length == 3 && retained[0] != previous[0] && spans(retained[0], 1, 0, .8),
                "isolated wall evidence is retained without a new fit");
        require(LiveWallMap.join(new double[][]{{0, 1, .8, 1}}, new double[][]{{.84, 1, 2, 1}}).length == 2,
                "nearby but disjoint fits leave the unobserved gap open");
        require(LiveWallMap.join(new double[][]{{0, 1, .8, 1}}, new double[][]{{.8, 1, 2, 1}}).length == 2,
                "touching fits do not merge without measured overlap");
        double[][] connected = LiveWallMap.join(previous, new double[][]{{1.15, 1, .65, 1}});
        require(connected.length == 2 && spans(connected[0], 1, 0, 2)
                && close(connected[1][0], 3) && close(connected[1][2], 3),
                "new overlapping evidence joins its actual span without dropping an isolated wall");
        require(LiveWallMap.join(new double[][]{{0, 1, 1, 1}}, new double[][]{{0, 1.15, 1, 1.15}}).length == 2,
                "nearby parallel planes remain separate");
        require(LiveWallMap.join(new double[][]{{0, 1, 1, 1}}, new double[][]{{.2, 1.03, .9, 1.04}}).length == 1,
                "a small line-fit shift with overlap does not duplicate a wall");

        double[][] horizontal = {{0, 1, 1, 1}};
        find(.4, 0, 1.10, horizontal, .4, 1, "a matching range projects perpendicular to a measured wall");
        find(1, 0, 1, horizontal, 1, 1, "a measured endpoint remains eligible");
        require(LiveWallMap.reflection(1.001, 0, 1, horizontal) == null, "echo cannot extend past a measured endpoint");
        require(LiveWallMap.reflection(.4, 0, 1.14, horizontal) == null, "range must agree with the wall");
        require(LiveWallMap.reflection(.9, 0, 1, previous) == null, "range alone cannot fill a gap between walls");

        double[][] adjacent = {{0, 1, 1, 1}, {1, 0, 1, 1}};
        require(LiveWallMap.reflection(0, 0, 1, adjacent) == null,
                "adjacent walls with distinct eligible reflections are ambiguous");
        find(.4, 0, 1, adjacent, .4, 1, "a second wall with mismatched range does not block a unique reflection");
        find(.4, 0, 1, new double[][]{{0, 1, 1, 1}, {1, 1, 0, 1}}, .4, 1,
                "duplicate evidence for the same projection is one reflection");
        require(LiveWallMap.reflection(.4, 0, 1, new double[][]{{0, .99, 1, .99}, {0, 1.05, 1, 1.05}}) == null,
                "nearly parallel walls can also have distinct matching projections");

        double[][] many = new double[40][];
        for (int i = 0; i < many.length; i++) many[i] = new double[]{i, 0, i, 1};
        double[][] limited = LiveWallMap.join(many, new double[][]{null, {0, 0, 0, 0}, {0, Double.NaN, 2, 0}});
        require(limited.length == 32 && close(limited[0][0], 0) && close(limited[31][0], 31),
                "the cap keeps longer or earlier equally supported distinct evidence");
        System.out.println("PASS live wall evidence retention, overlap, open gaps, cap, and unique bounded echo projection.");
    }

    private static void find(double x, double y, double distance, double[][] walls, double hitX, double hitY, String title) {
        double[] hit = LiveWallMap.reflection(x, y, distance, walls);
        require(hit != null && close(hit[0], hitX) && close(hit[1], hitY), title);
    }

    private static boolean spans(double[] wall, double y, double start, double end) {
        return close(wall[1], y) && close(wall[3], y)
                && close(Math.min(wall[0], wall[2]), start) && close(Math.max(wall[0], wall[2]), end);
    }

    private static boolean close(double a, double b) { return Math.abs(a - b) < 1e-6; }

    private static void require(boolean passed, String title) {
        if (!passed) throw new AssertionError(title);
    }
}
