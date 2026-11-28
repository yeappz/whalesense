// Yeapps code
package com.whalesense;

import java.util.Random;

public final class EchoSonarCheck {
    public static void main(String[] args) {
        for (int rate : new int[]{44100, 48000}) {
            EchoSonar sonar = new EchoSonar(rate);
            require(sonar.chirp().length < .014 * rate, "bounded burst duration");
            for (short sample : sonar.chirp()) require(Math.abs(sample) <= 4096, "bounded PCM");
            for (int burst = 0; burst < 4; burst++) {
                EchoSonar.Estimate absent = sonar.analyze(capture(sonar, rate, 2350 + 800 * burst, 0, 0, burst),
                        2_000_000_000L + 420_000_000L * burst);
                require(absent.directHeard && Double.isNaN(absent.rangeMetres) && Double.isNaN(absent.dopplerHz),
                        "direct path alone provides no range");
                EchoSonar.Estimate ringing = sonar.analyze(capture(sonar, rate, 3000, .18, 500, burst),
                        2_200_000_000L + 420_000_000L * burst);
                require(ringing.directHeard && Double.isNaN(ringing.rangeMetres), "near speaker ringing is blanked");
            }
            short[] ambient = new short[sonar.captureSamples()];
            for (int i = 0; i < ambient.length; i++) ambient[i] = (short) Math.round(420 * Math.cos(2 * Math.PI * 19500 * i / rate));
            require(!sonar.analyze(ambient, 5_000_000_000L).directHeard, "ultrasonic tone is not an outgoing chirp");

            final double baseline = 1.34;
            EchoSonar.Estimate first = sonar.analyze(capture(sonar, rate, 2180, baseline, 130, 52), 6_000_000_000L);
            require(first.directHeard && Double.isNaN(first.rangeMetres), "single return unconfirmed");
            EchoSonar.Estimate second = sonar.analyze(capture(sonar, rate, 9660, baseline, 100, 85), 6_420_000_000L);
            require(second.directHeard && Math.abs(second.rangeMetres - baseline) < .025, "range with variable playback delay: " + second.rangeMetres);
            EchoSonar.Estimate jump = sonar.analyze(capture(sonar, rate, 4000, 3.85, 90, 14), 6_840_000_000L);
            require(Double.isNaN(jump.rangeMetres), "unrelated reflector needs its own confirmation");

            sonar.reset();
            EchoSonar.Estimate weakFirst = sonar.analyze(noisyWall(sonar, rate, 3713, 18, 127), 7_200_000_000L);
            require(weakFirst.directHeard && weakFirst.compatibleReturns == 1 && Double.isNaN(weakFirst.rangeMetres)
                    && Math.abs(weakFirst.candidateRangeMetres - 1) < .03, "weak first return remains diagnostic");
            EchoSonar.Estimate weak = sonar.analyze(noisyWall(sonar, rate, 5698, 17, 131), 7_620_000_000L);
            require(weak.compatibleReturns == 2 && weak.directAmplitude > 800 && weak.candidateSnrDb > 10
                    && Math.abs(weak.rangeMetres - 1) < .03, "weak one metre wall under audible sound and close ringing: " + weak.rangeMetres);

            motion(sonar, rate, .065);
            motion(sonar, rate, -.085);
            motion(sonar, rate, 0);
            changingReflectors(sonar, rate);
            shortProfile(rate);
            pairedWalk(rate);
            mappingPeaks(rate);
        }
        System.out.println("PASS 44.1/48 kHz short/long blanking, weak wall, separate reflector tracks, mapping peaks, and Doppler.");
    }

    private static void mappingPeaks(int rate) {
        EchoSonar sonar = new EchoSonar(rate, true);
        long captureTime = 68_000_000_000L;
        int direct = rate / 5 + 17;
        int size = sonar.chirp().length;
        short[] quiet = noisyWall(sonar, rate, direct, 0, 222, 4500, 730);
        sonar.mappingCandidates(true);
        EchoSonar.Estimate noWall = sonar.analyze(quiet, captureTime);
        require(noWall.directHeard && noWall.mappingRanges.length == 0
                && Math.abs(noWall.measuredNanos - (captureTime + Math.round(direct * 1e9 / rate))) < 200_000L,
                "mapping preserves direct timing and rejects speaker noise and near-field ringing");

        double[] expected = {.62, 1.33, 2.09, 3.12};
        short[] room = quiet.clone();
        for (int i = 0; i < expected.length; i++) {
            add(room, rate, size, direct + 2 * expected[i] * rate / EchoSonar.SOUND_SPEED, 145 - i * 26);
        }
        EchoSonar.Estimate first = sonar.analyze(room, captureTime + 420_000_000L);
        require(first.mappingRanges.length == expected.length && Double.isNaN(first.rangeMetres),
                "first mapping shot exposes raw peaks independently of ordinary tracking: "
                        + java.util.Arrays.toString(first.mappingRanges));
        for (int i = 0; i < expected.length; i++) {
            require(Math.abs(first.mappingRanges[i] - expected[i]) < .025, "mapping preserves all distinct arrival ranges");
        }
        EchoSonar.Estimate repeat = sonar.analyze(room, captureTime + 840_000_000L);
        require(repeat.compatibleReturns == 2 && Math.abs(repeat.rangeMetres - expected[0]) < .025,
                "normal stationary range still requires repetition");

        short[] extra = capture(sonar, rate, direct, 4.05, 140, 75);
        EchoSonar.Estimate jumped = sonar.analyze(extra, captureTime + 1_260_000_000L);
        require(Double.isNaN(jumped.rangeMetres) && jumped.mappingRanges.length == 1
                        && Math.abs(jumped.mappingRanges[0] - 4.05) < .025 && jumped.measuredNanos > captureTime,
                "an unconfirmed change of reflector still includes a timestamped raw mapping peak");
        sonar.mappingCandidates(false);
        require(sonar.analyze(room, captureTime + 1_680_000_000L).mappingRanges.length == 0,
                "ordinary short bursts leave mapping candidates disabled");
    }

    private static void pairedWalk(int rate) {
        EchoSonar sonar = EchoSonar.forWalk(rate);
        int direct = rate / 5, spacing = rate / 20, size = (int) Math.round(.004 * rate);
        long capture = 60_000_000_000L;
        for (double delta : new double[]{Double.NaN, .26, -.052}) {
            short[] pcm = new short[sonar.captureSamples()];
            add(pcm, rate, size, direct, 1400);
            add(pcm, rate, size, direct + spacing, 1400);
            add(pcm, rate, size, direct + 2 * 1.5 * rate / EchoSonar.SOUND_SPEED, 115);
            if (Double.isFinite(delta)) {
                add(pcm, rate, size, direct + spacing + 2 * (1.5 + delta) * rate / EchoSonar.SOUND_SPEED, 115);
            }
            EchoSonar.Estimate estimate = sonar.analyze(pcm, capture);
            require(estimate.directHeard, "both transmitted pings received");
            if (!Double.isFinite(delta) || delta > .1) {
                require(Double.isNaN(estimate.rangeMetres), "single or conflicting echoes rejected");
            } else {
                require(estimate.compatibleReturns == 2 && Math.abs(estimate.rangeMetres - (1.5 + delta / 2)) < .025,
                        "walking pair verifies a changing range in one shot: " + estimate.rangeMetres);
                require(Math.abs(estimate.measuredNanos - (capture + 225_000_000L)) < 750_000L,
                        "position timestamp follows both actual direct arrivals");
            }
        }
    }

    private static void shortProfile(int rate) {
        EchoSonar sonar = new EchoSonar(rate, true);
        require(sonar.chirp().length == Math.round(.004 * rate), "short profile ends before the one metre return");
        for (short sample : sonar.chirp()) require(Math.abs(sample) <= 8192, "bounded short PCM");
        for (int i = 0; i < 3; i++) {
            EchoSonar.Estimate noWall = sonar.analyze(noisyWall(sonar, rate, 3400 + 410 * i, 0, 240 + i, 4500, 780),
                    20_000_000_000L + 420_000_000L * i);
            require(noWall.directHeard && Double.isNaN(noWall.rangeMetres), "short profile blanks direct pulse and near ringing");
        }
        short[] tone = new short[sonar.captureSamples()];
        for (int i = 0; i < tone.length; i++) tone[i] = (short) Math.round(1900 * Math.sin(2 * Math.PI * 19500 * i / rate));
        require(!sonar.analyze(tone, 22_000_000_000L).directHeard, "short profile rejects a steady ultrasonic tone");
        for (int i = 0; i < 2; i++) {
            int start = 4100 + i * 90;
            short[] quietWall = capture(sonar, rate, start, 1, 10, 333 + i);
            add(quietWall, rate, sonar.chirp().length, start, 3100);
            EchoSonar.Estimate rejected = sonar.analyze(quietWall, 22_040_000_000L + 100_000_000L * i);
            require(rejected.directHeard && rejected.compatibleReturns == 0 && Double.isNaN(rejected.rangeMetres)
                    && Double.isFinite(rejected.candidateRangeMetres), "rejected peak is diagnostic only");
        }
        EchoSonar.Estimate early = sonar.analyze(noisyWall(sonar, rate, 3220, 22, 83, 4500, 780), 22_420_000_000L);
        require(early.compatibleReturns == 1 && Double.isNaN(early.rangeMetres)
                && Math.abs(early.candidateRangeMetres - 1) < .03, "short wall needs another return");
        EchoSonar.Estimate wall = sonar.analyze(noisyWall(sonar, rate, 6360, 24, 111, 4500, 780), 22_840_000_000L);
        require(wall.compatibleReturns == 2 && wall.directAmplitude > 4000 && wall.candidateSnrDb > 10
                && Math.abs(wall.rangeMetres - 1) < .03, "short wave recovers weak one metre echo: " + wall.rangeMetres);
        motion(sonar, rate, .065);
        motion(sonar, rate, -.085);
        changingReflectors(sonar, rate);
    }

    private static void changingReflectors(EchoSonar sonar, int rate) {
        sonar.reset();
        double[] ranges = {.662, .696, .695, .807, .937, .691, .955, .951};
        int[] compatible = {1, 2, 3, 1, 1, 4, 1, 2};
        for (int i = 0; i < ranges.length; i++) {
            EchoSonar.Estimate estimate = sonar.analyze(capture(sonar, rate, 4000 + 37 * i, ranges[i], 140, 441 + i),
                    25_000_000_000L + 430_000_000L * i);
            require(estimate.directHeard && estimate.compatibleReturns == compatible[i]
                            && Math.abs(estimate.candidateRangeMetres - ranges[i]) < .025,
                    "separate path at " + ranges[i] + " m: candidate " + estimate.candidateRangeMetres
                            + ", count " + estimate.compatibleReturns);
            require(compatible[i] >= 2 ? Math.abs(estimate.rangeMetres - ranges[i]) < .025
                            : Double.isNaN(estimate.rangeMetres),
                    "only matching repeats establish a track at " + ranges[i] + " m: " + estimate.rangeMetres);
            require(Double.isNaN(estimate.dopplerHz), "changing reflectors do not establish a Doppler track");
        }
    }

    private static void motion(EchoSonar sonar, int rate, double speed) {
        sonar.reset();
        long intervalNanos = 430_000_000L;
        long start = 10_000_000_000L;
        EchoSonar.Estimate last = null;
        for (int i = 0; i < 8; i++) {
            int startup = 3800 + i * 211 + (i % 3 == 0 ? 807 : 0);
            double range = 1.68 + speed * intervalNanos * 1e-9 * i;
            long captureStart = start + i * intervalNanos - Math.round(startup * 1e9 / rate);
            last = sonar.analyze(capture(sonar, rate, startup, range, 140, 121 + i), captureStart);
            if (i >= 1) require(Math.abs(last.rangeMetres - range) < .020, "moving reflector range: " + last.rangeMetres);
            if (i < 7) require(Double.isNaN(last.dopplerHz), "Doppler needs an adequate slow-time window");
        }
        double targetHz = -2 * 19500 * speed / EchoSonar.SOUND_SPEED;
        require(last != null && Math.abs(last.dopplerHz - targetHz) < .35
                && Math.abs(last.radialMetresPerSecond - speed) < .004, "Doppler velocity: " + last.radialMetresPerSecond);
    }

    private static short[] capture(EchoSonar sonar, int rate, int direct, double range, int amplitude, int seed) {
        short[] result = new short[sonar.captureSamples()];
        Random noise = new Random(seed);
        for (int i = 0; i < result.length; i++) result[i] = (short) (noise.nextInt(39) - 19);
        add(result, rate, sonar.chirp().length, direct, 1400);
        if (amplitude > 0) add(result, rate, sonar.chirp().length, direct + 2 * range * rate / EchoSonar.SOUND_SPEED, amplitude);
        return result;
    }

    private static short[] noisyWall(EchoSonar sonar, int rate, int direct, int wallAmplitude, int seed) {
        return noisyWall(sonar, rate, direct, wallAmplitude, seed, 1400, 260);
    }

    private static short[] noisyWall(EchoSonar sonar, int rate, int direct, int wallAmplitude, int seed,
                                     int directAmplitude, int ringingAmplitude) {
        short[] signal = capture(sonar, rate, direct, 1, wallAmplitude, seed);
        if (directAmplitude != 1400) add(signal, rate, sonar.chirp().length, direct, directAmplitude - 1400);
        add(signal, rate, sonar.chirp().length, direct + 2 * .18 * rate / EchoSonar.SOUND_SPEED, ringingAmplitude);
        for (int i = 0; i < signal.length; i++) {
            double time = i / (double) rate;
            signal[i] += (short) Math.round(2600 * Math.sin(2 * Math.PI * 730 * time)
                    + 1800 * Math.sin(2 * Math.PI * 5000 * time) + 1100 * Math.sin(2 * Math.PI * 10800 * time)
                    + 8 * Math.sin(2 * Math.PI * 18670 * time) + 7 * Math.sin(2 * Math.PI * 20020 * time));
        }
        return signal;
    }

    private static void add(short[] signal, int rate, int size, double arrival, int amplitude) {
        double duration = size / (double) rate;
        for (int i = (int) Math.ceil(arrival); i <= arrival + size - 1; i++) {
            double index = i - arrival, time = index / rate;
            double envelope = .5 - .5 * Math.cos(2 * Math.PI * index / (size - 1));
            double phase = 2 * Math.PI * (18000 * time + 1500 * time * time / duration);
            signal[i] += (short) Math.round(amplitude * envelope * Math.cos(phase));
        }
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
