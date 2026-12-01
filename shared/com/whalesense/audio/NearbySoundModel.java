// Yeapps code
package com.whalesense.audio;
import android.content.Context;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.util.*;

public final class NearbySoundModel implements LiveSoundIdentifier.Recognizer {
    private static final String MODEL_ASSET = "efficientat-dymn04-3s.onnx";
    private static final long MODEL_BYTES = 8493113;

    public static final class Observation {
        public final String label; public final int index; public final float score; public final double db, variation; public final boolean clipped;
        public final List<SoundCategories.Candidate> candidates;
        public final double[] profile;
        final double[] scanPower;
        public final double scanDb;
        public final float[] groupScores;
        public final long windowEndNanos;
        public Observation(String label, int index, float score, double db, double variation, boolean clipped) { this(Collections.singletonList(new SoundCategories.Candidate(label, score)), db, variation, clipped); }
        public Observation(List<SoundCategories.Candidate> candidates, double db, double variation, boolean clipped) {
            this(candidates, db, variation, clipped, null);
        }
        public Observation(List<SoundCategories.Candidate> candidates, double db, double variation, boolean clipped, double[] profile) {
            this(candidates, db, variation, clipped, profile, db, null, null, System.nanoTime());
        }
        Observation(List<SoundCategories.Candidate> candidates, double db, double variation, boolean clipped,
                    double[] profile, double scanDb, double[] scanPower, float[] groupScores, long windowEndNanos) {
            this.candidates = candidates; SoundCategories.Candidate primary = candidates.isEmpty() ? new SoundCategories.Candidate("Uncertain sound", 0) : candidates.get(0);
            this.label = primary.label; this.index = primary.index; this.score = primary.score; this.db = db; this.variation = variation; this.clipped = clipped;
            this.profile = profile;
            this.scanDb = scanDb;
            this.scanPower = scanPower;
            this.groupScores = groupScores;
            this.windowEndNanos = windowEndNanos;
        }
    }
    private final java.util.function.Consumer<Observation> observer;
    private final java.util.function.BooleanSupplier scanTracking;
    private final OrtEnvironment environment;
    private final OrtSession session;
    private final String input;
    private final ArrayList<String> labels = new ArrayList<>();
    private final ClapWindow clapWindow = new ClapWindow();
    private final FloatBuffer buffer = ByteBuffer.allocateDirect(96000 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final Map<String, OnnxTensor> inputTensor;
    public NearbySoundModel(Context context) throws Exception {
        this(context, null);
    }
    public NearbySoundModel(Context context, java.util.function.Consumer<Observation> observer) throws Exception {
        this(context, observer, () -> false);
    }
    NearbySoundModel(Context context, java.util.function.Consumer<Observation> observer,
                    java.util.function.BooleanSupplier scanTracking) throws Exception {
        this.observer = observer;
        this.scanTracking = scanTracking;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(context.getAssets().open("efficientat_labels.txt"), "UTF-8"))) { String line; while ((line = reader.readLine()) != null) labels.add(line); }
        if (labels.size() != 527) throw new IOException("Unexpected EfficientAT labels");
        // Yeapps code: Replace the cached model only after copying it.
        File model = new File(context.getNoBackupFilesDir(), "efficientat-d108d8d6.onnx");
        if (!model.isFile() || model.length() != MODEL_BYTES) {
            File temporary = File.createTempFile("efficientat-", ".tmp", model.getParentFile());
            try {
                try (InputStream in = context.getAssets().open(MODEL_ASSET);
                     OutputStream out = new FileOutputStream(temporary)) {
                    byte[] bytes = new byte[32768];
                    int count;
                    while ((count = in.read(bytes)) != -1) out.write(bytes, 0, count);
                }
                if (temporary.length() != MODEL_BYTES || !temporary.renameTo(model)) {
                    throw new IOException("Cannot prepare sound model");
                }
            } finally {
                temporary.delete();
            }
        }
        environment = OrtEnvironment.getEnvironment();
        OrtSession loaded = null;
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2); options.setInterOpNumThreads(1);
            loaded = environment.createSession(model.getAbsolutePath(), options);
            if (loaded.getNumInputs() != 1 || !loaded.getOutputNames().contains("probs")) throw new IOException("Unexpected EfficientAT graph");
            input = loaded.getInputNames().iterator().next();
            long[] shape = ((TensorInfo)loaded.getInputInfo().get(input).getInfo()).getShape();
            if (shape.length != 2 || shape[1] != 96000) throw new IOException("Unexpected waveform shape");
            session = loaded;
            inputTensor = Collections.singletonMap(input, OnnxTensor.createTensor(environment, buffer, new long[]{1, 96000}));
        } catch (Exception | LinkageError failure) { if (loaded != null) loaded.close(); throw failure; }
    }
    public int sampleRate() { return 32000; }
    public int windowSamples() { return 96000; }
    public int hopSamples() { return 32000; }
    public float[] scores(short[] pcm) {
        return scores(pcm, 1);
    }
    private float[] scores(short[] pcm, float gain) {
        if (pcm.length != 96000) throw new IllegalArgumentException("Three seconds at 32 kHz required");
        buffer.clear();
        float scale = gain / 32768f;
        for (short value : pcm) buffer.put(value * scale);
        buffer.flip();
        try (OrtSession.Result result = session.run(inputTensor)) {
            float[][] values = (float[][])result.get("probs").get().getValue();
            if (values.length != 1 || values[0].length != 527) throw new IllegalStateException("Unexpected sound scores");
            for (int i = 0; i < values[0].length; i++) {
                float value = values[0][i];
                if (!Float.isFinite(value) || value < -1e-6f || value > 1.000001f) throw new IllegalStateException("Invalid sound score: " + value);
                // Yeapps code: Clamp rounding errors.
                values[0][i] = Math.max(0, Math.min(1, value));
            }
            return values[0];
        } catch (OrtException error) { throw new IllegalStateException("Sound inference failed", error); }
    }
    public String describe(short[] pcm) {
        return describe(pcm, System.nanoTime());
    }
    @Override public String describe(short[] pcm, long windowEndNanos) {
        float[] scores = scores(pcm);
        if (observer != null) {
            double sum = 0, min = 0, max = -120;
            int peak = 0;
            for (int part = 0; part < 3; part++) {
                double power = 0;
                for (int i = part * 32000; i < (part + 1) * 32000; i++) {
                    double value = pcm[i] / 32768.0;
                    power += value * value;
                    peak = Math.max(peak, Math.abs((int) pcm[i]));
                }
                double db = 10 * Math.log10(Math.max(1e-12, power / 32000));
                min = Math.min(min, db);
                max = Math.max(max, db);
                sum += power;
            }
            double db = 10 * Math.log10(Math.max(1e-12, sum / 96000));
            boolean clipped = peak >= 32000;
            List<SoundCategories.Candidate> candidates = SoundCategories.candidates(labels, scores);
            if (db >= -75 && db < -43 && peak > 0
                    && SoundCategories.confirmed(candidates, Collections.emptyList()).isEmpty()) {
                float gain = (float) Math.min(12, Math.min(14000.0 / peak, Math.pow(10, (-34 - db) / 20)));
                if (gain >= 2) {
                    float[] louder = scores(pcm, gain);
                    List<SoundCategories.Candidate> possible = SoundCategories.candidates(labels, louder);
                    SoundCategories.Candidate target = SoundCategories.dominant(possible);
                    if (target != null && target.score >= .60f) {
                        candidates = possible;
                        scores = louder;
                    }
                }
            }
            candidates = recognizeClaps(pcm, candidates);
            boolean scanning = scanTracking.getAsBoolean();
            Spectrum.ScanReading reading = !clipped && (scanning || SoundCategories.dominant(candidates) != null)
                    ? Spectrum.scanReading(pcm, sampleRate(), scanning) : null;
            float[] groups = new float[4];
            for (int i = 0; i < scores.length; i++) {
                int group = SoundCategories.audioSetGroup(i).ordinal();
                groups[group] = Math.max(groups[group], scores[i]);
            }
            observer.accept(new Observation(candidates, db, max - min, clipped,
                    reading == null ? null : reading.profile, reading == null ? db : reading.db,
                    reading == null ? null : reading.power, groups, windowEndNanos));
        }
        int[] top = {-1, -1, -1};
        for (int i = 0; i < scores.length; i++) for (int j = 0; j < 3; j++) if (top[j] < 0 || scores[i] > scores[top[j]]) { for (int k = 2; k > j; k--) top[k] = top[k - 1]; top[j] = i; break; }
        StringBuilder out = new StringBuilder(scores[top[0]] < .35f ? "Uncertain sound" : "Possible sounds");
        for (int index : top) out.append('\n').append(labels.get(index)).append(String.format(Locale.US, " · %.2f", scores[index]));
        return out.toString();
    }

    private List<SoundCategories.Candidate> recognizeClaps(short[] pcm, List<SoundCategories.Candidate> candidates) {
        for (SoundCategories.Candidate candidate : candidates) {
            if (candidate.key.equals("clap") && candidate.score >= .60f) return candidates;
            if (candidate.score >= .55f && ("knock".equals(candidate.key) || "slap, smack".equals(candidate.key)
                    || "finger snapping".equals(candidate.key) || "clicking".equals(candidate.key)
                    || "computer keyboard".equals(candidate.key) || "typing".equals(candidate.key))) return candidates;
        }
        short[] focused = clapWindow.focus(pcm);
        if (focused == null) return candidates;
        List<SoundCategories.Candidate> rescored = SoundCategories.candidates(labels, scores(focused, clapWindow.gain()));
        SoundCategories.Candidate clap = SoundCategories.dominant(rescored);
        if (clap == null || !clap.key.equals("clap") || clap.score < .62f) return candidates;
        ArrayList<SoundCategories.Candidate> result = new ArrayList<>();
        result.add(clap);
        for (SoundCategories.Candidate candidate : candidates) {
            if (!candidate.key.equals("clap") && result.size() < 3) result.add(candidate);
        }
        result.sort((a, b) -> Float.compare(b.score, a.score));
        return result;
    }
    public void close() {
        inputTensor.get(input).close();
        try { session.close(); } catch (OrtException ignored) {}
    }
}
