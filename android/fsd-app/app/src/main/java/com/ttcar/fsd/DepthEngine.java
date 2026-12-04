package com.ttcar.fsd;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

public final class DepthEngine implements AutoCloseable {
    private static final String TAG = "TtDepthV2";
    private static final String MODEL_ASSET =
            "models/depth_anything_v2_small_256.onnx";
    private static final String MODEL_VERSION = "depth-anything-v2-small-256-int8-v1";
    private static final String ACCELERATION_NAME =
            "CPU INT8（Depth Anything V2 Small）";
    private static final int MODEL_SIZE = 256;
    public static final int OUTPUT_WIDTH = 120;
    public static final int OUTPUT_HEIGHT = 160;

    public static final class DepthFrame {
        public final float[] meters;
        public final float[] display;
        public final int width;
        public final int height;
        public final float inferenceMs;
        public final boolean metric = false;
        public final float minMeters;
        public final float medianMeters;
        public final float maxMeters;
        public final float displayMinMeters = 0f;
        public final float displayMaxMeters = 1f;

        DepthFrame(
                float[] meters,
                float[] display,
                int width,
                int height,
                float inferenceMs,
                float minMeters,
                float medianMeters,
                float maxMeters) {
            this.meters = meters;
            this.display = display;
            this.width = width;
            this.height = height;
            this.inferenceMs = inferenceMs;
            this.minMeters = minMeters;
            this.medianMeters = medianMeters;
            this.maxMeters = maxMeters;
        }

        public float at(int x, int y) {
            int cx = Math.max(0, Math.min(width - 1, x));
            int cy = Math.max(0, Math.min(height - 1, y));
            return meters[cy * width + cx];
        }
    }

    private final Context context;
    private OrtEnvironment environment;
    private OrtSession session;
    private File modelFile;
    private String inputName;
    private String outputName;
    private ByteBuffer inputBuffer;
    private OnnxTensor inputTensor;
    private final Map<String, OnnxTensor> feeds = new LinkedHashMap<>();
    private final int[] letterboxPixels = new int[MODEL_SIZE * MODEL_SIZE];
    private final int[] reflectedPixels = new int[MODEL_SIZE * MODEL_SIZE];
    private final byte[] inputBytes = new byte[MODEL_SIZE * MODEL_SIZE * 3];
    private final byte[] outputBytes = new byte[520 * 520];
    private int contentX;
    private int contentY;
    private int contentWidth;
    private int contentHeight;
    private int frameCount;
    private volatile boolean ready;
    private volatile String error = "";
    private volatile float modelLoadMs;

    public DepthEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public synchronized boolean initialize() {
        if (ready) {
            return true;
        }
        long start = System.nanoTime();
        OrtSession.SessionOptions options = null;
        try {
            environment = OrtEnvironment.getEnvironment();
            cleanupObsoleteModels();
            modelFile = installAsset(MODEL_ASSET);

            options = new OrtSession.SessionOptions();
            options.setIntraOpNumThreads(4);
            options.setInterOpNumThreads(1);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = environment.createSession(modelFile.getAbsolutePath(), options);

            inputName = session.getInputNames().iterator().next();
            outputName = session.getOutputNames().iterator().next();
            String input = firstShape(session.getInputInfo());
            Log.i(TAG, "V2 input=" + input + " output="
                    + firstShape(session.getOutputInfo()));

            inputBuffer = ByteBuffer.allocateDirect(inputBytes.length)
                    .order(ByteOrder.nativeOrder());
            inputTensor = OnnxTensor.createTensor(
                    environment,
                    inputBuffer,
                    new long[]{1, MODEL_SIZE, MODEL_SIZE, 3},
                    OnnxJavaType.UINT8);
            feeds.clear();
            feeds.put(inputName, inputTensor);

            frameCount = 0;
            ready = true;
            error = "";
            modelLoadMs = (System.nanoTime() - start) / 1_000_000.0f;
            Log.i(TAG, String.format(
                    Locale.US,
                    "Depth Anything V2 ready in %.0f ms backend=%s",
                    modelLoadMs,
                    ACCELERATION_NAME));
            return true;
        } catch (Exception exc) {
            error = exc.getMessage() == null
                    ? exc.getClass().getSimpleName()
                    : exc.getMessage();
            ready = false;
            closeSessions();
            Log.e(TAG, "model load failed", exc);
            return false;
        } finally {
            if (options != null) {
                options.close();
            }
        }
    }

    public synchronized DepthFrame infer(Bitmap source) {
        if (!ready) {
            return null;
        }
        long start = System.nanoTime();
        try {
            long preprocessStart = System.nanoTime();
            preprocess(source);
            float preprocessMs = (System.nanoTime() - preprocessStart) / 1_000_000.0f;

            float[] relative;
            try (OrtSession.Result result = session.run(feeds)) {
                OnnxTensor tensor = (OnnxTensor) result.get(outputName)
                        .orElseThrow(() -> new IllegalStateException("depth output missing"));
                TensorInfo info = (TensorInfo) tensor.getInfo();
                long[] shape = info.getShape();
                if (shape.length < 2) {
                    throw new IllegalStateException("unexpected depth shape");
                }
                int outputHeight = (int) shape[shape.length - 2];
                int outputWidth = (int) shape[shape.length - 1];
                int count = Math.multiplyExact(outputWidth, outputHeight);
                if (count > outputBytes.length) {
                    throw new IllegalStateException("depth output is too large");
                }
                ByteBuffer bytes = tensor.getByteBuffer();
                bytes.rewind();
                bytes.get(outputBytes, 0, count);
                relative = cropAndResize(
                        outputBytes,
                        outputWidth,
                        outputHeight,
                        count);
            }

            float min = Float.POSITIVE_INFINITY;
            float max = Float.NEGATIVE_INFINITY;
            for (float value : relative) {
                min = Math.min(min, value);
                max = Math.max(max, value);
            }
            if (!(max - min >= 0.04f)) {
                throw new IllegalStateException(
                        "relative depth collapsed to a constant");
            }
            float[] sorted = Arrays.copyOf(relative, relative.length);
            Arrays.sort(sorted);
            float median = sorted[sorted.length / 2];
            float[] display = Arrays.copyOf(relative, relative.length);

            float ms = (System.nanoTime() - start) / 1_000_000.0f;
            frameCount++;
            if (frameCount % 30 == 0) {
                Log.i(TAG, String.format(
                        Locale.US,
                        "V2 timing: preprocess=%.0f ms total=%.0f ms",
                        preprocessMs,
                        ms));
            }
            error = "";
            return new DepthFrame(
                    relative,
                    display,
                    OUTPUT_WIDTH,
                    OUTPUT_HEIGHT,
                    ms,
                    min,
                    median,
                    max);
        } catch (Exception exc) {
            error = exc.getMessage() == null
                    ? exc.getClass().getSimpleName()
                    : exc.getMessage();
            ready = false;
            closeSessions();
            Log.e(TAG, "inference failed", exc);
            return null;
        }
    }

    public synchronized void resetTemporal() {
        frameCount = 0;
        if (!ready) {
            initialize();
        }
    }

    public boolean ready() {
        return ready;
    }

    public String error() {
        return error;
    }

    public float modelLoadMs() {
        return modelLoadMs;
    }

    public String acceleration() {
        return ACCELERATION_NAME;
    }

    private void preprocess(Bitmap source) {
        float scale = Math.min(
                MODEL_SIZE / (float) source.getWidth(),
                MODEL_SIZE / (float) source.getHeight());
        int scaledWidth = Math.max(1, Math.round(source.getWidth() * scale));
        int scaledHeight = Math.max(1, Math.round(source.getHeight() * scale));
        contentX = (MODEL_SIZE - scaledWidth) / 2;
        contentY = (MODEL_SIZE - scaledHeight) / 2;
        contentWidth = scaledWidth;
        contentHeight = scaledHeight;

        Bitmap scaled = Bitmap.createScaledBitmap(
                source,
                scaledWidth,
                scaledHeight,
                true);
        Bitmap letterboxed = Bitmap.createBitmap(
                MODEL_SIZE,
                MODEL_SIZE,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(letterboxed);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(scaled, contentX, contentY, null);
        if (scaled != source) {
            scaled.recycle();
        }
        letterboxed.getPixels(
                letterboxPixels,
                0,
                MODEL_SIZE,
                0,
                0,
                MODEL_SIZE,
                MODEL_SIZE);
        letterboxed.recycle();

        for (int y = 0; y < MODEL_SIZE; y++) {
            int sourceY = reflect(
                    y,
                    contentY,
                    contentHeight,
                    MODEL_SIZE);
            for (int x = 0; x < MODEL_SIZE; x++) {
                int sourceX = reflect(
                        x,
                        contentX,
                        contentWidth,
                        MODEL_SIZE);
                reflectedPixels[y * MODEL_SIZE + x] =
                        letterboxPixels[sourceY * MODEL_SIZE + sourceX];
            }
        }

        int offset = 0;
        for (int pixel : reflectedPixels) {
            inputBytes[offset++] = (byte) ((pixel >> 16) & 0xff);
            inputBytes[offset++] = (byte) ((pixel >> 8) & 0xff);
            inputBytes[offset++] = (byte) (pixel & 0xff);
        }
        inputBuffer.clear();
        inputBuffer.put(inputBytes);
        inputBuffer.rewind();
    }

    private static int reflect(
            int index,
            int start,
            int length,
            int total) {
        if (length <= 0 || length >= total) {
            return Math.max(0, Math.min(total - 1, index));
        }
        int relative = index - start;
        int period = length * 2;
        relative %= period;
        if (relative < 0) {
            relative += period;
        }
        if (relative >= length) {
            relative = period - 1 - relative;
        }
        return start + relative;
    }

    private float[] cropAndResize(
            byte[] source,
            int sourceWidth,
            int sourceHeight,
            int sourceCount) {
        float outputScaleX = sourceWidth / (float) MODEL_SIZE;
        float outputScaleY = sourceHeight / (float) MODEL_SIZE;
        int cropX = Math.max(0, Math.round(contentX * outputScaleX));
        int cropY = Math.max(0, Math.round(contentY * outputScaleY));
        int cropWidth = Math.max(
                1,
                Math.min(sourceWidth - cropX,
                        Math.round(contentWidth * outputScaleX)));
        int cropHeight = Math.max(
                1,
                Math.min(sourceHeight - cropY,
                        Math.round(contentHeight * outputScaleY)));
        float[] output = new float[OUTPUT_WIDTH * OUTPUT_HEIGHT];
        for (int y = 0; y < OUTPUT_HEIGHT; y++) {
            float sy = cropY + (y + 0.5f) * cropHeight / OUTPUT_HEIGHT - 0.5f;
            sy = Math.max(cropY, Math.min(cropY + cropHeight - 1, sy));
            int y0 = (int) Math.floor(sy);
            int y1 = Math.min(cropY + cropHeight - 1, y0 + 1);
            float wy = sy - y0;
            for (int x = 0; x < OUTPUT_WIDTH; x++) {
                float sx = cropX + (x + 0.5f) * cropWidth / OUTPUT_WIDTH - 0.5f;
                sx = Math.max(cropX, Math.min(cropX + cropWidth - 1, sx));
                int x0 = (int) Math.floor(sx);
                int x1 = Math.min(cropX + cropWidth - 1, x0 + 1);
                float wx = sx - x0;
                int i00 = y0 * sourceWidth + x0;
                int i10 = y0 * sourceWidth + x1;
                int i01 = y1 * sourceWidth + x0;
                int i11 = y1 * sourceWidth + x1;
                if (i11 >= sourceCount) {
                    throw new IllegalStateException("depth crop out of range");
                }
                float v00 = (source[i00] & 0xff) / 255f;
                float v10 = (source[i10] & 0xff) / 255f;
                float v01 = (source[i01] & 0xff) / 255f;
                float v11 = (source[i11] & 0xff) / 255f;
                float top = v00 + (v10 - v00) * wx;
                float bottom = v01 + (v11 - v01) * wx;
                output[y * OUTPUT_WIDTH + x] = top + (bottom - top) * wy;
            }
        }
        return output;
    }

    private static String firstShape(Map<String, ai.onnxruntime.NodeInfo> info)
            throws Exception {
        if (info.isEmpty()) {
            return "unknown";
        }
        ai.onnxruntime.NodeInfo node = info.values().iterator().next();
        TensorInfo tensor = (TensorInfo) node.getInfo();
        return Arrays.toString(tensor.getShape());
    }

    private File installAsset(String assetName) throws Exception {
        File directory = new File(context.getFilesDir(), "models");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("cannot create model directory");
        }
        String fileName = new File(assetName).getName();
        File target = new File(directory, fileName);
        File versionFile = new File(directory, fileName + ".version");
        String version = readText(versionFile);
        long assetLength;
        try (AssetFileDescriptor descriptor =
                     context.getAssets().openFd(assetName)) {
            assetLength = descriptor.getLength();
        }
        if (target.isFile()
                && target.length() == assetLength
                && MODEL_VERSION.equals(version)) {
            return target;
        }

        File temporary = new File(directory, fileName + ".tmp");
        try (InputStream input = context.getAssets().open(assetName);
             FileOutputStream output = new FileOutputStream(temporary, false)) {
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
            }
            output.getFD().sync();
        }
        if (target.exists() && !target.delete()) {
            throw new IllegalStateException("cannot replace " + target);
        }
        if (!temporary.renameTo(target)) {
            throw new IllegalStateException("cannot install " + target);
        }
        try (FileOutputStream output = new FileOutputStream(versionFile, false)) {
            output.write(MODEL_VERSION.getBytes(StandardCharsets.UTF_8));
        }
        return target;
    }

    private void cleanupObsoleteModels() {
        File directory = new File(context.getFilesDir(), "models");
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        String currentName = new File(MODEL_ASSET).getName();
        for (File file : files) {
            String name = file.getName();
            boolean current = name.equals(currentName)
                    || name.equals(currentName + ".version");
            if (current || file.isDirectory()) {
                continue;
            }
            if (name.startsWith("metric_vda_")
                    || name.startsWith("depth_anything_v2_")
                    || name.endsWith(".tmp")) {
                if (!file.delete()) {
                    Log.w(TAG, "cannot remove obsolete model file " + file);
                }
            }
        }
    }

    private static String readText(File file) {
        if (!file.isFile() || file.length() > 1024) {
            return "";
        }
        byte[] buffer = new byte[(int) file.length()];
        try (FileInputStream input = new FileInputStream(file)) {
            int offset = 0;
            while (offset < buffer.length) {
                int count = input.read(buffer, offset, buffer.length - offset);
                if (count < 0) {
                    break;
                }
                offset += count;
            }
            return new String(buffer, 0, offset, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private void closeSessions() {
        feeds.clear();
        if (inputTensor != null) {
            try {
                inputTensor.close();
            } catch (Exception ignored) {
            }
            inputTensor = null;
        }
        inputBuffer = null;
        if (session != null) {
            try {
                session.close();
            } catch (Exception ignored) {
            }
            session = null;
        }
    }

    @Override
    public synchronized void close() {
        ready = false;
        closeSessions();
    }
}
