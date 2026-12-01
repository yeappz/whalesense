// Yeapps code
package com.whalesense;

public final class ScanSession {
    private final EchoSonar sonar;
    private final StationaryEchoes stationary = new StationaryEchoes();
    private final StepOdometry odometry = new StepOdometry(.65);
    private final WalkTrace trace;
    private double[][] walls = {};
    private double[][] fittedWalls = {};
    private final EchoCorrection correction = new EchoCorrection();
    private int lastRevision = -1;
    private int lastObjectPoints = -1;
    private AcousticObjects.Candidate[] objects = AcousticObjects.NONE;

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
            aim(stamp);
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
        settle(end);
    }

    public void settle(long end) {
        trace.settle(end);
        WalkTrace.Sounding placed = trace.latest();
        if (placed != null) correction.observe(placed.x, placed.y, placed.range, placed.time, walls);
        boolean fresh = trace.soundingRevision() != lastRevision;
        if (fresh || lastObjectPoints != trace.points()) {
            WalkTrace.Soundings hits = trace.soundings(128);
            if (fresh) fittedWalls = LiveWallMap.join(fittedWalls, EchoSurvey.fitWalkingWalls(hits.x, hits.y, hits.ranges));
            objects = AcousticObjects.detect(fittedWalls,hits.x,hits.y,hits.ranges,trace.x(),trace.y());
            walls = AcousticObjects.openDoorways(fittedWalls,objects);
            lastObjectPoints = trace.points();
            lastRevision = trace.soundingRevision();
        }
        aim(end);
    }

    private void aim(long end) {
        double[] xs = trace.x(), ys = trace.y();
        correction.aim(xs[xs.length - 1], ys[ys.length - 1], walls, end);
    }

    public double[] ranges(long stamp) { return stationary.ranges(stamp); }
    public double[] pathX() { return trace.x(); }
    public double[] pathY() { return trace.y(); }
    public double[] forecast(long stamp) { return correction.view(stamp); }
    public int objectCount() { return objects.length; }
    public String objectLabel(int index) { return objects[index].label(); }
    public double[] objectOutline(int index) { return objects[index].outline.clone(); }
    public double[] segments() {
        double[] flat = new double[walls.length * 4];
        for (int i = 0; i < walls.length; i++) System.arraycopy(walls[i], 0, flat, i * 4, 4);
        return flat;
    }
}
