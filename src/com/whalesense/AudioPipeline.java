// Yeapps code
package com.whalesense;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Process;
import com.eluga.wavelab.LiveSoundIdentifier;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

final class AudioPipeline implements AutoCloseable {
    interface Listener {
        void input(int rate, int channels, boolean raw, boolean effectsOff);
        void model(String state, List<OfflineClassifier.Detection> labels, double db, boolean clipped, long endNanos);
        void bearing(PassiveDsp.Bearing estimate, String state);
        void echo(EchoSonar.Estimate estimate, String state, int session, long capturedNanos);
        void finished(String error);
    }

    private static final int BLOCK = 1024;
    private static final double SPEED_IN_AIR = 343.2;
    private static final long NANOS = 1_000_000_000L;
    private final Context context;
    private final AudioManager manager;
    private final Listener listener;
    private final boolean sonarOnly;
    private final Thread recorderThread;
    private final AtomicInteger sonarSession = new AtomicInteger();
    private final Object inputLock = new Object();
    private AudioRecord activeInput;
    private volatile boolean running = true, clean;
    private volatile Pair pair;

    AudioPipeline(Context context, Listener listener, boolean clean, double spacing, boolean swap, boolean sonarOnly) {
        this.context = context.getApplicationContext();
        this.manager = context.getSystemService(AudioManager.class);
        this.listener = listener;
        this.clean = clean;
        this.sonarOnly = sonarOnly;
        pair = new Pair(spacing, swap);
        recorderThread = new Thread(this::record, "WhaleSense capture");
    }

    void start() { recorderThread.start(); }
    void clean(boolean enabled) { clean = enabled; }
    void pair(double spacing, boolean swap) { pair = new Pair(spacing, swap); }
    int sonar(boolean enabled) { return sonar(enabled, false); }

    int sonar(boolean enabled, boolean walking) {
        return sonar(enabled, walking, false);
    }

    int sonar(boolean enabled, boolean mapping, boolean wallSweep) {
        int profile = !enabled ? 0 : wallSweep ? 7 : mapping ? 3 : 1;
        return sonarSession.updateAndGet(last -> (last & ~7) + 8 + profile);
    }

    @Override public void close() {
        if (!running) return;
        running = false;
        sonar(false);
        recorderThread.interrupt();
        new Thread(() -> {
            synchronized (inputLock) { if (activeInput != null) stopInput(activeInput); }
        }, "WhaleSense stop").start();
    }

    private void record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        AudioRecord input = null;
        AudioEffect[] effects = null;
        LiveSoundIdentifier classifier = null;
        DirectionWorker direction = null;
        EchoWorker echo = null;
        String error = null;
        try {
            Input config = open();
            input = config.record;
            effects = effects(input.getAudioSessionId());
            boolean effectsOff = disabled(effects);
            int rate = input.getSampleRate(), channels = input.getChannelCount();
            synchronized (inputLock) {
                if (!running) return;
                input.startRecording();
                if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("Mic unavailable");
                activeInput = input;
            }
            listener.input(rate, channels, config.raw, effectsOff);
            if (!sonarOnly) {
                classifier = new LiveSoundIdentifier(this::openClassifier, state -> {
                    if (state.equals("Identification unavailable") || state.equals("Retrying")) {
                        listener.model(state, null, Double.NaN, false, 0);
                    }
                });
                if (channels == 2) direction = new DirectionWorker(rate);
                else listener.bearing(null, "Mono input");
            }
            if (rate >= 44100) echo = new EchoWorker(rate);
            short[] raw = new short[BLOCK * channels], mono = sonarOnly ? null : new short[BLOCK];
            AudioTimestamp clock = new AudioTimestamp();
            long framesRead = 0;
            int filled = 0;
            while (running) {
                int read = input.read(raw, filled, raw.length - filled, AudioRecord.READ_BLOCKING);
                if (read < 0) throw new IllegalStateException("Mic read error " + read);
                if (read == 0) continue;
                filled += read;
                if (filled < raw.length) continue;
                long blockTime = System.nanoTime() - BLOCK * NANOS / rate;
                if (echo != null && (sonarSession.get() & 1) != 0
                        && input.getTimestamp(clock, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    long hardwareTime = clock.nanoTime + (framesRead - clock.framePosition) * NANOS / rate;
                    if (Math.abs(hardwareTime - blockTime) < 250_000_000L) blockTime = hardwareTime;
                }
                framesRead += BLOCK;
                if (echo != null) echo.offer(raw, channels, blockTime);
                if (direction != null) direction.offer(raw);
                if (classifier != null) {
                    if (channels == 1) System.arraycopy(raw, 0, mono, 0, BLOCK);
                    else for (int i = 0; i < BLOCK; i++) mono[i] = (short) ((raw[2 * i] + raw[2 * i + 1]) / 2);
                    classifier.offer(mono, rate);
                }
                filled = 0;
            }
        } catch (RuntimeException | LinkageError failure) {
            if (running) error = failure.getMessage() == null ? "Audio unavailable" : failure.getMessage();
        } finally {
            running = false;
            synchronized (inputLock) {
                activeInput = null;
                if (input != null) {
                    stopInput(input);
                    input.release();
                }
            }
            if (echo != null) echo.close();
            if (direction != null) direction.close();
            if (classifier != null) classifier.close();
            if (effects != null) for (AudioEffect effect : effects) if (effect != null) effect.release();
            listener.finished(error);
        }
    }

    private static void stopInput(AudioRecord input) {
        try { input.stop(); } catch (IllegalStateException ignored) { }
    }

    private LiveSoundIdentifier.Recognizer openClassifier() throws Exception {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        OfflineClassifier classifier = new OfflineClassifier(context);
        PassiveDsp.Denoiser denoiser = new PassiveDsp.Denoiser(OfflineClassifier.SAMPLE_RATE,
                OfflineClassifier.WINDOW_SAMPLES, 80, 13000);
        listener.model("Listening", null, Double.NaN, false, 0);
        return new LiveSoundIdentifier.Recognizer() {
            @Override public int sampleRate() { return OfflineClassifier.SAMPLE_RATE; }
            @Override public int windowSamples() { return OfflineClassifier.WINDOW_SAMPLES; }
            @Override public int hopSamples() { return OfflineClassifier.SAMPLE_RATE; }
            @Override public String describe(short[] pcm) { return describe(pcm, System.nanoTime()); }
            @Override public String describe(short[] pcm, long endNanos) {
                int tail = pcm.length - OfflineClassifier.SAMPLE_RATE;
                boolean clipped = false;
                double power = 0;
                for (int i = 0; i < pcm.length; i++) {
                    int sample = pcm[i];
                    clipped |= Math.abs(sample) >= 32000;
                    if (i >= tail) power += (double) sample * sample;
                }
                double db = 10 * Math.log10(Math.max(1e-12, power / OfflineClassifier.SAMPLE_RATE / (32768.0 * 32768)));
                if (clean) denoiser.process(pcm);
                listener.model("Listening", classifier.detect(pcm), db, clipped, endNanos);
                return "Listening";
            }
            @Override public void close() { classifier.close(); }
        };
    }

    private Input open() {
        boolean raw = "true".equals(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        AudioDeviceInfo mic = builtIn(AudioManager.GET_DEVICES_INPUTS, AudioDeviceInfo.TYPE_BUILTIN_MIC);
        int[] sources = raw ? new int[]{MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.MIC}
                : new int[]{MediaRecorder.AudioSource.MIC};
        for (int rate : new int[]{48000, 44100}) for (int source : sources) {
            for (int mask : new int[]{AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO}) {
                int min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                AudioRecord record;
                try {
                    record = new AudioRecord(source, rate, mask, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(min, BLOCK * 8));
                } catch (IllegalArgumentException unavailable) { continue; }
                if (record.getState() == AudioRecord.STATE_INITIALIZED) {
                    if (mic != null) record.setPreferredDevice(mic);
                    return new Input(record, source == MediaRecorder.AudioSource.UNPROCESSED);
                }
                record.release();
            }
        }
        throw new IllegalStateException("48/44.1 kHz capture unavailable");
    }

    private AudioDeviceInfo builtIn(int flag, int type) {
        for (AudioDeviceInfo device : manager.getDevices(flag)) if (device.getType() == type) return device;
        return null;
    }

    private static AudioEffect[] effects(int session) {
        AudioEffect[] effects = new AudioEffect[3];
        try { if (AutomaticGainControl.isAvailable()) effects[0] = AutomaticGainControl.create(session); }
        catch (RuntimeException ignored) { }
        try { if (AcousticEchoCanceler.isAvailable()) effects[1] = AcousticEchoCanceler.create(session); }
        catch (RuntimeException ignored) { }
        try { if (NoiseSuppressor.isAvailable()) effects[2] = NoiseSuppressor.create(session); }
        catch (RuntimeException ignored) { }
        return effects;
    }

    private static boolean disabled(AudioEffect[] effects) {
        boolean success = true;
        for (AudioEffect effect : effects) if (effect != null) {
            try {
                if (effect.hasControl()) effect.setEnabled(false);
                success &= !effect.getEnabled();
            } catch (RuntimeException unavailable) { success = false; }
        }
        return success;
    }

    private static final class Input {
        final AudioRecord record;
        final boolean raw;
        Input(AudioRecord record, boolean raw) { this.record = record; this.raw = raw; }
    }

    private static final class Pair {
        final double spacing;
        final boolean swap;
        Pair(double spacing, boolean swap) { this.spacing = spacing; this.swap = swap; }
    }

    private final class DirectionWorker implements AutoCloseable {
        private final Thread thread;
        private final int rate;
        private final short[] pending = new short[2 * BLOCK], window = new short[2 * BLOCK];
        private boolean ready, closed;
        private long next;

        DirectionWorker(int rate) {
            this.rate = rate;
            thread = new Thread(this::run, "WhaleSense direction");
            thread.start();
        }

        synchronized void offer(short[] pcm) {
            long now = System.nanoTime();
            if (now < next || closed) return;
            next = now + 160_000_000L;
            System.arraycopy(pcm, 0, pending, 0, pending.length);
            ready = true;
            notifyAll();
        }

        private void run() {
            Pair current = null;
            PassiveDsp.Tdoa detector = null;
            try {
                while (running) {
                    synchronized (this) {
                        while (!closed && !ready) wait();
                        if (closed) return;
                        System.arraycopy(pending, 0, window, 0, window.length);
                        ready = false;
                    }
                    Pair config = pair;
                    boolean duplicate = duplicateChannels(window);
                    if (config != current) {
                        current = config;
                        detector = config.spacing > 0 ? new PassiveDsp.Tdoa(rate, BLOCK, config.spacing,
                                SPEED_IN_AIR, config.swap ? 1 : 0, config.swap ? 0 : 1) : null;
                    }
                    PassiveDsp.Bearing estimate = detector == null || duplicate ? null : detector.estimate(window);
                    listener.bearing(estimate, duplicate ? "Duplicate channels" : detector == null ? "Calibrate mics"
                            : estimate == null ? "No clear bearing" : "Lateral bearing");
                }
            } catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
        }

        @Override public synchronized void close() { closed = true; thread.interrupt(); notifyAll(); }
    }

    private static boolean duplicateChannels(short[] pcm) {
        double signal = 0, difference = 0;
        for (int i = 0; i < pcm.length; i += 2) {
            int delta = pcm[i] - pcm[i + 1];
            difference += (double) delta * delta;
            signal += (double) pcm[i] * pcm[i] + (double) pcm[i + 1] * pcm[i + 1];
        }
        return difference <= Math.max(1, signal * .0001);
    }

    private final class EchoWorker implements AutoCloseable {
        private final int rate;
        private final Thread thread;
        private boolean closed, arming;
        private short[] samples;
        private int count;
        private long firstSample;

        EchoWorker(int rate) {
            this.rate = rate;
            thread = new Thread(this::run, "WhaleSense sonar");
            thread.start();
        }

        synchronized void offer(short[] pcm, int channels, long start) {
            if (!arming || samples == null) return;
            if (count == 0) firstSample = start;
            int frames = Math.min(pcm.length / channels, samples.length - count);
            for (int i = 0; i < frames; i++) samples[count++] = pcm[i * channels];
            if (count == samples.length) { arming = false; notifyAll(); }
        }

        private void run() {
            EchoSonar sonar = new EchoSonar(rate);
            samples = new short[sonar.captureSamples()];
            AudioTrack track = null;
            int unheard = 0, withoutRange = 0;
            int owner = 0;
            boolean shortBurst = false, paired = false, walkProfile = false;
            boolean elugaZ1 = "Panasonic".equalsIgnoreCase(Build.MANUFACTURER) && "Eluga Z1".equalsIgnoreCase(Build.MODEL);
            try {
                while (running) {
                    int current = sonarSession.get();
                    if (owner != current) {
                        if (track != null) { track.release(); track = null; }
                        boolean walk = (current & 3) == 3;
                        boolean sweep = (current & 7) == 7;
                        boolean usePair = walk && !sweep && !elugaZ1;
                        if (walk || walkProfile || shortBurst) {
                            sonar = usePair ? EchoSonar.forWalk(rate) : new EchoSonar(rate, walk);
                            sonar.mappingCandidates(sweep);
                            samples = new short[sonar.captureSamples()];
                            shortBurst = walk && !usePair;
                        }
                        paired = usePair;
                        walkProfile = walk;
                        sonar.reset();
                        unheard = withoutRange = 0;
                        owner = current;
                    }
                    if ((current & 1) == 0) {
                        Thread.sleep(120);
                        continue;
                    }
                    if (privateOutput()) {
                        halt(current, "Speaker route required");
                        continue;
                    }
                    long burst = System.nanoTime();
                    if (track == null) track = openTrack(sonar.chirp());
                    else {
                        track.stop();
                        if (track.reloadStaticData() != AudioTrack.SUCCESS) throw new IllegalStateException("Speaker restart failed");
                    }
                    if (!active(current)) continue;
                    synchronized (this) { count = 0; arming = true; }
                    if (paired) Thread.sleep(35);
                    if (!active(current)) continue;
                    track.play();
                    AudioDeviceInfo route = track.getRoutedDevice();
                    if (route != null && route.getType() != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        synchronized (this) { arming = false; }
                        halt(current, "Speaker route required");
                        continue;
                    }
                    long limit = System.nanoTime() + NANOS;
                    synchronized (this) {
                        while (arming && !closed && active(current) && System.nanoTime() < limit) wait(30);
                        arming = false;
                    }
                    if (closed) return;
                    if (!active(current)) continue;
                    EchoSonar.Estimate result = count == samples.length ? sonar.analyze(samples, firstSample) : null;
                    if (!active(current)) continue;
                    unheard = result == null || !result.directHeard ? unheard + 1 : 0;
                    if (!paired && unheard >= 6) {
                        halt(current, "High band unavailable");
                        continue;
                    }
                    listener.echo(result, result == null ? "Capture interrupted" : !result.directHeard ? "Chirp not heard"
                            : Double.isFinite(result.rangeMetres) ? "Echo measured"
                            : result.compatibleReturns > 0 ? "Checking echo" : "No clear echo", current,
                            result == null || result.measuredNanos <= 0 ? firstSample : result.measuredNanos);
                    if (result != null && result.directHeard) {
                        withoutRange = Double.isFinite(result.rangeMetres) ? 0 : withoutRange + 1;
                    }
                    if (paired && (unheard >= 3 || withoutRange >= 6)
                            || !paired && !shortBurst && withoutRange >= 6) {
                        track.release();
                        track = null;
                        sonar = new EchoSonar(rate, true);
                        samples = new short[sonar.captureSamples()];
                        paired = false;
                        shortBurst = true;
                        withoutRange = unheard = 0;
                    }
                    long wait = (450_000_000L - (System.nanoTime() - burst)) / 1_000_000L;
                    if (wait > 0) Thread.sleep(wait);
                }
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException failure) {
                halt(owner, "Sonar unavailable");
            } finally {
                if (track != null) track.release();
            }
        }

        private boolean active(int owner) { return running && sonarSession.get() == owner; }

        private void halt(int owner, String status) {
            if ((owner & 1) != 0 && sonarSession.compareAndSet(owner, owner & ~1)) {
                listener.echo(null, status, owner, System.nanoTime());
            }
        }

        private AudioTrack openTrack(short[] chirp) {
            AudioDeviceInfo speaker = builtIn(AudioManager.GET_DEVICES_OUTPUTS, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
            if (speaker == null) throw new IllegalStateException("No speaker");
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(chirp.length * 2).build();
            if (!track.setPreferredDevice(speaker) || track.write(chirp, 0, chirp.length) != chirp.length) {
                track.release();
                throw new IllegalStateException("Speaker unavailable");
            }
            track.setVolume(.7f);
            return track;
        }

        private boolean privateOutput() {
            if (manager.getMode() != AudioManager.MODE_NORMAL || manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return true;
            for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = device.getType();
                if (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE
                        || type == AudioDeviceInfo.TYPE_HDMI) return true;
            }
            return false;
        }

        @Override public synchronized void close() { closed = true; arming = false; thread.interrupt(); notifyAll(); }
    }
}
