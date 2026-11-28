// Yeapps code
package com.whalesense;

public final class StationaryEchoesCheck {
    private static final long T0 = 8_000_000_000L, PING = 450_000_000L;
    private static final double NONE = Double.NaN;

    public static void main(String[] args) {
        StationaryEchoes echoes = new StationaryEchoes();
        require(echoes.offer(NONE, new double[]{.94, .95, .96, 1.78}, T0), "first capture is ingested");
        require(!echoes.offer(.95, new double[]{.95, 1.78}, T0), "same capture cannot refresh even a trusted range");
        require(!echoes.offer(NONE, new double[]{.95}, T0 + 100_000_000L), "closely spaced capture cannot add a vote");
        require(!echoes.offer(NONE, new double[]{.95}, T0 - PING), "out-of-order capture is ignored");
        require(echoes.ranges(T0).length == 0, "one capture has no raw confirmation");
        echoes.offer(NONE, new double[]{1.80, .97}, T0 + PING);
        require(echoes.ranges(T0 + PING).length == 0, "two separate raw reports still need a third");
        require(echoes.offer(NONE, null, T0 + 2 * PING), "a missed capture occupies a history slot");
        echoes.offer(NONE, new double[0], T0 + 3 * PING);
        long confirmedAt = T0 + 4 * PING;
        echoes.offer(NONE, new double[]{1.79, .95, .52, .20, 5.05, Double.POSITIVE_INFINITY}, confirmedAt);
        expect(echoes.ranges(confirmedAt), "two independent echoes survive missed captures", .957, 1.79);
        echoes.offer(NONE, null, confirmedAt + PING);
        echoes.offer(NONE, null, confirmedAt + 2 * PING);
        expect(echoes.ranges(confirmedAt + StationaryEchoes.EXPIRATION_NS - 1), "misses do not remove a recent confirmed echo", .957, 1.79);
        require(echoes.ranges(confirmedAt + StationaryEchoes.EXPIRATION_NS).length == 0,
                "misses do not refresh the expiration timestamp");

        echoes.clear();
        echoes.offer(NONE, new double[]{.660}, T0);
        echoes.offer(NONE, new double[]{.699}, T0 + PING);
        echoes.offer(NONE, new double[]{.739}, T0 + 2 * PING);
        require(echoes.ranges(T0 + 2 * PING).length == 0, "chained shifts do not support one stationary range");
        echoes.offer(NONE, new double[]{.737}, T0 + 3 * PING);
        expect(echoes.ranges(T0 + 3 * PING), "three values within the bounded span support a new range", .725);

        echoes.clear();
        echoes.offer(1.23, new double[]{2.34}, T0);
        expect(echoes.ranges(T0), "upstream repeat-backed range appears promptly", 1.23);
        require(echoes.ranges(T0 - 1).length == 0, "future captures are not displayed");
        echoes.offer(NONE, new double[]{1.23}, T0 + 3_000_000_000L);
        require(echoes.ranges(T0 + 3_000_000_000L).length == 0, "a new single raw echo cannot reuse stale evidence");
        echoes.clear();
        require(echoes.ranges(T0).length == 0 && echoes.offer(5.0, null, T0), "clear resets the session and permits a new capture");
        expect(echoes.ranges(T0), "valid range limit", 5.0);

        echoes.clear();
        double[] many = {.45, .70, .92, 1.20, 1.45, 4.85, 5.0};
        echoes.offer(NONE, many, T0);
        echoes.offer(NONE, many, T0 + PING);
        echoes.offer(5.0, many, T0 + 2 * PING);
        expect(echoes.ranges(T0 + 2 * PING), "four sorted ranges with priority to the repeat-backed estimate", .45, .70, .92, 5.0);
        System.out.println("PASS stationary repeat confirmation, missed pings, duplicate rejection, distinct sorted ranges and expiration.");
    }

    private static void expect(double[] actual, String message, double... expected) {
        require(actual.length == expected.length, message + " (count " + actual.length + ")");
        for (int i = 0; i < actual.length; i++) require(Math.abs(actual[i] - expected[i]) < .018, message);
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
