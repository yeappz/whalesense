// Yeapps code
package com.whalesense;

public final class SurveySessionCheck {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        sound();
        echo();
        check(SurveySession.stopCount() == 5 && SurveySession.x(2) == .60 && SurveySession.y(3) == .30
                && SurveySession.x(4) == 0 && SurveySession.y(4) == 0, "fixed survey geometry");
        System.out.println("PASS survey timing, sound quality, echo consistency, stop retry and completion");
    }

    private static void sound() {
        SurveySession survey = new SurveySession(SurveySession.Mode.SOUND, " Crow ");
        long start = 10 * SECOND;
        check(survey.begin(start), "start sound measurement");
        check(!survey.offerSound("Crow", -40, false, start + 3 * SECOND), "settling excluded from full window");
        check(!survey.offerSound("Clapping", -40, false, start + 3_300_000_000L)
                && "Match source".equals(survey.status()), "require selected source");
        check(!survey.offerSound("CROW", -40, false, start + 3_400_000_000L), "one window is not enough");
        check(!survey.offerSound("CROW", -40, false, start + 3_400_000_000L), "duplicate frame rejected");
        check(!survey.offerSound("Crow", -40, false, start + 4 * SECOND), "overlapping RMS window rejected");
        check(!survey.offerSound("Crow", -40, true, start + 3_700_000_000L)
                && "Checking sound".equals(survey.status()), "out-of-order clipping cannot erase the current sample");
        check(survey.offerSound("crow", -41.6, false, start + 4_360_000_000L), "adjacent fixed-hop RMS allows timestamp jitter");
        check("SOUND: 2 usable / 7 received".equals(survey.diagnostics()), "sound timing diagnostics");
        check(survey.step() == 1 && Math.abs(survey.readings()[0] + 40.8) < 1e-8, "first averaged level retained");
        check(!survey.retryLast("Retry"), "only completed surveys can reopen their closing stop");

        start = 20 * SECOND;
        check(survey.begin(start), "start next position");
        check(!survey.offerSound("crow", -25, false, start + 3_400_000_000L), "first new level");
        check(!survey.offerSound("crow", -25, true, start + 4_400_000_000L)
                && "Input clipped".equals(survey.status()), "clipped reading clears pending level");
        check(!survey.offerSound("crow", -25, false, start + 5_400_000_000L), "new anchor after clipping");
        check(!survey.offerSound("crow", -28, false, start + 6_400_000_000L)
                && "Level changed".equals(survey.status()), "disagreeing levels cannot complete a stop");
        check(survey.interrupt("Scan paused") && survey.step() == 1 && "Scan paused".equals(survey.status()),
                "pause retains accepted stops");
        check(survey.begin(30 * SECOND) && !survey.timeout(45 * SECOND)
                && !survey.offerSound("Crow", -25, false, 46_050_000_000L) && survey.collecting(),
                "a late callback cannot consume the UI timeout");
        check(survey.timeout(46_100_000_000L)
                && survey.step() == 1 && "Retry".equals(survey.status()), "only timed-out stop needs retry");
        check(survey.begin(50 * SECOND)
                && !survey.offerSound("crow", -26, false, 49 * SECOND), "late callback from previous attempt rejected");
        check(!survey.offerSound("crow", -26, false, 53_300_000_000L)
                && survey.offerSound("crow", -26.3, false, 55_300_000_000L), "retry accepts new readings despite a dropped model window");
    }

    private static void echo() {
        SurveySession survey = new SurveySession(SurveySession.Mode.ECHO, null);
        long start = SECOND;
        check(survey.begin(start), "start echo measurement");
        check(!survey.offerEcho(1, start + 200_000_000L), "ignore return during settling");
        check(!survey.offerEcho(Double.NaN, start + 300_000_000L), "ignore unverified range");
        check(!survey.offerEcho(1.00, start + 400_000_000L), "first burst alone");
        check(!survey.offerEcho(1.00, start + 400_000_000L), "duplicate burst cannot count twice");
        check(!survey.offerEcho(2.20, start + 800_000_000L), "single conflicting bounce");
        check(!survey.offerEcho(1.06, start + 1_200_000_000L), "two agreeing bursts are insufficient");
        check(survey.offerEcho(1.02, start + 1_600_000_000L), "a third consistent return accepts median");
        check("ECHO: 4 usable / 7 received".equals(survey.diagnostics()), "echo timing diagnostics");
        check(survey.readings()[0] == 1.02 && survey.step() == 1, "aggregated first stop");
        for (int step = 1; step < SurveySession.stopCount(); step++) {
            long time = (10 + step * 5) * SECOND;
            check(survey.begin(time), "start new echo step");
            check(!survey.offerEcho(1.12, time + 400_000_000L), "first new echo");
            check(!survey.offerEcho(1.20, time + 800_000_000L), "second new echo");
            check(survey.offerEcho(1.16, time + 1_200_000_000L), "third new echo");
        }
        double[] copy = survey.readings();
        copy[0] = 4;
        check(survey.complete() && survey.readings()[0] == 1.02 && !survey.begin(40 * SECOND), "completion and defensive copy");
        double[] originals = survey.readings();
        check(survey.retryLast("Match start position") && survey.step() == 4 && !survey.collecting()
                && "Match start position".equals(survey.status()) && Double.isNaN(survey.readings()[4])
                && !survey.retryLast("Retry"), "reopen only closing measurement");
        for (int i = 0; i < 4; i++) check(survey.readings()[i] == originals[i], "keep first four readings");
        check(survey.begin(40 * SECOND) && !survey.offerEcho(1.03, 56_050_000_000L) && survey.collecting()
                && survey.timeout(56_100_000_000L) && survey.step() == 4, "late echo leaves retry visible");
        check(survey.begin(60 * SECOND) && !survey.offerEcho(1.01, 60_400_000_000L)
                && !survey.offerEcho(1.02, 61_250_000_000L) && survey.offerEcho(1.03, 61_700_000_000L)
                && survey.complete(), "closing retry tolerates a missed burst and completes survey");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
