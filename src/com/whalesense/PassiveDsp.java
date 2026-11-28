// Yeapps code
package com.whalesense;

import java.util.Arrays;

public final class PassiveDsp {
    private PassiveDsp() { }

    public static final class Denoiser {
        private final Fourier fft;
        private final int size, hop;
        private final double[] real, imaginary, window, band, noise;
        private final double[] framePower, rankedPower;
        private final float[] mixed, normalization;

        public Denoiser(int sampleRate, int maxSamples, double lowHz, double highHz) {
            if (sampleRate < 1000 || maxSamples < 1 || !Double.isFinite(lowHz) || !Double.isFinite(highHz)
                    || lowHz < 0 || highHz <= lowHz || highHz > sampleRate / 2.0) {
                throw new IllegalArgumentException("Invalid model audio band");
            }
            size = Math.max(256, Math.min(2048, fftSize(sampleRate / 32)));
            hop = size / 2;
            fft = new Fourier(size);
            real = new double[size];
            imaginary = new double[size];
            window = new double[size];
            band = new double[size / 2 + 1];
            noise = new double[band.length];
            framePower = new double[maxSamples / hop + 1];
            rankedPower = new double[framePower.length];
            mixed = new float[maxSamples];
            normalization = new float[maxSamples];
            for (int i = 0; i < size; i++) window[i] = Math.sin(Math.PI * (i + .5) / size);
            double step = (double) sampleRate / size;
            for (int bin = 0; bin < band.length; bin++) {
                double hz = bin * step;
                double highPass = lowHz == 0 ? 1 : unit((hz - lowHz) / step + .5);
                double lowPass = highHz == sampleRate / 2.0 ? 1 : unit((highHz - hz) / step + .5);
                band[bin] = highPass * lowPass;
            }
        }

        // Yeapps code: Process a copy. The original capture remains available to sonar and recording.
        public void process(short[] mono) {
            if (mono.length > mixed.length) throw new IllegalArgumentException("Window exceeds allocated size");
            Arrays.fill(mixed, 0, mono.length, 0);
            Arrays.fill(normalization, 0, mono.length, 0);
            profileNoise(mono);
            for (int start = -hop; start < mono.length; start += hop) {
                spectrum(mono, start);
                for (int bin = 0; bin < band.length; bin++) {
                    double power = power(real[bin], imaginary[bin]);
                    double gain = band[bin] * Math.sqrt(Math.max(.12, 1 - .85 * noise[bin] / Math.max(1, power)));
                    real[bin] *= gain;
                    imaginary[bin] *= gain;
                    int mirror = size - bin;
                    if (mirror < size && mirror != bin) {
                        real[mirror] *= gain;
                        imaginary[mirror] *= gain;
                    }
                }
                fft.transform(real, imaginary, true);
                for (int i = Math.max(0, -start); i < Math.min(size, mono.length - start); i++) {
                    mixed[start + i] += real[i] * window[i];
                    normalization[start + i] += window[i] * window[i];
                }
            }
            for (int i = 0; i < mono.length; i++) {
                long scaled = Math.round(mixed[i] / Math.max(.01, normalization[i]));
                mono[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, scaled));
            }
        }

        private void profileNoise(short[] mono) {
            Arrays.fill(noise, 0);
            int count = 0;
            for (int start = 0; start + size <= mono.length; start += hop) {
                double total = 0;
                for (int i = 0; i < size; i++) total += (double) mono[start + i] * mono[start + i];
                framePower[count] = rankedPower[count] = total;
                count++;
            }
            if (count < 5) return;
            Arrays.sort(rankedPower, 0, count);
            double quietest = rankedPower[count / 5];
            int used = 0;
            for (int frame = 0; frame < count; frame++) {
                if (framePower[frame] > quietest) continue;
                spectrum(mono, frame * hop);
                for (int bin = 0; bin < noise.length; bin++) noise[bin] += power(real[bin], imaginary[bin]);
                used++;
            }
            // Yeapps code: Limit subtraction at persistent narrow peaks to nearby broadband energy.
            for (int bin = 0; bin < noise.length; bin++) {
                int a = Math.max(0, bin - 7), b = Math.min(noise.length - 1, bin + 7);
                int c = Math.max(0, bin - 4), d = Math.min(noise.length - 1, bin + 4);
                real[bin] = Math.min(noise[bin], .4 * (noise[a] + noise[b] + noise[c] + noise[d])) / used;
            }
            System.arraycopy(real, 0, noise, 0, noise.length);
        }

        private void spectrum(short[] mono, int start) {
            Arrays.fill(real, 0);
            Arrays.fill(imaginary, 0);
            for (int i = Math.max(0, -start); i < Math.min(size, mono.length - start); i++) {
                real[i] = mono[start + i] * window[i];
            }
            fft.transform(real, imaginary, false);
        }
    }

    public static final class Bearing {
        public final double angleDegrees, delaySeconds, confidence;

        Bearing(double angleDegrees, double delaySeconds, double confidence) {
            this.angleDegrees = angleDegrees;
            this.delaySeconds = delaySeconds;
            this.confidence = confidence;
        }
    }

    public static final class Tdoa {
        private final int sampleRate, frames, half, left, right, fftSize, firstBin, lastBin;
        private final double maxLag;
        private final Fourier fft;
        private final double[] leftReal, leftImaginary, rightReal, rightImaginary, window;
        private double lag, quality;

        public Tdoa(int sampleRate, int frames, double micSpacingMetres, double soundSpeedMetresPerSecond,
                    int leftChannel, int rightChannel) {
            if (sampleRate < 1000 || frames < 128 || frames > 32768 || (frames & 1) != 0
                    || !Double.isFinite(micSpacingMetres) || micSpacingMetres <= 0
                    || !Double.isFinite(soundSpeedMetresPerSecond) || soundSpeedMetresPerSecond <= 0
                    || (leftChannel != 0 && leftChannel != 1) || rightChannel != 1 - leftChannel) {
                throw new IllegalArgumentException("Calibrated stereo pair required");
            }
            this.sampleRate = sampleRate;
            this.frames = frames;
            left = leftChannel;
            right = rightChannel;
            half = frames / 2;
            maxLag = sampleRate * micSpacingMetres / soundSpeedMetresPerSecond;
            fftSize = fftSize(frames);
            firstBin = Math.max(1, (int) Math.ceil(25.0 * fftSize / sampleRate));
            lastBin = Math.min(fftSize / 2 - 1, (int) (Math.min(12000, .46 * sampleRate) * fftSize / sampleRate));
            fft = new Fourier(fftSize);
            leftReal = new double[fftSize];
            leftImaginary = new double[fftSize];
            rightReal = new double[fftSize];
            rightImaginary = new double[fftSize];
            window = new double[half];
            for (int i = 0; i < half; i++) window[i] = .5 - .5 * Math.cos(2 * Math.PI * i / (half - 1));
        }

        // Yeapps code: A single calibrated pair measures a lateral angle. Its front/back mirror is unresolved.
        public Bearing estimate(short[] interleavedStereo) {
            if (interleavedStereo.length != 2 * frames) throw new IllegalArgumentException("Wrong stereo frame count");
            if (maxLag < 1.25 || maxLag >= half / 4.0 || !correlate(interleavedStereo, 0)) return null;
            double firstLag = lag, firstQuality = quality;
            if (!correlate(interleavedStereo, half)) return null;
            double tolerance = Math.max(.6, .035 * maxLag);
            if (Math.abs(lag - firstLag) > tolerance) return null;
            double average = (firstLag + lag) / 2;
            if (Math.abs(average) > maxLag) return null;
            double angle = Math.toDegrees(Math.asin(average / maxLag));
            double stability = 1 - .35 * Math.abs(lag - firstLag) / tolerance;
            return new Bearing(angle, average / sampleRate, Math.min(quality, firstQuality) * stability);
        }

        private boolean correlate(short[] stereo, int offset) {
            double lMean = 0, rMean = 0;
            int clipped = 0;
            for (int i = 0; i < half; i++) {
                int base = (offset + i) * 2;
                int l = stereo[base + left], r = stereo[base + right];
                lMean += l;
                rMean += r;
                if (Math.abs(l) > 32000 || Math.abs(r) > 32000) clipped++;
            }
            if (clipped > half / 16) return false;
            lMean /= half;
            rMean /= half;
            Arrays.fill(leftReal, 0);
            Arrays.fill(leftImaginary, 0);
            Arrays.fill(rightReal, 0);
            Arrays.fill(rightImaginary, 0);
            double lEnergy = 0, rEnergy = 0, dot = 0;
            for (int i = 0; i < half; i++) {
                int base = (offset + i) * 2;
                double l = stereo[base + left] - lMean, r = stereo[base + right] - rMean;
                lEnergy += l * l;
                rEnergy += r * r;
                dot += l * r;
                leftReal[i] = l * window[i];
                rightReal[i] = r * window[i];
            }
            double lowerEnergy = Math.min(lEnergy, rEnergy), higherEnergy = Math.max(lEnergy, rEnergy);
            if (lowerEnergy < half * 16 || lowerEnergy * 36 < higherEnergy
                    || dot * dot >= .9998 * lEnergy * rEnergy) return false;
            fft.transform(leftReal, leftImaginary, false);
            fft.transform(rightReal, rightImaginary, false);
            int usableBins = whitenCrossSpectrum();
            if (usableBins < 12) return false;
            fft.transform(leftReal, leftImaginary, true);
            int limit = (int) Math.ceil(maxLag);
            double peak = -1;
            int best = 0;
            for (int shift = -limit; shift <= limit; shift++) {
                double value = atLag(shift);
                if (value > peak) { peak = value; best = shift; }
            }
            double concentration = peak * fftSize / (2 * usableBins);
            if (concentration < .30) return false;
            double side = 0;
            for (int shift = -limit; shift <= limit; shift++) {
                if (Math.abs(shift - best) > 3) side = Math.max(side, atLag(shift));
            }
            double contrast = 1 - side / peak;
            if (contrast < .22) return false;
            double before = atLag(best - 1), after = atLag(best + 1);
            double curve = before - 2 * peak + after;
            lag = best + (curve < -1e-12 ? Math.max(-.5, Math.min(.5, .5 * (before - after) / curve)) : 0);
            if (Math.abs(lag) > maxLag + .10) return false;
            double coherent = alignedCorrelation(stereo, offset, lMean, rMean);
            if (coherent < .38) return false;
            quality = unit(Math.min(concentration, coherent) * contrast);
            return true;
        }

        private int whitenCrossSpectrum() {
            double leftMax = 0, rightMax = 0;
            for (int i = firstBin; i <= lastBin; i++) {
                leftMax = Math.max(leftMax, power(leftReal[i], leftImaginary[i]));
                rightMax = Math.max(rightMax, power(rightReal[i], rightImaginary[i]));
            }
            int count = 0;
            for (int i = 0; i <= fftSize / 2; i++) {
                double real = 0, imag = 0;
                if (i >= firstBin && i <= lastBin) {
                    double lr = leftReal[i], li = leftImaginary[i], rr = rightReal[i], ri = rightImaginary[i];
                    double lp = power(lr, li), rp = power(rr, ri);
                    if (lp > leftMax * .001 && rp > rightMax * .001) {
                        double scale = 1 / Math.sqrt(lp * rp);
                        real = (lr * rr + li * ri) * scale;
                        imag = (li * rr - lr * ri) * scale;
                        count++;
                    }
                }
                leftReal[i] = real;
                leftImaginary[i] = imag;
                int mirror = fftSize - i;
                if (mirror < fftSize && mirror != i) {
                    leftReal[mirror] = real;
                    leftImaginary[mirror] = -imag;
                }
            }
            return count;
        }

        private double alignedCorrelation(short[] stereo, int offset, double lMean, double rMean) {
            double lEnergy = 0, rEnergy = 0, dot = 0;
            int trim = (int) Math.ceil(Math.abs(lag)) + 1;
            for (int i = trim; i < half - trim; i++) {
                double position = i - lag;
                int start = (int) position;
                double blend = position - start;
                double l = stereo[(offset + i) * 2 + left] - lMean;
                int base = (offset + start) * 2 + right;
                double r = stereo[base] * (1 - blend) + stereo[base + 2] * blend - rMean;
                lEnergy += l * l;
                rEnergy += r * r;
                dot += l * r;
            }
            return dot / Math.sqrt(Math.max(1, lEnergy * rEnergy));
        }

        private double atLag(int time) { return leftReal[time < 0 ? fftSize + time : time]; }
    }

    private static int fftSize(int minimum) { return Integer.highestOneBit(minimum - 1) << 1; }
    private static double power(double real, double imaginary) { return real * real + imaginary * imaginary; }
    private static double unit(double value) { return Math.max(0, Math.min(1, value)); }

    private static final class Fourier {
        private final int size;
        private final int[] reverse;
        private final double[] cosine, sine;

        Fourier(int size) {
            this.size = size;
            reverse = new int[size];
            cosine = new double[size / 2];
            sine = new double[size / 2];
            int bits = Integer.numberOfTrailingZeros(size);
            for (int i = 0; i < size; i++) reverse[i] = Integer.reverse(i) >>> (32 - bits);
            for (int i = 0; i < cosine.length; i++) {
                double angle = 2 * Math.PI * i / size;
                cosine[i] = Math.cos(angle);
                sine[i] = Math.sin(angle);
            }
        }

        void transform(double[] real, double[] imaginary, boolean inverse) {
            for (int i = 0; i < size; i++) {
                int j = reverse[i];
                if (j <= i) continue;
                double r = real[i], im = imaginary[i];
                real[i] = real[j];
                imaginary[i] = imaginary[j];
                real[j] = r;
                imaginary[j] = im;
            }
            for (int span = 2; span <= size; span *= 2) {
                int half = span / 2, twiddle = size / span;
                for (int base = 0; base < size; base += span) {
                    for (int i = 0, t = 0; i < half; i++, t += twiddle) {
                        int a = base + i, b = a + half;
                        double c = cosine[t], s = inverse ? sine[t] : -sine[t];
                        double r = real[b] * c - imaginary[b] * s;
                        double im = real[b] * s + imaginary[b] * c;
                        real[b] = real[a] - r;
                        imaginary[b] = imaginary[a] - im;
                        real[a] += r;
                        imaginary[a] += im;
                    }
                }
            }
            if (inverse) {
                for (int i = 0; i < size; i++) {
                    real[i] /= size;
                    imaginary[i] /= size;
                }
            }
        }
    }
}
