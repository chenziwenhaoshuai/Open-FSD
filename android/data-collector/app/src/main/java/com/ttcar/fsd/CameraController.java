package com.ttcar.fsd;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.util.SizeF;
import android.view.Surface;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CameraController {
    private static final String TAG = "TtCamera";

    private static final class CaptureMetadata {
        final long exposureNs;
        final int iso;
        final float focusDistance;
        final int aeState;

        CaptureMetadata(long exposureNs, int iso, float focusDistance, int aeState) {
            this.exposureNs = exposureNs;
            this.iso = iso;
            this.focusDistance = focusDistance;
            this.aeState = aeState;
        }
    }

    private static final class CameraInfo {
        final String id;
        final String label;
        final float fovDeg;
        final long sensorArea;
        final boolean main;

        CameraInfo(
                String id,
                String label,
                float fovDeg,
                long sensorArea,
                boolean main) {
            this.id = id;
            this.label = label;
            this.fovDeg = fovDeg;
            this.sensorArea = sensorArea;
            this.main = main;
        }
    }

    private final Activity activity;
    private final ImageView previewView;
    private final FrameHub frameHub;
    private final AppSettings settings;
    private final DriveLogger driveLogger;
    private final Map<Long, CaptureMetadata> captureMetadata =
            new LinkedHashMap<Long, CaptureMetadata>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<Long, CaptureMetadata> eldest) {
                    return size() > 128;
                }
            };
    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processingFrame = new AtomicBoolean();
    private HandlerThread cameraThread;
    private volatile Handler cameraHandler;
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private Size imageSize;
    private String cameraId;
    private volatile CameraInfo activeCamera;
    private volatile List<CameraInfo> cameraInfos = Collections.emptyList();
    private int sensorOrientation;
    private volatile boolean started;
    private long lastFrameMs;
    private Bitmap displayedBitmap;
    private DataRecorder dataRecorder;

    public CameraController(
            Activity activity,
            ImageView previewView,
            FrameHub frameHub,
            AppSettings settings,
            DriveLogger driveLogger) {
        this.activity = activity;
        this.previewView = previewView;
        this.frameHub = frameHub;
        this.settings = settings;
        this.driveLogger = driveLogger;
        cameraManager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
    }

    public void start() {
        started = true;
        cameraThread = new HandlerThread("camera2-thread");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        driveLogger.event("相机", "启动 Camera2");
        refreshCameraList();
        openCamera();
    }

    public void stop() {
        started = false;
        closeCamera();
        imageExecutor.shutdownNow();
        if (cameraThread != null) {
            cameraThread.quitSafely();
            try {
                cameraThread.join(800);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            cameraThread = null;
        }
    }

    public String statusJson() {
        long age = frameHub.timestampMs() <= 0
                ? -1
                : Math.max(0, System.currentTimeMillis() - frameHub.timestampMs());
        CameraInfo active = activeCamera;
        String activeId = active == null ? settings.cameraId() : active.id;
        String activeLabel = active == null ? "未就绪" : active.label;
        float activeFov = active == null ? settings.horizontalFovDeg() : active.fovDeg;
        return String.format(
                java.util.Locale.US,
                "{\"ready\":%s,\"fps\":%.1f,\"ageMs\":%d,"
                        + "\"width\":%d,\"height\":%d,\"sensorOrientation\":%d,"
                        + "\"currentId\":\"%s\",\"label\":\"%s\",\"fov\":%.1f,"
                        + "\"cameras\":%s}",
                frameHub.ready(),
                frameHub.fps(),
                age,
                frameHub.width(),
                frameHub.height(),
                sensorOrientation,
                Json.escape(activeId),
                Json.escape(activeLabel),
                activeFov,
                camerasJson());
    }

    public void setDataRecorder(DataRecorder recorder) {
        dataRecorder = recorder;
    }

    public boolean ready() {
        return frameHub.ready();
    }

    public String cameraMetadataJson() {
        CameraInfo active = activeCamera;
        String id = active == null ? cameraId : active.id;
        String label = active == null ? "未就绪" : active.label;
        float focalLength = 0f;
        float physicalWidth = 0f;
        float physicalHeight = 0f;
        int activeWidth = 0;
        int activeHeight = 0;
        int timestampSource = -1;
        try {
            if (id != null && cameraManager != null) {
                CameraCharacteristics characteristics =
                        cameraManager.getCameraCharacteristics(id);
                float[] focalLengths = characteristics.get(
                        CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                if (focalLengths != null && focalLengths.length > 0) {
                    focalLength = focalLengths[0];
                }
                SizeF physical = characteristics.get(
                        CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                if (physical != null) {
                    physicalWidth = physical.getWidth();
                    physicalHeight = physical.getHeight();
                }
                Rect array = characteristics.get(
                        CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                if (array != null) {
                    activeWidth = array.width();
                    activeHeight = array.height();
                }
                Integer source = characteristics.get(
                        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
                timestampSource = source == null ? -1 : source;
            }
        } catch (Exception ignored) {
        }
        return String.format(
                java.util.Locale.US,
                "{\"id\":\"%s\",\"label\":\"%s\",\"captureWidth\":%d,"
                        + "\"captureHeight\":%d,\"sensorOrientation\":%d,"
                        + "\"horizontalFovDeg\":%.3f,\"focalLengthMm\":%.4f,"
                        + "\"physicalWidthMm\":%.4f,\"physicalHeightMm\":%.4f,"
                        + "\"activeArrayWidth\":%d,\"activeArrayHeight\":%d,"
                        + "\"timestampSource\":%d}",
                Json.escape(id == null ? "" : id),
                Json.escape(label),
                imageSize == null ? 0 : imageSize.getWidth(),
                imageSize == null ? 0 : imageSize.getHeight(),
                sensorOrientation,
                activeCameraFovDeg(),
                focalLength,
                physicalWidth,
                physicalHeight,
                activeWidth,
                activeHeight,
                timestampSource);
    }

    public boolean selectCamera(String id, String source) {
        CameraInfo selected = findCamera(id);
        if (selected == null) {
            return false;
        }
        settings.setCameraId(selected.id);
        activeCamera = selected;
        String origin = source == null || source.isEmpty() ? "本地" : source;
        driveLogger.event(
                "相机",
                origin + "请求切换镜头: " + selected.label
                        + " id=" + selected.id
                        + String.format(java.util.Locale.US, " fov=%.1f", selected.fovDeg));
        Handler handler = cameraHandler;
        if (handler != null) {
            handler.post(() -> switchCameraOnThread(selected.id));
        }
        return true;
    }

    public boolean cycleCamera(String source) {
        List<CameraInfo> infos = cameraInfos;
        if (infos.size() < 2) {
            return false;
        }
        int current = -1;
        CameraInfo active = activeCamera;
        for (int i = 0; i < infos.size(); i++) {
            if (active != null && infos.get(i).id.equals(active.id)) {
                current = i;
                break;
            }
        }
        CameraInfo next = infos.get((current + 1) % infos.size());
        return selectCamera(next.id, source);
    }

    public String activeCameraLabel() {
        CameraInfo active = activeCamera;
        return active == null ? "未就绪" : active.label;
    }

    public float activeCameraFovDeg() {
        CameraInfo active = activeCamera;
        return active == null ? settings.horizontalFovDeg() : active.fovDeg;
    }

    public int cameraCount() {
        return cameraInfos.size();
    }

    private void openCamera() {
        if (!started || cameraDevice != null || cameraManager == null) {
            return;
        }
        try {
            CameraInfo selected = requestedOrMainCamera();
            if (selected == null) {
                Log.e(TAG, "No back camera");
                driveLogger.event("相机", "没有找到可用的后置摄像头");
                return;
            }
            cameraId = selected.id;
            activeCamera = selected;
            if (!selected.id.equals(settings.cameraId())) {
                settings.setCameraId(selected.id);
            }
            CameraCharacteristics characteristics =
                    cameraManager.getCameraCharacteristics(cameraId);
            Integer orientation = characteristics.get(
                    CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = orientation == null ? 90 : orientation;
            calibrateFov(characteristics);
            StreamConfigurationMap map = characteristics.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                return;
            }
            imageSize = chooseYuvSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if (imageSize == null) {
                imageSize = new Size(640, 480);
            }
            imageReader = ImageReader.newInstance(
                    imageSize.getWidth(),
                    imageSize.getHeight(),
                    ImageFormat.YUV_420_888,
                    3);
            imageReader.setOnImageAvailableListener(this::onImageAvailable, cameraHandler);
            cameraManager.openCamera(cameraId, cameraStateCallback, cameraHandler);
            Log.i(TAG, "camera " + cameraId + " " + imageSize
                    + " sensorOrientation=" + sensorOrientation);
            driveLogger.event(
                    "相机",
                    "打开相机 " + selected.label + " id=" + cameraId + " " + imageSize
                            + " 传感器方向=" + sensorOrientation);
        } catch (Exception exc) {
            Log.e(TAG, "openCamera", exc);
            driveLogger.log("相机", exc);
        }
    }

    private void switchCameraOnThread(String requestedId) {
        if (!started || requestedId == null) {
            return;
        }
        driveLogger.event("相机", "关闭当前镜头并重新打开 id=" + requestedId);
        closeCamera();
        cameraId = null;
        activeCamera = null;
        openCamera();
    }

    private void refreshCameraList() {
        if (cameraManager == null) {
            cameraInfos = Collections.emptyList();
            return;
        }
        List<CameraInfo> raw = new ArrayList<>();
        try {
            for (String id : cameraManager.getCameraIdList()) {
                try {
                    CameraCharacteristics characteristics =
                            cameraManager.getCameraCharacteristics(id);
                    Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                    if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) {
                        continue;
                    }
                    StreamConfigurationMap map = characteristics.get(
                            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    if (map == null
                            || map.getOutputSizes(ImageFormat.YUV_420_888) == null) {
                        continue;
                    }
                    Size pixels = characteristics.get(
                            CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                    long area = pixels == null
                            ? 0L
                            : (long) pixels.getWidth() * pixels.getHeight();
                    raw.add(new CameraInfo(id, "", estimateFov(characteristics), area, false));
                } catch (CameraAccessException ignored) {
                }
            }
        } catch (CameraAccessException exc) {
            Log.e(TAG, "enumerate cameras", exc);
            driveLogger.log("相机", exc);
        }
        raw.sort((first, second) -> {
            int compare = Float.compare(second.fovDeg, first.fovDeg);
            return compare != 0
                    ? compare
                    : Long.compare(second.sensorArea, first.sensorArea);
        });
        boolean hasUltra = raw.size() >= 2
                && raw.get(0).fovDeg > raw.get(1).fovDeg * 1.15f;
        int mainIndex = hasUltra ? 1 : 0;
        float mainFov = raw.isEmpty() ? 0f : raw.get(mainIndex).fovDeg;
        List<CameraInfo> labeled = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            CameraInfo info = raw.get(i);
            String label;
            if (raw.size() == 1) {
                label = "后置摄像头";
            } else if (hasUltra && i == 0) {
                label = "超广角";
            } else if (i == mainIndex) {
                label = "主摄";
            } else if (info.fovDeg < mainFov * 0.8f) {
                label = "长焦";
            } else {
                label = "后摄 " + (i + 1);
            }
            labeled.add(new CameraInfo(
                    info.id,
                    label,
                    info.fovDeg,
                    info.sensorArea,
                    i == mainIndex));
        }
        cameraInfos = Collections.unmodifiableList(labeled);
        StringBuilder summary = new StringBuilder();
        for (CameraInfo info : labeled) {
            if (summary.length() > 0) {
                summary.append("; ");
            }
            summary.append(info.label)
                    .append(" id=")
                    .append(info.id)
                    .append(String.format(java.util.Locale.US, " fov=%.1f", info.fovDeg));
        }
        driveLogger.event("相机", "可用后摄: " + summary);
    }

    private CameraInfo requestedOrMainCamera() {
        CameraInfo requested = findCamera(settings.cameraId());
        if (requested != null) {
            return requested;
        }
        List<CameraInfo> infos = cameraInfos;
        for (CameraInfo info : infos) {
            if (info.main) {
                return info;
            }
        }
        return infos.isEmpty() ? null : infos.get(0);
    }

    private CameraInfo findCamera(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        for (CameraInfo info : cameraInfos) {
            if (info.id.equals(id)) {
                return info;
            }
        }
        return null;
    }

    private static float estimateFov(CameraCharacteristics characteristics) {
        float[] focalLengths = characteristics.get(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        SizeF physical = characteristics.get(
                CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (focalLengths == null
                || focalLengths.length == 0
                || physical == null
                || focalLengths[0] <= 0f
                || physical.getHeight() <= 0f) {
            return 0f;
        }
        return (float) Math.toDegrees(
                2.0 * Math.atan(physical.getHeight() / (2.0 * focalLengths[0])));
    }

    private String camerasJson() {
        CameraInfo active = activeCamera;
        StringBuilder out = new StringBuilder(cameraInfos.size() * 80 + 2);
        out.append('[');
        boolean first = true;
        for (CameraInfo info : cameraInfos) {
            if (!first) {
                out.append(',');
            }
            out.append(String.format(
                    java.util.Locale.US,
                    "{\"id\":\"%s\",\"label\":\"%s\",\"fov\":%.1f,\"main\":%s,\"active\":%s}",
                    Json.escape(info.id),
                    Json.escape(info.label),
                    info.fovDeg,
                    info.main,
                    active != null && active.id.equals(info.id)));
            first = false;
        }
        out.append(']');
        return out.toString();
    }

    private void calibrateFov(CameraCharacteristics characteristics) {
        float fov = estimateFov(characteristics);
        if (fov <= 0f) {
            return;
        }
        settings.setHorizontalFovDeg(fov);
        Log.i(TAG, "estimated portrait HFOV=" + fov);
    }

    private static Size chooseYuvSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        List<Size> candidates = new ArrayList<>(Arrays.asList(sizes));
        candidates.sort(Comparator.comparingInt(size ->
                Math.abs(size.getWidth() - 640) + Math.abs(size.getHeight() - 480)));
        for (Size size : candidates) {
            if (size.getWidth() == 640 && size.getHeight() == 480) {
                return size;
            }
        }
        for (Size size : candidates) {
            int longSide = Math.max(size.getWidth(), size.getHeight());
            int shortSide = Math.min(size.getWidth(), size.getHeight());
            if (longSide <= 960 && Math.abs(longSide * 3 - shortSide * 4) <= 8) {
                return size;
            }
        }
        return candidates.get(0);
    }

    private final CameraDevice.StateCallback cameraStateCallback =
            new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    cameraDevice = camera;
                    createSession();
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    Log.e(TAG, "camera error " + error);
                    driveLogger.event("相机", "Camera2 错误码=" + error);
                    camera.close();
                    cameraDevice = null;
                }
            };

    private void createSession() {
        if (cameraDevice == null || imageReader == null) {
            return;
        }
        try {
            List<android.view.Surface> surfaces =
                    Arrays.asList(imageReader.getSurface());
            cameraDevice.createCaptureSession(
                    surfaces,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            captureSession = session;
                            startRepeatingRequest();
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            Log.e(TAG, "capture session failed");
                            driveLogger.event("相机", "采集会话配置失败");
                        }
                    },
                    cameraHandler);
        } catch (CameraAccessException exc) {
            Log.e(TAG, "createSession", exc);
            driveLogger.log("相机", exc);
        }
    }

    private void startRepeatingRequest() {
        if (cameraDevice == null || captureSession == null) {
            return;
        }
        try {
            CaptureRequest.Builder builder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(imageReader.getSurface());
            builder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            captureSession.setRepeatingRequest(
                    builder.build(),
                    new CameraCaptureSession.CaptureCallback() {
                        @Override
                        public void onCaptureCompleted(
                                CameraCaptureSession session,
                                CaptureRequest request,
                                TotalCaptureResult result) {
                            Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
                            if (timestamp == null) {
                                return;
                            }
                            Long exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                            Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                            Float focus = result.get(CaptureResult.LENS_FOCUS_DISTANCE);
                            Integer aeState = result.get(CaptureResult.CONTROL_AE_STATE);
                            synchronized (captureMetadata) {
                                captureMetadata.put(
                                        timestamp,
                                        new CaptureMetadata(
                                                exposure == null ? 0L : exposure,
                                                iso == null ? 0 : iso,
                                                focus == null ? 0f : focus,
                                                aeState == null ? -1 : aeState));
                            }
                        }
                    },
                    cameraHandler);
        } catch (CameraAccessException exc) {
            Log.e(TAG, "startRepeatingRequest", exc);
            driveLogger.log("相机", exc);
        }
    }

    private void onImageAvailable(ImageReader reader) {
        Image image = reader.acquireLatestImage();
        if (image == null) {
            return;
        }
        long sensorTimestampNs = image.getTimestamp();
        CaptureMetadata metadata;
        synchronized (captureMetadata) {
            metadata = captureMetadata.remove(sensorTimestampNs);
        }
        long now = System.currentTimeMillis();
        int minInterval = 1000 / Math.max(settings.streamFps(), 2);
        if (now - lastFrameMs < minInterval) {
            image.close();
            return;
        }
        lastFrameMs = now;
        if (!processingFrame.compareAndSet(false, true)) {
            image.close();
            return;
        }
        imageExecutor.execute(() -> {
            try {
                processImage(image, sensorTimestampNs, metadata);
            } catch (Exception exc) {
                Log.e(TAG, "processImage", exc);
                driveLogger.log("相机", exc);
            } finally {
                try {
                    image.close();
                } catch (IllegalStateException ignored) {
                }
                processingFrame.set(false);
            }
        });
    }

    private void processImage(
            Image image,
            long sensorTimestampNs,
            CaptureMetadata metadata) {
        int width = image.getWidth();
        int height = image.getHeight();
        long processingStartNs = SystemClock.elapsedRealtimeNanos();
        byte[] nv21 = toNv21(image);
        ByteArrayOutputStream jpegBytes = new ByteArrayOutputStream(64 * 1024);
        android.graphics.YuvImage yuv = new android.graphics.YuvImage(
                nv21,
                ImageFormat.NV21,
                width,
                height,
                null);
        if (!yuv.compressToJpeg(new Rect(0, 0, width, height), 78, jpegBytes)) {
            return;
        }
        Bitmap landscape = BitmapFactory.decodeByteArray(
                jpegBytes.toByteArray(),
                0,
                jpegBytes.size());
        if (landscape == null) {
            return;
        }
        Bitmap portrait = rotateForDisplay(landscape);
        if (portrait != landscape) {
            landscape.recycle();
        }
        publishPreview(portrait);
        ByteArrayOutputStream output = new ByteArrayOutputStream(64 * 1024);
        DataRecorder recorder = dataRecorder;
        boolean recording = recorder != null && recorder.isRecording();
        int jpegQuality = recording ? 88 : settings.streamQuality();
        portrait.compress(
                Bitmap.CompressFormat.JPEG,
                jpegQuality,
                output);
        byte[] jpeg = output.toByteArray();
        frameHub.submit(jpeg, portrait.getWidth(), portrait.getHeight());

        if (recording) {
            long elapsedNs = SystemClock.elapsedRealtimeNanos();
            float processingMs = (elapsedNs - processingStartNs) / 1_000_000f;
            recorder.recordFrame(
                    jpeg,
                    sensorTimestampNs,
                    elapsedNs,
                    System.currentTimeMillis(),
                    metadata == null ? 0L : metadata.exposureNs,
                    metadata == null ? 0 : metadata.iso,
                    metadata == null ? 0f : metadata.focusDistance,
                    metadata == null ? -1 : metadata.aeState,
                    portrait.getWidth(),
                    portrait.getHeight(),
                    activeCamera == null ? cameraId : activeCamera.id,
                    processingMs);
        }

    }

    private Bitmap rotateForDisplay(Bitmap source) {
        int displayRotation = 0;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            displayRotation = activity.getDisplay() == null
                    ? 0
                    : activity.getDisplay().getRotation();
        } else {
            displayRotation = activity.getWindowManager().getDefaultDisplay().getRotation();
        }
        int deviceDegrees = 0;
        if (displayRotation == Surface.ROTATION_90) {
            deviceDegrees = 90;
        } else if (displayRotation == Surface.ROTATION_180) {
            deviceDegrees = 180;
        } else if (displayRotation == Surface.ROTATION_270) {
            deviceDegrees = 270;
        }
        int rotation = (sensorOrientation - deviceDegrees + 360) % 360;
        if (rotation == 0) {
            return source;
        }
        Matrix matrix = new Matrix();
        matrix.postRotate(rotation);
        return Bitmap.createBitmap(
                source,
                0,
                0,
                source.getWidth(),
                source.getHeight(),
                matrix,
                true);
    }

    private static byte[] toNv21(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] nv21 = new byte[width * height * 3 / 2];
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer yBuffer = planes[0].getBuffer();
        ByteBuffer uBuffer = planes[1].getBuffer();
        ByteBuffer vBuffer = planes[2].getBuffer();
        int yRowStride = planes[0].getRowStride();
        int yPixelStride = planes[0].getPixelStride();
        int uvRowStride = planes[1].getRowStride();
        int uvPixelStride = planes[1].getPixelStride();

        int index = 0;
        for (int row = 0; row < height; row++) {
            int rowStart = row * yRowStride;
            for (int col = 0; col < width; col++) {
                nv21[index++] = yBuffer.get(rowStart + col * yPixelStride);
            }
        }

        int uvHeight = height / 2;
        int uvWidth = width / 2;
        int uvIndex = width * height;
        for (int row = 0; row < uvHeight; row++) {
            int rowStart = row * uvRowStride;
            for (int col = 0; col < uvWidth; col++) {
                int offset = rowStart + col * uvPixelStride;
                nv21[uvIndex++] = vBuffer.get(offset);
                nv21[uvIndex++] = uBuffer.get(offset);
            }
        }
        return nv21;
    }

    private void publishPreview(Bitmap bitmap) {
        previewView.post(() -> {
            Bitmap old = displayedBitmap;
            displayedBitmap = bitmap;
            previewView.setImageBitmap(bitmap);
            if (old != null && old != bitmap) {
                old.recycle();
            }
        });
    }

    private void closeCamera() {
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
    }
}
