// Yeapps code
package com.whalesense;

public final class EchoCorrectionCheck {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        EchoCorrection core = new EchoCorrection();
        double[][] walls = {{-1, 1, 1, 1}};
        core.aim(0, 0, walls, 100);
        check(core.view(101).length == 5, "prediction before return");
        check(!core.observe(0, 0, 1.06, 99, walls), "pre-fit observation");
        check(!core.observe(0, 0, 2, 101, walls), "mismatch");
        check(!core.observe(.4, 0, 1.03, 102, walls), "pose mismatch");
        check(core.observe(0, 0, 1.08, 103, walls), "fresh match");
        check(Math.abs(walls[0][1] - 1.02) < 1e-10 && walls[0][1] == walls[0][3], "bounded plane shift");
        check(!core.observe(0, 0, 1.08, 103, walls), "duplicate return");
        core.aim(0, 0, walls, 104);
        double[] view = core.view(104);
        check(view.length == 8 && view[5] == 1.08 && view[7] == 1.08 && view[3] == 1.02, "separate measured and predicted points");
        check(core.view(2_000_000_104L).length == 5, "expired measurement");
        core.aim(1.5, 0, walls, 105);
        check(core.view(106).length == 0, "beyond finite wall");
        core.aim(0, 0, new double[][]{walls[0], {-1,-1,1,-1}}, 107);
        check(core.view(108).length == 0, "ambiguous walls");
        System.out.println("Echo correction checks passed");
    }
}
