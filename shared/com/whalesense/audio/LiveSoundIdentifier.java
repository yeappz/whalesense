// Yeapps code
package com.whalesense.audio;
import java.util.function.Consumer;

public final class LiveSoundIdentifier implements AutoCloseable {
    public interface Recognizer extends AutoCloseable {
        String describe(short[] pcm);
        default String describe(short[] pcm, long windowEndNanos) { return describe(pcm); }
        void close();
        default int sampleRate() { return 16000; }
        default int windowSamples() { return 15600; }
        default int hopSamples() { return 16000; }
    }
    public interface Factory { Recognizer open() throws Exception; }
    private final Object lock = new Object();
    private final Thread worker;
    private volatile boolean closed;
    private short[] pending;
    private long pendingEndNanos;
    private AudioWindows windows;
    private int rate;
    private volatile int completed;
    private volatile int[] format;
    private short[][] buffers;
    private int available;
    private final Runnable publish = this::publishWindow;

    public LiveSoundIdentifier(Factory factory, Consumer<String> result) {
        this(factory, result, 0);
    }
    public LiveSoundIdentifier(Factory factory, Consumer<String> result, int intervalMillis) {
        worker = new Thread(() -> {
            try {
                if (closed) return;
                try (Recognizer model = factory.open()) {
                    buffers = new short[2][model.windowSamples()];
                    available = buffers.length;
                    int hop = intervalMillis > 0 ? model.sampleRate() * intervalMillis / 1000 : model.hopSamples();
                    format = new int[]{model.sampleRate(), model.windowSamples(), hop};
                    while (!closed) {
                        short[] next;
                        long windowEndNanos;
                        synchronized (lock) {
                            while (!closed && pending == null) lock.wait();
                            if (closed) break;
                            next = pending;
                            windowEndNanos = pendingEndNanos;
                            pending = null;
                        }
                        String description;
                        try { description = model.describe(next, windowEndNanos); }
                        catch (RuntimeException frameFailure) {
                            synchronized (lock) { if (!closed) result.accept("Retrying"); }
                            continue;
                        } finally {
                            synchronized (lock) { buffers[available++] = next; }
                        }
                        synchronized (lock) { if (!closed) { completed++; result.accept(description); } }
                    }
                }
            } catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
            catch (Exception | LinkageError failure) { if (!closed) result.accept("Identification unavailable"); }
            finally { synchronized (lock) { closed = true; pending = null; } }
        }, "Live-Sound-AI"); worker.start();
    }
    public void offer(short[] raw, int inputRate) {
        int[] f = format; if (closed || f == null) return;
        if (windows == null || rate != inputRate) { rate = inputRate; windows = new AudioWindows(rate, f[0], f[1], f[2]); }
        windows.offerBuffered(raw, publish);
    }
    private void publishWindow() {
        synchronized (lock) {
            if (closed) return;
            if (pending == null) pending = buffers[--available];
            windows.copyWindow(pending);
            pendingEndNanos = System.nanoTime();
            lock.notifyAll();
        }
    }
    public int resultCount() { return completed; }
    public boolean isReady() { return format != null && !closed; }
    public boolean isWorkerAlive() { return worker.isAlive(); }
    public void close() { synchronized (lock) { closed = true; pending = null; lock.notifyAll(); } worker.interrupt(); }
}
