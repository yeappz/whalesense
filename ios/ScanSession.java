// Yeapps code
package com.whalesense;

public final class ScanSession {
    private final EchoSonar sonar;
    private final StationaryEchoes stationary = new StationaryEchoes();
    private final StepOdometry odometry = new StepOdometry(.65);
    private final WalkTrace trace;
    private double[][] walls = {};
    private int lastRevision = -1;

    public ScanSession(int rate, long start) {
        sonar = new EchoSonar(rate, true);
        sonar.mappingCandidates(true);
        trace = new WalkTrace(start);
    }

    public short[] pulse() { return sonar.chirp(); }
    public int window() { return sonar.captureSamples(); }

    public void motion(long stamp, double vertical, double heading, boolean still) {
        trace.pose(stamp, heading, still);
        if (odometry.offer(stamp, vertical, heading)) {
            for (int i = 0; i < odometry.committedCount() && !trace.full(); i++) {
                trace.step(odometry.committedX(i), odometry.committedY(i), odometry.committedTime(i));
            }
        }
    }

    public void capture(short[] samples, long start) {
        EchoSonar.Estimate echo = sonar.analyze(samples, start);
        long end = start + 360000000L;
        stationary.offer(echo.rangeMetres, echo.mappingRanges, end);
        if (echo.measuredNanos > 0) {
            if (Double.isFinite(echo.rangeMetres)) trace.echo(echo.rangeMetres, echo.measuredNanos, end);
            else trace.mappingEcho(echo.mappingRanges, echo.measuredNanos, end);
        }
        trace.settle(end);
    }

    public double[] ranges(long stamp) { return stationary.ranges(stamp); }
    public double[] pathX() { return trace.x(); }
    public double[] pathY() { return trace.y(); }
    public double[] segments() {
        if (trace.soundingRevision() != lastRevision) {
            WalkTrace.Soundings hits = trace.soundings(128);
            walls = EchoSurvey.fitWalkingWalls(hits.x, hits.y, hits.ranges);
            lastRevision = trace.soundingRevision();
        }
        double[] flat = new double[walls.length * 4];
        for (int i = 0; i < walls.length; i++) System.arraycopy(walls[i], 0, flat, i * 4, 4);
        return flat;
    }
}
