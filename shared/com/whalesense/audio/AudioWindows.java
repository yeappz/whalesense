// Yeapps code
package com.whalesense.audio;
import java.util.function.Consumer;

public final class AudioWindows {
    private final int inputRate, outputRate, hop;
    private final double[] taps = new double[95], history = new double[95];
    private final short[] window;
    private int position, cursor, filled, sinceWindow, phase;
    private double previous;
    private boolean emitted;
    public AudioWindows(int rate) {
        this(rate, 16000, 15600, 16000);
    }
    public AudioWindows(int rate, int target, int length, int stride) {
        if (rate < target || rate > 192000 || target < 8000 || length < 1 || stride < 1) throw new IllegalArgumentException("Unsupported audio format"); inputRate = rate; outputRate = target; hop = stride; window = new short[length];
        double cutoff = target * .425;
        double sum = 0;
        for (int i = 0; i < taps.length; i++) { int k = i - 47; double sinc = k == 0 ? 2 * cutoff / rate : Math.sin(2 * Math.PI * cutoff * k / rate) / (Math.PI * k); taps[i] = sinc * (.42 - .5 * Math.cos(2 * Math.PI * i / 94) + .08 * Math.cos(4 * Math.PI * i / 94)); sum += taps[i]; }
        for (int i = 0; i < taps.length; i++) taps[i] /= sum;
    }
    public void offer(short[] input, Consumer<short[]> ready) {
        offerBuffered(input, () -> {
            short[] copy = new short[window.length];
            copyWindow(copy);
            ready.accept(copy);
        });
    }
    void copyWindow(short[] destination) {
        int tail = window.length - cursor;
        System.arraycopy(window, cursor, destination, 0, tail);
        System.arraycopy(window, 0, destination, tail, cursor);
    }
    void offerBuffered(short[] input, Runnable ready) {
        for (short value : input) {
            history[position] = value; double filtered = 0;
            for (int i = 0, p = position; i < taps.length; i++, p = p == 0 ? taps.length - 1 : p - 1) filtered += taps[i] * history[p];
            position = (position + 1) % taps.length; phase += outputRate;
            if (phase >= inputRate) {
                phase -= inputRate; double delay = phase / (double)outputRate;
                window[cursor] = (short)Math.max(-32768, Math.min(32767, Math.round(filtered * (1 - delay) + previous * delay)));
                cursor = (cursor + 1) % window.length; filled = Math.min(window.length, filled + 1); sinceWindow++;
                if (filled == window.length && sinceWindow >= (emitted ? hop : window.length)) {
                    ready.run(); emitted = true; sinceWindow = 0;
                }
            }
            previous = filtered;
        }
    }
}
