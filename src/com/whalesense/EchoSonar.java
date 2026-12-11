// Yeapps code
package com.whalesense;

import java.util.Arrays;

final class EchoSonar {
    static final double SOUND_SPEED = 343.2;
    private static final double MIN_RANGE = .45, MAX_RANGE = 5.0;
    private static final double RANGE_GATE = .075, MAX_TRACK_GAP = 3;
    private static final double CENTER_FREQUENCY = 19500;
    private static final int BURSTS = 8, DOPPLER_BINS = 32;
    private static final int FILTER_RADIUS = 32;
    private static final int MAPPING_PEAKS = 8;
    private static final double MAPPING_SEPARATION = .055;
    private static final double[] NO_MAPPING_RANGES = new double[0];

    static final class Estimate {
        final boolean directHeard;
        final double rangeMetres, dopplerHz, radialMetresPerSecond;
        final double directAmplitude, candidateRangeMetres, candidateSnrDb;
        final int compatibleReturns;
        final long measuredNanos;
        final double[] mappingRanges;

        Estimate(boolean directHeard, double rangeMetres, double dopplerHz, double radialMetresPerSecond,
                 double directAmplitude, double candidateRangeMetres, double candidateSnrDb, int compatibleReturns) {
            this(directHeard, rangeMetres, dopplerHz, radialMetresPerSecond, directAmplitude,
                    candidateRangeMetres, candidateSnrDb, compatibleReturns, 0);
        }

        Estimate(boolean directHeard, double rangeMetres, double dopplerHz, double radialMetresPerSecond,
                 double directAmplitude, double candidateRangeMetres, double candidateSnrDb, int compatibleReturns,
                 long measuredNanos) {
            this(directHeard, rangeMetres, dopplerHz, radialMetresPerSecond, directAmplitude,
                    candidateRangeMetres, candidateSnrDb, compatibleReturns, measuredNanos, NO_MAPPING_RANGES);
        }

        private Estimate(boolean directHeard, double rangeMetres, double dopplerHz, double radialMetresPerSecond,
                         double directAmplitude, double candidateRangeMetres, double candidateSnrDb, int compatibleReturns,
                         long measuredNanos, double[] mappingRanges) {
            this.directHeard = directHeard;
            this.rangeMetres = rangeMetres;
            this.dopplerHz = dopplerHz;
            this.radialMetresPerSecond = radialMetresPerSecond;
            this.directAmplitude = directAmplitude;
            this.candidateRangeMetres = candidateRangeMetres;
            this.candidateSnrDb = candidateSnrDb;
            this.compatibleReturns = compatibleReturns;
            this.measuredNanos = measuredNanos;
            this.mappingRanges = mappingRanges;
        }
    }

    private final int sampleRate, maxDirect, firstEcho, lastEcho, peakShoulder, noiseStep;
    private final int pairSpacing;
    private final boolean shortBurst;
    private final short[] chirp, playback;
    private final double[] templateReal, templateImaginary, real, imaginary, sampleEnergy;
    private final double templateEnergy, relativeEchoFloor;
    private final double[] band = new double[FILTER_RADIUS + 1], noise = new double[64];
    private final double[] filtered, waveformReal, waveformImaginary, fittedReal, fittedImaginary;
    private final double[] times = new double[BURSTS], ranges = new double[BURSTS];
    private final double[] phaseReal = new double[BURSTS], phaseImaginary = new double[BURSTS];
    private final double[] slowReal = new double[DOPPLER_BINS], slowImaginary = new double[DOPPLER_BINS];
    private final int[] mappingPeaks = new int[MAPPING_PEAKS];
    private boolean mappingEnabled;
    private int next, count;
    private long timeOrigin;
    private double pendingTime = Double.NaN, pendingRange, pendingReal, pendingImaginary;

    EchoSonar(int sampleRate) {
        this(sampleRate, false);
    }

    EchoSonar(int sampleRate, boolean shortBurst) {
        this(sampleRate, shortBurst, false);
    }

    static EchoSonar forWalk(int sampleRate) { return new EchoSonar(sampleRate, true, true); }

    private EchoSonar(int sampleRate, boolean shortBurst, boolean paired) {
        if (sampleRate != 44100 && sampleRate != 48000) throw new IllegalArgumentException("44.1 or 48 kHz required");
        this.sampleRate = sampleRate;
        this.shortBurst = shortBurst;
        relativeEchoFloor = shortBurst ? .0035 : .006;
        chirp = new short[(int) Math.round(sampleRate * (shortBurst ? .004 : .012))];
        pairSpacing = paired ? (int) Math.round(sampleRate * .05) : 0;
        int capture = (int) Math.ceil(sampleRate * .36);
        maxDirect = (int) Math.floor(sampleRate * .27);
        firstEcho = (int) Math.ceil(2 * MIN_RANGE * sampleRate / SOUND_SPEED);
        lastEcho = (int) Math.floor(2 * MAX_RANGE * sampleRate / SOUND_SPEED);
        peakShoulder = (int) Math.ceil(sampleRate * .0015);
        noiseStep = (int) Math.ceil(sampleRate * .0008);
        int fftSize = 1;
        while (fftSize < capture + chirp.length) fftSize <<= 1;
        templateReal = new double[fftSize];
        templateImaginary = new double[fftSize];
        real = new double[fftSize];
        imaginary = new double[fftSize];
        filtered = new double[capture];
        sampleEnergy = new double[capture + 1];
        waveformReal = new double[chirp.length];
        waveformImaginary = new double[chirp.length];
        fittedReal = new double[chirp.length];
        fittedImaginary = new double[chirp.length];
        double low = 17400.0 / sampleRate, high = 21700.0 / sampleRate;
        band[0] = 2 * (high - low);
        for (int i = 1; i <= FILTER_RADIUS; i++) {
            double angle = Math.PI * i / FILTER_RADIUS;
            double window = .42 + .5 * Math.cos(angle) + .08 * Math.cos(2 * angle);
            band[i] = window * (Math.sin(2 * Math.PI * high * i) - Math.sin(2 * Math.PI * low * i)) / (Math.PI * i);
        }
        makeWaveform(0);
        double energy = 0;
        for (int i = 0; i < chirp.length; i++) {
            chirp[i] = (short) Math.round((shortBurst ? 8192 : 4096) * waveformReal[i]);
            templateReal[i] = bandTemplate(waveformReal, i);
            templateImaginary[i] = bandTemplate(waveformImaginary, i);
            energy += .5 * (templateReal[i] * templateReal[i] + templateImaginary[i] * templateImaginary[i]);
        }
        templateEnergy = energy;
        transform(templateReal, templateImaginary, false);
        playback = paired ? new short[pairSpacing + chirp.length] : chirp;
        if (paired) {
            System.arraycopy(chirp, 0, playback, 0, chirp.length);
            System.arraycopy(chirp, 0, playback, pairSpacing, chirp.length);
        }
    }

    short[] chirp() { return playback; }
    int captureSamples() { return sampleEnergy.length - 1; }

    synchronized void mappingCandidates(boolean enabled) {
        mappingEnabled = enabled && shortBurst && pairSpacing == 0;
    }

    synchronized void reset() {
        count = 0;
        next = 0;
        pendingTime = Double.NaN;
    }

    private boolean modelEnabled;
    private float[] modelProfile;

    void enableModel() { modelEnabled = sampleRate == EchoNet022.RATE; }

    float[] modelProfile() { return modelProfile; }

    synchronized Estimate analyze(short[] pcm, long captureStartNanos) {
        modelProfile = null;
        if (pcm.length < captureSamples()) {
            reset();
            return unavailable(false, Double.NaN, 0);
        }
        filter(pcm);
        correlate();
        int direct = findDirect();
        if (direct < 0) {
            reset();
            return unavailable(false, Double.NaN, 0);
        }
        double directReal = real[direct], directImaginary = imaginary[direct];
        double directPower = power(direct), directAmplitude = Math.sqrt(directPower) / templateEnergy;
        double directFraction = refine(direct);
        if (pairSpacing != 0) return analyzePair(direct, directPower, captureStartNanos);
        subtractChirp(direct, directFraction);
        subtractNearField(direct, directPower);
        if (modelEnabled) {
            modelProfile = new float[EchoNet022.BINS];
            double scale = Math.sqrt(directPower);
            for (int i = 0; i < modelProfile.length; i++) {
                modelProfile[i] = EchoNet022.normalize(Math.sqrt(power(direct + EchoNet022.FIRST_BIN + i)), scale);
            }
        }
        if (mappingEnabled) blankDirectWindow(direct);
        correlate();
        double noisePower = estimateNoise(direct);
        double[] mapping = mappingEnabled ? mappingRanges(direct, directFraction, directPower, noisePower) : NO_MAPPING_RANGES;
        long matchedTime = sampleTime(captureStartNanos, direct + directFraction);
        double when = (captureStartNanos - timeOrigin) * 1e-9 + direct / (double) sampleRate;
        if (count > 0) {
            double elapsed = when - times[recent(1)];
            if (elapsed <= 0 || elapsed > MAX_TRACK_GAP) reset();
        }
        if (count == 0) {
            timeOrigin = captureStartNanos;
            when = direct / (double) sampleRate;
        }
        double expectedRange = predictRange(when);
        int echo = findEcho(direct, directFraction, directPower, noisePower, expectedRange);
        if (echo < 0) {
            pendingTime = Double.NaN;
            int rejected = strongestRejected(direct, noisePower);
            return new Estimate(true, Double.NaN, Double.NaN, Double.NaN, directAmplitude,
                    rejected < 0 ? Double.NaN : rangeAt(direct, directFraction, rejected),
                    rejected < 0 ? Double.NaN : snrAt(rejected, noisePower), 0, mappingEnabled ? matchedTime : 0, mapping);
        }

        double range = rangeAt(direct, directFraction, echo);
        double snr = snrAt(echo, noisePower);
        double relativeReal = real[echo] * directReal + imaginary[echo] * directImaginary;
        double relativeImaginary = imaginary[echo] * directReal - real[echo] * directImaginary;
        double magnitude = Math.hypot(relativeReal, relativeImaginary);
        // Yeapps code: Use one common carrier reference. Matching at each peak alone removes its delay phase.
        double angle = -2 * Math.PI * CENTER_FREQUENCY * (echo - direct) / sampleRate;
        double echoReal = (relativeReal * Math.cos(angle) - relativeImaginary * Math.sin(angle)) / magnitude;
        double echoImaginary = (relativeReal * Math.sin(angle) + relativeImaginary * Math.cos(angle)) / magnitude;
        if (Math.abs(range - expectedRange) > RANGE_GATE) {
            double pendingElapsed = when - pendingTime;
            if (count < 2) {
                reset();
            } else if (pendingElapsed > 0 && pendingElapsed <= MAX_TRACK_GAP
                    && Math.abs(range - pendingRange) <= RANGE_GATE) {
                double firstTime = pendingTime;
                reset();
                remember(firstTime, pendingRange, pendingReal, pendingImaginary);
            } else {
                pendingTime = when;
                pendingRange = range;
                pendingReal = echoReal;
                pendingImaginary = echoImaginary;
                return new Estimate(true, Double.NaN, Double.NaN, Double.NaN, directAmplitude, range, snr, 1,
                        mappingEnabled ? matchedTime : 0, mapping);
            }
        }
        pendingTime = Double.NaN;
        remember(when, range, echoReal, echoImaginary);
        double doppler = count == BURSTS ? doppler() : Double.NaN;
        return new Estimate(true, count >= 2 ? range : Double.NaN, doppler,
                -doppler * SOUND_SPEED / (2 * CENTER_FREQUENCY), directAmplitude, range, snr, count,
                matchedTime, mapping);
    }

    private Estimate analyzePair(int earliest, double earlyPower, long captureStart) {
        int tolerance = (int) Math.ceil(sampleRate * .0012);
        int direct = earliest, nextDirect = -1;
        for (; direct <= maxDirect && nextDirect < 0; direct++) {
            if (power(direct) < .07 * earlyPower || !crediblePeak(direct, .36, 8 * templateEnergy)) continue;
            int expected = direct + pairSpacing;
            double nextPower = .045 * Math.max(earlyPower, power(direct));
            for (int sample = expected - tolerance; sample <= expected + tolerance; sample++) {
                if (power(sample) > nextPower && crediblePeak(sample, .36, 8 * templateEnergy)) {
                    nextPower = power(sample);
                    nextDirect = sample;
                }
            }
        }
        if (nextDirect < 0) return unavailable(false, Math.sqrt(earlyPower) / templateEnergy, 0);
        direct--;
        double directPower = power(direct), nextPower = power(nextDirect);
        double amplitude = Math.sqrt(directPower) / templateEnergy;
        double fraction = refine(direct);
        double nextFraction = refine(nextDirect);
        subtractChirp(direct, fraction);
        subtractNearField(direct, directPower);
        subtractChirp(nextDirect, nextFraction);
        subtractNearField(nextDirect, nextPower);
        correlate();
        double noise = estimateNoise(direct), nextNoise = estimateNoise(nextDirect);
        int first = findEcho(direct, fraction, directPower, noise, Double.NaN);
        int second = findEcho(nextDirect, nextFraction, nextPower, nextNoise, Double.NaN);
        if (first < 0 || second < 0) return unavailable(true, amplitude, 0);
        double firstRange = rangeAt(direct, fraction, first), secondRange = rangeAt(nextDirect, nextFraction, second);
        double snr = Math.min(snrAt(first, noise), snrAt(second, nextNoise));
        if (Math.abs(firstRange - secondRange) > .10) {
            return new Estimate(true, Double.NaN, Double.NaN, Double.NaN, amplitude, firstRange, snr, 1);
        }
        double range = .5 * (firstRange + secondRange);
        return new Estimate(true, range, Double.NaN, Double.NaN, amplitude, range, snr, 2,
                sampleTime(captureStart, .5 * (direct + fraction + nextDirect + nextFraction)));
    }

    private long sampleTime(long start, double index) {
        return start + Math.round(index * 1e9 / sampleRate);
    }

    private int recent(int steps) {
        return (next + BURSTS - steps) % BURSTS;
    }

    private double predictRange(double when) {
        if (count == 0) return Double.NaN;
        int latest = recent(1), before = recent(2), oldest = recent(3);
        if (count == 1) return ranges[latest];
        double a = ranges[latest], b = ranges[before];
        if (count == 2) return .5 * (a + b);
        double c = ranges[oldest], elapsed = when - times[latest];
        double newerSpeed = (a - b) / (times[latest] - times[before]);
        double olderSpeed = (b - c) / (times[before] - times[oldest]);
        // Yeapps code: The recent median rejects isolated shifts. Extrapolate only with repeatable motion.
        if (elapsed <= 1 && Math.abs(a - b) >= .01 && Math.abs(b - c) >= .01
                && newerSpeed * olderSpeed > 0 && Math.abs(newerSpeed) <= .30 && Math.abs(olderSpeed) <= .30
                && Math.abs(newerSpeed - olderSpeed) <= .075) {
            return a + .5 * (newerSpeed + olderSpeed) * elapsed;
        }
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    private void remember(double when, double range, double echoReal, double echoImaginary) {
        phaseReal[next] = echoReal;
        phaseImaginary[next] = echoImaginary;
        ranges[next] = range;
        times[next] = when;
        next = (next + 1) % BURSTS;
        count = Math.min(count + 1, BURSTS);
    }

    private static Estimate unavailable(boolean directHeard, double directAmplitude, int compatibleReturns) {
        return new Estimate(directHeard, Double.NaN, Double.NaN, Double.NaN, directAmplitude,
                Double.NaN, Double.NaN, compatibleReturns);
    }

    private void filter(short[] pcm) {
        int length = captureSamples();
        for (int i = 0; i < length; i++) {
            double value = band[0] * pcm[i];
            int symmetric = Math.min(FILTER_RADIUS, Math.min(i, length - i - 1));
            for (int j = 1; j <= symmetric; j++) value += band[j] * (pcm[i - j] + pcm[i + j]);
            for (int j = symmetric + 1; j <= FILTER_RADIUS; j++) {
                if (i - j >= 0) value += band[j] * pcm[i - j];
                if (i + j < length) value += band[j] * pcm[i + j];
            }
            filtered[i] = value;
        }
    }

    private void correlate() {
        System.arraycopy(filtered, 0, real, 0, filtered.length);
        Arrays.fill(real, filtered.length, real.length, 0);
        Arrays.fill(imaginary, 0);
        for (int i = 0; i < filtered.length; i++) sampleEnergy[i + 1] = sampleEnergy[i] + filtered[i] * filtered[i];
        transform(real, imaginary, false);
        for (int i = 0; i < real.length; i++) {
            double a = real[i], b = imaginary[i];
            real[i] = a * templateReal[i] + b * templateImaginary[i];
            imaginary[i] = b * templateReal[i] - a * templateImaginary[i];
        }
        transform(real, imaginary, true);
    }

    private void makeWaveform(double offset) {
        double duration = chirp.length / (double) sampleRate;
        for (int i = 0; i < chirp.length; i++) {
            double index = i - offset;
            if (index < 0 || index > chirp.length - 1) {
                waveformReal[i] = waveformImaginary[i] = 0;
                continue;
            }
            double time = index / sampleRate;
            double envelope = .5 - .5 * Math.cos(2 * Math.PI * index / (chirp.length - 1));
            double phase = 2 * Math.PI * (18000 * time + 1500 * time * time / duration);
            waveformReal[i] = envelope * Math.cos(phase);
            waveformImaginary[i] = envelope * Math.sin(phase);
        }
    }

    private void subtractChirp(int at, double offset) {
        makeWaveform(offset);
        double realProduct = 0, imaginaryProduct = 0, realEnergy = 0, imaginaryEnergy = 0, cross = 0;
        for (int i = 0; i < chirp.length; i++) {
            double fittedI = fittedReal[i] = bandTemplate(waveformReal, i);
            double fittedQ = fittedImaginary[i] = bandTemplate(waveformImaginary, i);
            double value = filtered[at + i];
            realProduct += value * fittedI;
            imaginaryProduct += value * fittedQ;
            realEnergy += fittedI * fittedI;
            imaginaryEnergy += fittedQ * fittedQ;
            cross += fittedI * fittedQ;
        }
        double determinant = realEnergy * imaginaryEnergy - cross * cross;
        if (determinant <= 0) return;
        double gainI = (realProduct * imaginaryEnergy - imaginaryProduct * cross) / determinant;
        double gainQ = (imaginaryProduct * realEnergy - realProduct * cross) / determinant;
        for (int i = 0; i < chirp.length; i++) filtered[at + i] -= gainI * fittedReal[i] + gainQ * fittedImaginary[i];
    }

    private void subtractNearField(int direct, double directPower) {
        int peak = -1;
        double strongest = Math.max(4 * templateEnergy * templateEnergy, .000625 * directPower);
        for (int i = direct + peakShoulder / 2; i < direct + firstEcho - peakShoulder / 4; i++) {
            double strength = localPower(i);
            if (strength > strongest) { strongest = strength; peak = i; }
        }
        if (peak < 0) return;
        double left = localPower(peak - 1), right = localPower(peak + 1);
        double divisor = 2 * (2 * strongest - left - right);
        if (left <= strongest && right <= strongest && divisor > 0) subtractChirp(peak, (right - left) / divisor);
    }

    private double localPower(int at) {
        double i = 0, q = 0;
        for (int n = 0; n < chirp.length; n++) {
            double value = filtered[at + n];
            i += value * fittedReal[n];
            q += value * fittedImaginary[n];
        }
        return i * i + q * q;
    }

    private double bandTemplate(double[] waveform, int at) {
        double result = band[0] * waveform[at];
        for (int i = 1; i <= FILTER_RADIUS; i++) {
            if (at - i >= 0) result += band[i] * waveform[at - i];
            if (at + i < waveform.length) result += band[i] * waveform[at + i];
        }
        return result;
    }

    private int findDirect() {
        double strongest = 0;
        for (int i = 0; i <= maxDirect; i++) {
            if (crediblePeak(i, .42, 8 * templateEnergy)) strongest = Math.max(strongest, power(i));
        }
        for (int i = 0; i <= maxDirect; i++) {
            if (power(i) >= .0625 * strongest && crediblePeak(i, .42, 8 * templateEnergy)) return i;
        }
        return -1;
    }

    private double estimateNoise(int direct) {
        int bins = 0;
        for (int i = direct + firstEcho; i <= direct + lastEcho; i += noiseStep) noise[bins++] = power(i);
        Arrays.sort(noise, 0, bins);
        return noise[bins / 2];
    }

    private void blankDirectWindow(int direct) {
        // Yeapps code: After subtracting the fitted pulse, mute the residual before any supported return can arrive.
        int afterBlank = direct + firstEcho;
        int taper = Math.min(peakShoulder / 4, firstEcho);
        int zeroUntil = afterBlank - taper;
        Arrays.fill(filtered, 0, zeroUntil, 0);
        for (int i = zeroUntil; i < afterBlank; i++) {
            filtered[i] *= (i - zeroUntil) / (double) taper;
        }
    }

    private double[] mappingRanges(int direct, double directFraction, double directPower, double noisePower) {
        double floor = Math.max(Math.max(1.6 * templateEnergy, relativeEchoFloor * Math.sqrt(directPower)),
                3.8 * Math.sqrt(noisePower));
        int separation = (int) Math.ceil(2 * MAPPING_SEPARATION * sampleRate / SOUND_SPEED);
        int peaks = 0;
        while (peaks < MAPPING_PEAKS) {
            int best = -1;
            double strength = 0;
            for (int i = direct + firstEcho; i <= direct + lastEcho; i++) {
                if (power(i) <= strength || !crediblePeak(i, .24, floor)) continue;
                boolean independent = true;
                for (int prior = 0; prior < peaks; prior++) {
                    if (Math.abs(mappingPeaks[prior] - i) >= separation) continue;
                    independent = false;
                    break;
                }
                if (!independent) continue;
                double range = rangeAt(direct, directFraction, i);
                if (range < MIN_RANGE || range > MAX_RANGE) continue;
                strength = power(i);
                best = i;
            }
            if (best < 0) break;
            mappingPeaks[peaks++] = best;
        }
        if (peaks == 0) return NO_MAPPING_RANGES;
        double[] distances = new double[peaks];
        for (int i = 0; i < peaks; i++) distances[i] = rangeAt(direct, directFraction, mappingPeaks[i]);
        Arrays.sort(distances);
        return distances;
    }

    private int findEcho(int direct, double directFraction, double directPower, double noisePower, double expectedRange) {
        double floor = Math.max(Math.max(1.4 * templateEnergy, relativeEchoFloor * Math.sqrt(directPower)),
                3.4 * Math.sqrt(noisePower));
        double strongest = 0, strongestCompatible = 0;
        int best = -1, compatible = -1;
        for (int i = direct + firstEcho; i <= direct + lastEcho; i++) {
            if (!crediblePeak(i, .19, floor)) continue;
            double energy = power(i);
            if (energy > strongest) { strongest = energy; best = i; }
            if (energy > strongestCompatible && Math.abs(rangeAt(direct, directFraction, i) - expectedRange) <= RANGE_GATE) {
                strongestCompatible = energy;
                compatible = i;
            }
        }
        return compatible >= 0 && strongestCompatible >= .12 * strongest ? compatible : best;
    }

    private int strongestRejected(int direct, double noisePower) {
        double strongest = Math.max(.12 * templateEnergy * templateEnergy, 2 * noisePower);
        int best = -1;
        for (int i = direct + firstEcho; i <= direct + lastEcho; i++) {
            double energy = power(i);
            if (energy > strongest && energy > power(i - 1) && energy >= power(i + 1)) {
                strongest = energy;
                best = i;
            }
        }
        return best;
    }

    private double rangeAt(int direct, double directFraction, int echo) {
        return (echo + refine(echo) - direct - directFraction) * SOUND_SPEED / (2 * sampleRate);
    }

    private double snrAt(int echo, double noisePower) { return 10 * Math.log10(power(echo) / Math.max(1, noisePower)); }

    private boolean crediblePeak(int at, double match, double minimum) {
        double peak = power(at);
        if (peak < minimum * minimum || (at > 0 && peak <= power(at - 1)) || peak < power(at + 1)) return false;
        double energy = sampleEnergy[at + chirp.length] - sampleEnergy[at];
        if (energy <= 0 || peak < match * match * templateEnergy * energy) return false;
        // Yeapps code: A tone or a chirp lobe close to a larger peak does not give an independent arrival.
        return peak > 1.7 * Math.min(power(Math.max(0, at - peakShoulder)), power(at + peakShoulder));
    }

    private double power(int i) { return real[i] * real[i] + imaginary[i] * imaginary[i]; }

    private double refine(int at) {
        if (at == 0) return 0;
        double left = power(at - 1), middle = power(at), right = power(at + 1);
        double divisor = 2 * (2 * middle - left - right);
        return divisor > 0 ? (right - left) / divisor : 0;
    }

    private double doppler() {
        double duration = times[(next + BURSTS - 1) % BURSTS] - times[next];
        if (!(duration > 0)) return Double.NaN;
        double spacing = duration / (BURSTS - 1), mean = duration / 2;
        double timeRange = 0, timeVariance = 0, jitter = 0;
        for (int i = 0; i < BURSTS; i++) {
            int at = (next + i) % BURSTS;
            double elapsed = times[at] - times[next];
            timeRange += (elapsed - mean) * (ranges[at] - ranges[next]);
            timeVariance += (elapsed - mean) * elapsed;
            jitter = Math.max(jitter, Math.abs(elapsed - spacing * i));
        }
        if (!(timeVariance > 0) || jitter > .15 * spacing) return Double.NaN;
        double expected = -2 * CENTER_FREQUENCY * timeRange / (SOUND_SPEED * timeVariance);
        if (jitter * Math.abs(expected) > .14) return Double.NaN;

        Arrays.fill(slowReal, 0);
        Arrays.fill(slowImaginary, 0);
        double weightSum = 0;
        for (int i = 0; i < BURSTS; i++) {
            double weight = .5 - .5 * Math.cos(2 * Math.PI * i / (BURSTS - 1));
            int at = (next + i) % BURSTS;
            slowReal[i] = weight * phaseReal[at];
            slowImaginary[i] = weight * phaseImaginary[at];
            weightSum += weight;
        }
        transform(slowReal, slowImaginary, false);
        int peak = 0;
        for (int i = 1; i < DOPPLER_BINS; i++) if (slowPower(i) > slowPower(peak)) peak = i;
        if (slowPower(peak) < .60 * weightSum * weightSum) return Double.NaN;
        int signedBin = peak < DOPPLER_BINS / 2 ? peak : peak - DOPPLER_BINS;
        double folded = signedBin / (DOPPLER_BINS * spacing);
        // Yeapps code: The coarse range slope selects the Doppler alias; the phase FFT refines it.
        double cycles = (expected - folded) * spacing;
        double alias = Math.rint(cycles);
        return Math.abs(cycles - alias) <= .35 ? folded + alias / spacing : Double.NaN;
    }

    private double slowPower(int i) { return slowReal[i] * slowReal[i] + slowImaginary[i] * slowImaginary[i]; }

    private static void transform(double[] real, double[] imaginary, boolean inverse) {
        int size = real.length;
        for (int i = 1, reverse = 0; i < size; i++) {
            int bit = size >> 1;
            while ((reverse & bit) != 0) { reverse ^= bit; bit >>= 1; }
            reverse ^= bit;
            if (i < reverse) {
                double held = real[i]; real[i] = real[reverse]; real[reverse] = held;
                held = imaginary[i]; imaginary[i] = imaginary[reverse]; imaginary[reverse] = held;
            }
        }
        for (int length = 2; length <= size; length <<= 1) {
            double angle = (inverse ? 2 : -2) * Math.PI / length;
            double stepReal = Math.cos(angle), stepImaginary = Math.sin(angle);
            for (int start = 0; start < size; start += length) {
                double wReal = 1, wImaginary = 0;
                for (int i = start; i < start + length / 2; i++) {
                    int pair = i + length / 2;
                    double a = wReal * real[pair] - wImaginary * imaginary[pair];
                    double b = wReal * imaginary[pair] + wImaginary * real[pair];
                    real[pair] = real[i] - a;
                    imaginary[pair] = imaginary[i] - b;
                    real[i] += a;
                    imaginary[i] += b;
                    double nextReal = wReal * stepReal - wImaginary * stepImaginary;
                    wImaginary = wReal * stepImaginary + wImaginary * stepReal;
                    wReal = nextReal;
                }
            }
        }
        if (inverse) for (int i = 0; i < size; i++) { real[i] /= size; imaginary[i] /= size; }
    }
}
