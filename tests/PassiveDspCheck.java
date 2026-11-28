// Yeapps code
package com.whalesense;

import java.util.Random;

public final class PassiveDspCheck {
    private static final int RATE = 48000, FRAMES = 4096;

    public static void main(String[] args) {
        checkDenoiser();
        checkStereo();
        System.out.println("PASS denoise and calibrated stereo delay checks");
    }

    private static void checkDenoiser() {
        short[] input = new short[RATE];
        Random noise = new Random(24);
        for (int i = 0; i < input.length; i++) {
            input[i] = (short) (3500 * sine(650, i) + 1900 * sine(6500, i) + noise.nextInt(1201) - 600);
        }
        short[] cleaned = input.clone();
        PassiveDsp.Denoiser denoiser = new PassiveDsp.Denoiser(RATE, cleaned.length, 140, 2600);
        denoiser.process(cleaned);
        double pass = amplitude(cleaned, 650), stop = amplitude(cleaned, 6500);
        check(pass > .90 * amplitude(input, 650), "retain the in-band call");
        check(stop < .08 * amplitude(input, 6500), "attenuate out-of-band interference");

        short[] noiseOnly = new short[RATE];
        for (int i = 0; i < noiseOnly.length; i++) noiseOnly[i] = (short) (noise.nextInt(1201) - 600);
        double before = rms(noiseOnly);
        new PassiveDsp.Denoiser(RATE, noiseOnly.length, 0, RATE / 2.0).process(noiseOnly);
        check(rms(noiseOnly) < .91 * before, "reduce white noise with a full-band setting");
        check(input != cleaned && input[20] != cleaned[20], "filter operated on the copied model window");
    }

    private static void checkStereo() {
        PassiveDsp.Tdoa stereo = new PassiveDsp.Tdoa(RATE, FRAMES, .18, 343.2, 0, 1);
        verify(stereo.estimate(recording(8, 8)), 8, .18, 343.2, "source to the right");
        verify(stereo.estimate(recording(-7, -7)), -7, .18, 343.2, "source to the left");
        PassiveDsp.Tdoa reversed = new PassiveDsp.Tdoa(RATE, FRAMES, .18, 343.2, 1, 0);
        verify(reversed.estimate(recording(8, 8)), -8, .18, 343.2, "reversed physical mapping");
        PassiveDsp.Tdoa underwater = new PassiveDsp.Tdoa(RATE, FRAMES, .15, 1480, 0, 1);
        verify(underwater.estimate(recording(2, 2)), 2, .15, 1480, "different sound speed");

        check(stereo.estimate(recording(7, -7)) == null, "reject changing delay");
        check(stereo.estimate(recording(44, 44)) == null, "reject out-of-geometry delay");
        check(stereo.estimate(new short[FRAMES * 2]) == null, "reject silence");
        Random random = new Random(84);
        short[] pair = new short[FRAMES * 2];
        for (int i = 0; i < pair.length; i++) pair[i] = (short) (random.nextInt(8001) - 4000);
        check(stereo.estimate(pair) == null, "reject unrelated channel noise");
        for (int i = 0; i < pair.length; i += 2) pair[i + 1] = (short) (pair[i] * .6);
        check(stereo.estimate(pair) == null, "reject duplicated mono even with channel gain");
        for (int i = 0; i < FRAMES; i++) {
            pair[2 * i] = (short) (4000 * sine(800, i - 7));
            pair[2 * i + 1] = (short) (4000 * sine(800, i));
        }
        check(stereo.estimate(pair) == null, "reject ambiguous single tone");
    }

    private static short[] recording(int first, int last) {
        Random random = new Random(76);
        short[] samples = new short[FRAMES + 128];
        for (int i = 0; i < samples.length; i++) samples[i] = (short) (random.nextInt(10001) - 5000);
        short[] stereo = new short[FRAMES * 2];
        for (int frame = 0; frame < FRAMES; frame++) {
            int shift = frame < FRAMES / 2 ? first : last;
            stereo[2 * frame] = samples[frame + 64 - shift];
            stereo[2 * frame + 1] = samples[frame + 64];
        }
        return stereo;
    }

    private static void verify(PassiveDsp.Bearing bearing, int samples, double spacing, double speed, String message) {
        double expected = Math.toDegrees(Math.asin(samples * speed / (RATE * spacing)));
        check(bearing != null && Math.abs(bearing.delaySeconds * RATE - samples) < .18
                && Math.abs(bearing.angleDegrees - expected) < 2 && bearing.confidence > .45, message);
    }

    private static double sine(int hz, int sample) { return Math.sin(2 * Math.PI * hz * sample / RATE); }

    private static double amplitude(short[] samples, int hz) {
        double r = 0, i = 0;
        for (int n = 0; n < samples.length; n++) {
            r += samples[n] * Math.cos(2 * Math.PI * hz * n / RATE);
            i += samples[n] * sine(hz, n);
        }
        return 2 * Math.hypot(r, i) / samples.length;
    }

    private static double rms(short[] samples) {
        double result = 0;
        for (short value : samples) result += (double) value * value;
        return Math.sqrt(result / samples.length);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
