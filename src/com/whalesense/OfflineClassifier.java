// Yeapps code
package com.whalesense;

import android.content.Context;
import com.whalesense.audio.NearbySoundModel;
import com.whalesense.audio.SoundCategories;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class OfflineClassifier implements AutoCloseable {
    public static final int SAMPLE_RATE = 32_000;
    public static final int WINDOW_SAMPLES = 96_000;
    public static final int FEATURE_COUNT = 527;
    private static final String MODEL_SHA256 = "d108d8d654dc74cce8384e9fa07075af96160b56482aea7a2ab5bf1fc4380bae";
    private static final String HEAD_ASSET = "whalesense-head.bin";
    private static final int HEAD_MAGIC = 0x57534831;
    private static final float MIN_BASE_SCORE = .30f;

    public static final class Detection {
        public final String label, detail;
        public final float score;
        public final boolean custom;

        Detection(String label, String detail, float score, boolean custom) {
            this.label = label;
            this.detail = detail;
            this.score = score;
            this.custom = custom;
        }
    }

    private static final class HeadRow {
        final String label;
        final float threshold, bias;
        final float[] weights;

        HeadRow(String label, float threshold, float bias, float[] weights) {
            this.label = label;
            this.threshold = threshold;
            this.bias = bias;
            this.weights = weights;
        }

        float score(float[] features) {
            double logit = bias;
            for (int i = 0; i < weights.length; i++) logit += (double) weights[i] * features[i];
            return (float) (1 / (1 + Math.exp(-logit)));
        }
    }

    private final NearbySoundModel model;
    private final List<String> labels;
    private final List<HeadRow> customHead;
    private boolean closed;

    public OfflineClassifier(Context context) throws Exception {
        this(context, readPackagedHead(context));
    }

    public OfflineClassifier(Context context, InputStream head) throws Exception {
        this(context, readHead(head));
    }

    private OfflineClassifier(Context context, List<HeadRow> head) throws Exception {
        labels = readLabels(context);
        customHead = head;
        model = new NearbySoundModel(context);
    }

    private static List<String> readLabels(Context context) throws IOException {
        List<String> labels = new ArrayList<>(FEATURE_COUNT);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("efficientat_labels.txt"), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null && labels.size() <= FEATURE_COUNT;) {
                labels.add(line);
            }
        }
        if (labels.size() != FEATURE_COUNT) throw new IOException("Unexpected sound labels");
        return labels;
    }

    private static List<HeadRow> readPackagedHead(Context context) throws IOException {
        InputStream head;
        try {
            head = context.getAssets().open(HEAD_ASSET);
        } catch (FileNotFoundException missing) {
            return java.util.Collections.emptyList();
        }
        try (InputStream asset = head) {
            return readHead(asset);
        }
    }

    private static List<HeadRow> readHead(InputStream head) throws IOException {
        if (head == null) return java.util.Collections.emptyList();
        DataInputStream input = new DataInputStream(head);
        if (input.readInt() != HEAD_MAGIC) throw new IOException("Unsupported custom sound model");
        for (int i = 0; i < MODEL_SHA256.length(); i += 2) {
            int expected = Integer.parseInt(MODEL_SHA256.substring(i, i + 2), 16);
            if (input.readUnsignedByte() != expected) throw new IOException("Custom sound model uses a different base model");
        }
        if (input.readInt() != FEATURE_COUNT) throw new IOException("Unexpected custom feature count");
        int rows = input.readInt();
        if (rows < 1 || rows > 64) throw new IOException("Unexpected custom label count");
        Set<String> names = new HashSet<>();
        List<HeadRow> result = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            int length = input.readUnsignedShort();
            if (length < 1 || length > 200) throw new IOException("Unexpected custom label length");
            byte[] utf8 = new byte[length];
            input.readFully(utf8);
            String label = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(utf8)).toString().trim();
            if (label.isEmpty() || !names.add(label) || label.codePoints().anyMatch(Character::isISOControl)) {
                throw new IOException("Invalid custom sound label");
            }
            float threshold = input.readFloat();
            if (!Float.isFinite(threshold) || threshold < .50f || threshold > 1) throw new IOException("Invalid custom confidence threshold");
            float bias = coefficient(input);
            float[] weights = new float[FEATURE_COUNT];
            for (int i = 0; i < weights.length; i++) weights[i] = coefficient(input);
            result.add(new HeadRow(label, threshold, bias, weights));
        }
        if (input.read() != -1) throw new IOException("Unexpected custom model data");
        return result;
    }

    private static float coefficient(DataInputStream input) throws IOException {
        float coefficient = input.readFloat();
        if (!Float.isFinite(coefficient) || Math.abs(coefficient) > 10_000) {
            throw new IOException("Invalid custom model coefficient");
        }
        return coefficient;
    }

    public boolean hasCustomHead() { return !customHead.isEmpty(); }

    public synchronized float[] features(short[] waveform) {
        if (closed) throw new IllegalStateException("Sound model is closed");
        return model.scores(waveform);
    }

    public synchronized List<Detection> detect(short[] waveform) {
        float[] features = features(waveform);
        List<Detection> detections = new ArrayList<>(6);
        for (SoundCategories.Candidate candidate : SoundCategories.candidates(labels, features)) {
            if (candidate.score >= MIN_BASE_SCORE) {
                detections.add(new Detection(candidate.radarLabel(), candidate.detail, candidate.score, false));
            }
        }
        List<Detection> custom = new ArrayList<>();
        for (HeadRow row : customHead) {
            float score = row.score(features);
            if (score >= row.threshold) custom.add(new Detection(row.label, row.label, score, true));
        }
        custom.sort((left, right) -> Float.compare(right.score, left.score));
        detections.addAll(custom.subList(0, Math.min(3, custom.size())));
        return detections;
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        model.close();
    }
}
