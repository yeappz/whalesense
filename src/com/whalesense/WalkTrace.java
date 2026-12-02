// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class WalkTrace {
    static final int LIMIT = 4096;
    private static final int PENDING_LIMIT = 8, POSE_LIMIT = 32;
    private static final long CALLBACK_AGE = 1_750_000_000L, PLACEMENT_AGE = 2_750_000_000L;
    private static final long MIN_LEG = 280_000_000L, MAX_LEG = 1_250_000_000L;
    private static final long TURN_MARGIN = 160_000_000L, POSE_GAP = 250_000_000L;
    private static final long PAUSE_TIME = 1_350_000_000L, PAUSE_EDGE = 220_000_000L;
    private static final long REST_MARGIN = 100_000_000L, RESTART_MARGIN = 320_000_000L;
    private static final long FOOTFALL_MOTION = 650_000_000L;
    private static final long MIN_BURST_GAP = 250_000_000L, MAX_BURST_GAP = 1_050_000_000L;
    private static final int MAPPING_LIMIT = 8, HEADING_LIMIT = 256;
    private static final double NEAR_POSE = .90, RANGE_MARGIN = .09;
    private static final double STRAIGHT = Math.cos(Math.toRadians(35)), INDEPENDENT_SPACING = .23;
    private static final byte UNKNOWN = 0, MOVING = 1, STILL = 2;

    static final class Soundings {
        final double[] x, y, ranges;
        final long[] times;
        final boolean[] mapping;

        Soundings(int size) {
            x = new double[size];
            y = new double[size];
            ranges = new double[size];
            times = new long[size];
            mapping = new boolean[size];
        }
    }

    static final class Sounding {
        final double x, y, range;
        final long time;
        final boolean mapping;

        private Sounding(long time, double x, double y, double range, boolean mapping) {
            this.x = x;
            this.y = y;
            this.range = range;
            this.time = time;
            this.mapping = mapping;
        }
    }

    private static final class Reading {
        final long time;
        final double metres;
        final double[] candidates;

        Reading(long time, double metres, double[] candidates) {
            this.time = time;
            this.metres = metres;
            this.candidates = candidates;
        }
    }

    private static final class Placed {
        final long time;
        final int owner;
        final double x, y, metres;
        final boolean mapping;

        Placed(long time, double metres, int owner, double x, double y, boolean mapping) {
            this.time = time;
            this.metres = metres;
            this.owner = owner;
            this.x = x;
            this.y = y;
            this.mapping = mapping;
        }
    }

    private static final class MappingCapture {
        final Reading reading;
        final int owner;
        final double x, y;
        int selected = -1;

        MappingCapture(Reading reading, int owner, double x, double y) {
            this.reading = reading;
            this.owner = owner;
            this.x = x;
            this.y = y;
        }
    }

    private static final class PoseInterval {
        final long start;
        final byte state;
        long end;

        PoseInterval(long start, long end, byte state) { this.start = start; this.end = end; this.state = state; }
    }

    private final double[] x = new double[LIMIT], y = new double[LIMIT], echo = new double[LIMIT];
    private final long[] time = new long[LIMIT];
    private final long[] observedEchoes = new long[16];
    private final long[] headingTime = new long[HEADING_LIMIT];
    private final double[] headings = new double[HEADING_LIMIT];
    private final List<Reading> pending = new ArrayList<>(PENDING_LIMIT);
    private final List<Placed> placed = new ArrayList<>(LIMIT);
    private final List<PoseInterval> poses = new ArrayList<>(POSE_LIMIT);
    private final List<MappingCapture> mappingCaptures = new ArrayList<>(MAPPING_LIMIT);
    private int points = 1, revision, nextObserved, observedCount, nextHeading, headingCount;
    private long latestClock;
    private Sounding latest;

    WalkTrace(long startedNanos) {
        Arrays.fill(echo, Double.NaN);
        latestClock = time[0] = startedNanos;
    }

    int points() { return points; }
    boolean full() { return points == LIMIT; }
    double[] x() { return Arrays.copyOf(x, points); }
    double[] y() { return Arrays.copyOf(y, points); }
    double[] echoes() { return Arrays.copyOf(echo, points); }
    int echoCount() { return placed.size(); }
    int soundingRevision() { return revision; }
    Sounding latest() { return latest; }

    boolean step(double right, double forward, long timeNanos) {
        if (full() || !Double.isFinite(right) || !Double.isFinite(forward) || timeNanos <= time[points - 1]
                || Math.hypot(right - x[points - 1], forward - y[points - 1]) < .05) return false;
        x[points] = right;
        y[points] = forward;
        time[points++] = timeNanos;
        settle(timeNanos);
        return true;
    }

    void pose(long observedNanos, boolean headingKnown, boolean stationary) {
        if (observedNanos < time[0]) return;
        byte state = !headingKnown ? UNKNOWN : stationary ? STILL : MOVING;
        PoseInterval last = poses.isEmpty() ? null : poses.get(poses.size() - 1);
        if (last != null && observedNanos <= last.end) return;
        if (last != null && observedNanos - last.end > POSE_GAP) {
            addPose(new PoseInterval(last.end + POSE_GAP, observedNanos, UNKNOWN));
            last = null;
        }
        if (last != null && last.state == state) last.end = observedNanos;
        else addPose(new PoseInterval(observedNanos, observedNanos, state));
    }

    void pose(long observedNanos, double relativeHeading, boolean stationary) {
        pose(observedNanos, Double.isFinite(relativeHeading), stationary);
        if (observedNanos < time[0] || headingCount > 0
                && observedNanos <= headingTime[(nextHeading + HEADING_LIMIT - 1) % HEADING_LIMIT]) return;
        headingTime[nextHeading] = observedNanos;
        headings[nextHeading] = relativeHeading;
        nextHeading = (nextHeading + 1) % HEADING_LIMIT;
        headingCount = Math.min(headingCount + 1, HEADING_LIMIT);
    }

    private void addPose(PoseInterval next) {
        if (poses.size() == POSE_LIMIT) poses.remove(0);
        poses.add(next);
    }

    boolean echo(double metres, long capturedNanos, long nowNanos) {
        if (validRange(metres) && recentCapture(capturedNanos, nowNanos)) queue(new Reading(capturedNanos, metres, null));
        return settle(nowNanos);
    }

    boolean mappingEcho(double[] mappingRanges, long capturedNanos, long nowNanos) {
        if (mappingRanges != null && mappingRanges.length > 0 && mappingRanges.length <= MAPPING_LIMIT
                && recentCapture(capturedNanos, nowNanos)) {
            double[] valid = new double[mappingRanges.length];
            int count = 0;
            for (double range : mappingRanges) if (validRange(range)) valid[count++] = range;
            if (count > 0) {
                Arrays.sort(valid, 0, count);
                int unique = 1;
                for (int i = 1; i < count; i++) if (valid[i] - valid[unique - 1] >= .025) valid[unique++] = valid[i];
                queue(new Reading(capturedNanos, Double.NaN, Arrays.copyOf(valid, unique)));
            }
        }
        return settle(nowNanos);
    }

    private boolean recentCapture(long captured, long now) {
        return captured >= time[0] && now >= captured && now - captured <= CALLBACK_AGE && !alreadySeen(captured);
    }

    private static boolean validRange(double metres) { return metres >= .45 && metres <= 5; }

    private void queue(Reading item) {
        observedEchoes[nextObserved] = item.time;
        nextObserved = (nextObserved + 1) % observedEchoes.length;
        observedCount = Math.min(observedCount + 1, observedEchoes.length);
        if (pending.size() == PENDING_LIMIT) pending.remove(0);
        pending.add(item);
    }

    private boolean alreadySeen(long captured) {
        for (int i = 0; i < observedCount; i++) if (observedEchoes[i] == captured) return true;
        return false;
    }

    boolean settle(long nowNanos) {
        latestClock = Math.max(latestClock, nowNanos);
        int previous = revision;
        Sounding previousLatest = latest;
        for (int i = pending.size() - 1; i >= 0; i--) {
            Reading item = pending.get(i);
            if (latestClock - item.time > PLACEMENT_AGE || place(item)) pending.remove(i);
        }
        return revision != previous || latest != previousLatest;
    }

    // Yeapps code: Returns true when a reading has a position or enough evidence to be discarded.
    private boolean place(Reading item) {
        int end = 1;
        while (end < points && time[end] < item.time) end++;
        int start = end - 1;
        if (end == points) {
            if (latestClock - time[start] < PAUSE_TIME) return false;
            return placeAtRest(item, start);
        }
        if (!walkingLeg(start)) {
            if (time[end] - time[start] >= PAUSE_TIME && time[end] - item.time >= RESTART_MARGIN) {
                return placeAtRest(item, start);
            }
            return true;
        }
        if (!knownBetween(time[start], time[end])) return true;
        boolean prior = start > 0 && walkingLeg(start - 1);
        boolean next = end + 1 < points && walkingLeg(end);
        boolean straightBefore = prior && sameDirection(start - 1, start);
        boolean straightAfter = next && sameDirection(start, end);
        boolean nextUnknown = end + 1 == points;
        if (!straightBefore && !straightAfter && !headingSupports(start, end, item.time)) return !nextUnknown;
        if (time[end] - item.time < TURN_MARGIN && nextUnknown && latestClock - time[end] < PAUSE_TIME + TURN_MARGIN) return false;
        if (prior && !straightBefore && item.time - time[start] < TURN_MARGIN
                || next && !straightAfter && time[end] - item.time < TURN_MARGIN) return true;
        double fraction = (double) (item.time - time[start]) / (time[end] - time[start]);
        located(item, start, x[start] + fraction * (x[end] - x[start]), y[start] + fraction * (y[end] - y[start]));
        return true;
    }

    private boolean headingSupports(int from, int to, long captured) {
        if (captured - time[from] < TURN_MARGIN || time[to] - captured < TURN_MARGIN) return false;
        double forward = Math.toDegrees(Math.atan2(x[to] - x[from], y[to] - y[from]));
        boolean before = false, after = false;
        for (int i = 0; i < headingCount; i++) {
            long offset = headingTime[i] - captured;
            if (Math.abs(offset) > TURN_MARGIN) continue;
            double difference = Math.abs(Math.IEEEremainder(headings[i] - forward, 360));
            if (!(difference <= 25)) return false;
            before |= offset <= -TURN_MARGIN / 2;
            after |= offset >= TURN_MARGIN / 2;
        }
        return before && after;
    }

    private boolean placeAtRest(Reading item, int anchor) {
        if (item.time - time[anchor] < PAUSE_EDGE) return true;
        if (!knownBetween(time[anchor], item.time)) return false;
        long motionCutoff = time[anchor] + (anchor == 0 ? PAUSE_EDGE : FOOTFALL_MOTION);
        for (PoseInterval pose : poses) {
            if (pose.state == MOVING && pose.end > motionCutoff && pose.start < item.time) return false;
            if (pose.state == STILL && item.time - pose.start >= REST_MARGIN
                    && pose.end - item.time >= REST_MARGIN) {
                located(item, LIMIT + anchor, x[anchor], y[anchor]);
                return true;
            }
        }
        return false;
    }

    private boolean walkingLeg(int start) {
        long duration = time[start + 1] - time[start];
        return duration >= MIN_LEG && duration <= MAX_LEG;
    }

    private boolean sameDirection(int first, int second) {
        double ax = x[first + 1] - x[first], ay = y[first + 1] - y[first];
        double bx = x[second + 1] - x[second], by = y[second + 1] - y[second];
        return ax * bx + ay * by >= STRAIGHT * Math.hypot(ax, ay) * Math.hypot(bx, by);
    }

    private boolean knownBetween(long from, long through) {
        for (int i = 0; i < poses.size(); i++) {
            PoseInterval pose = poses.get(i);
            if (pose.state != UNKNOWN) continue;
            long end = i + 1 < poses.size() ? Math.max(pose.end, poses.get(i + 1).start) : pose.end;
            if (from < end && through > pose.start) return false;
        }
        return true;
    }

    private void located(Reading item, int owner, double px, double py) {
        if (item.candidates == null) {
            remember(item.time, item.metres, owner, px, py, false);
            return;
        }
        while (!mappingCaptures.isEmpty() && latestClock - mappingCaptures.get(0).reading.time > 4_000_000_000L) {
            mappingCaptures.remove(0);
        }
        int index = mappingCaptures.size();
        while (index > 0 && mappingCaptures.get(index - 1).reading.time > item.time) index--;
        mappingCaptures.add(index, new MappingCapture(item, owner, px, py));
        if (mappingCaptures.size() > MAPPING_LIMIT) {
            mappingCaptures.remove(0);
            index--;
        }
        for (int i = Math.max(0, index - 2); i <= index && i + 2 < mappingCaptures.size(); i++) {
            confirm(mappingCaptures.get(i), mappingCaptures.get(i + 1), mappingCaptures.get(i + 2));
        }
    }

    // Yeapps code: Bound range change by measured displacement. An ambiguous association provides no map point.
    private void confirm(MappingCapture a, MappingCapture b, MappingCapture c) {
        if (!separateBursts(a, b) || !separateBursts(b, c)) return;
        double ab = Math.hypot(a.x - b.x, a.y - b.y), bc = Math.hypot(b.x - c.x, b.y - c.y);
        if (ab > NEAR_POSE || bc > NEAR_POSE) return;
        double ac = Math.hypot(a.x - c.x, a.y - c.y);
        int pickedA = -1, pickedB = -1, pickedC = -1;
        double[] ra = a.reading.candidates, rb = b.reading.candidates, rc = c.reading.candidates;
        for (int i = 0; i < ra.length; i++) {
            if (a.selected >= 0 && a.selected != i) continue;
            for (int j = 0; j < rb.length; j++) {
                if (b.selected >= 0 && b.selected != j || Math.abs(ra[i] - rb[j]) > ab + RANGE_MARGIN) continue;
                for (int k = 0; k < rc.length; k++) {
                    if (c.selected >= 0 && c.selected != k || Math.abs(rb[j] - rc[k]) > bc + RANGE_MARGIN
                            || Math.abs(ra[i] - rc[k]) > ac + RANGE_MARGIN) continue;
                    if (pickedA >= 0) return;
                    pickedA = i;
                    pickedB = j;
                    pickedC = k;
                }
            }
        }
        if (pickedA < 0) return;
        confirm(a, pickedA);
        confirm(b, pickedB);
        confirm(c, pickedC);
    }

    private static boolean separateBursts(MappingCapture first, MappingCapture second) {
        long gap = second.reading.time - first.reading.time;
        return gap >= MIN_BURST_GAP && gap <= MAX_BURST_GAP;
    }

    private void confirm(MappingCapture capture, int candidate) {
        if (capture.selected >= 0) return;
        capture.selected = candidate;
        remember(capture.reading.time, capture.reading.candidates[candidate], capture.owner, capture.x, capture.y, true);
    }

    private void remember(long captured, double metres, int owner, double px, double py, boolean mapping) {
        boolean ownerPlaced = false;
        int nearest = -1;
        double separation = INDEPENDENT_SPACING;
        for (int i = 0; i < placed.size(); i++) {
            Placed previous = placed.get(i);
            ownerPlaced |= previous.owner == owner;
            double distance = Math.hypot(px - previous.x, py - previous.y);
            if (distance < separation) { nearest = i; separation = distance; }
        }
        if (nearest >= 0) {
            Placed previous = placed.get(nearest);
            boolean samePause = owner >= LIMIT && owner == previous.owner;
            if (captured <= previous.time || Math.abs(metres - previous.metres) > (samePause ? .14 : separation + RANGE_MARGIN)) return;
            if (latest != null && captured > latest.time) {
                double distance = Math.hypot(px - latest.x, py - latest.y);
                if (distance < INDEPENDENT_SPACING && Math.abs(metres - latest.range) > distance + (samePause ? .14 : RANGE_MARGIN)) return;
            }
            refreshLatest(captured, metres, px, py, mapping);
            if (previous.owner == owner && previous.mapping && !mapping) {
                // Yeapps code: A normal return now corroborates the original capture used for the fit.
                placed.set(nearest, new Placed(previous.time, previous.metres, owner, previous.x, previous.y, false));
                revision++;
            }
            return;
        }
        if (ownerPlaced) return;
        if (placed.size() == LIMIT) {
            if (captured < placed.get(0).time) return;
            Placed removed = placed.remove(0);
            if (removed.owner >= LIMIT) echo[removed.owner - LIMIT] = Double.NaN;
        }
        int at = placed.size();
        while (at > 0 && placed.get(at - 1).time > captured) at--;
        placed.add(at, new Placed(captured, metres, owner, px, py, mapping));
        if (owner >= LIMIT) echo[owner - LIMIT] = metres;
        revision++;
        refreshLatest(captured, metres, px, py, mapping);
    }

    private void refreshLatest(long captured, double metres, double px, double py, boolean mapping) {
        if (latest == null || captured > latest.time) latest = new Sounding(captured, px, py, metres, mapping);
    }

    Soundings soundings(int max) {
        int count = Math.min(Math.max(0, max), placed.size());
        Soundings result = new Soundings(count);
        for (int i = 0; i < count; i++) {
            Placed sample = placed.get(placed.size() - count + i);
            result.x[i] = sample.x;
            result.y[i] = sample.y;
            result.ranges[i] = sample.metres;
            result.times[i] = sample.time;
            result.mapping[i] = sample.mapping;
        }
        return result;
    }

    double[] wall() {
        Soundings samples = soundings(18);
        EchoSurvey.Fit fit = EchoSurvey.fitWalking(samples.x, samples.y, samples.ranges);
        return fit == null ? null : new double[]{fit.x1, fit.y1, fit.x2, fit.y2};
    }
}
