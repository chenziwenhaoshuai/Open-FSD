package com.ttcar.fsd;

import android.graphics.Bitmap;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class FrameHub {
    private final AtomicReference<byte[]> jpeg = new AtomicReference<>();
    private final AtomicReference<byte[]> depthJpeg = new AtomicReference<>();
    private final AtomicReference<byte[]> srJpeg = new AtomicReference<>();
    private final AtomicLong frameId = new AtomicLong();
    private final AtomicLong depthFrameId = new AtomicLong();
    private final AtomicLong srFrameId = new AtomicLong();
    private final AtomicLong timestampMs = new AtomicLong();
    private volatile float fps;
    private volatile int width;
    private volatile int height;

    public void submit(byte[] bytes, int frameWidth, int frameHeight) {
        long now = System.currentTimeMillis();
        long previous = timestampMs.getAndSet(now);
        jpeg.set(bytes);
        width = frameWidth;
        height = frameHeight;
        frameId.incrementAndGet();
        if (previous > 0) {
            float instant = 1000.0f / Math.max(1, now - previous);
            fps = fps <= 0 ? instant : fps * 0.82f + instant * 0.18f;
        }
    }

    public void submitDepth(byte[] bytes) {
        depthJpeg.set(bytes);
        depthFrameId.incrementAndGet();
    }

    public void submitSr(byte[] bytes) {
        srJpeg.set(bytes);
        srFrameId.incrementAndGet();
    }

    public byte[] latestJpeg() {
        return jpeg.get();
    }

    public byte[] latestDepthJpeg() {
        return depthJpeg.get();
    }

    public byte[] latestSrJpeg() {
        return srJpeg.get();
    }

    public long frameId() {
        return frameId.get();
    }

    public long depthFrameId() {
        return depthFrameId.get();
    }

    public long srFrameId() {
        return srFrameId.get();
    }

    public long timestampMs() {
        return timestampMs.get();
    }

    public float fps() {
        return fps;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public boolean ready() {
        return jpeg.get() != null
                && System.currentTimeMillis() - timestampMs.get() < 1500;
    }
}
