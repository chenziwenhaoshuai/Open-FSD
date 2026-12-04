package com.ttcar.fsd;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class DataRecorder {
    private static final String TAG = "TtDataRecorder";
    private static final String STATE_IDLE = "空闲";
    private static final String STATE_RECORDING = "采集中";
    private static final String STATE_FINALIZING = "打包中";
    private static final String STATE_READY = "可下载";
    private static final String STATE_ERROR = "错误";
    private static final long MIN_FREE_BYTES = 256L * 1024L * 1024L;
    private static final int FRAME_QUEUE_CAPACITY = 240;

    public static final class FrameMetadata {
        public final long cameraTimestampNs;
        public final long elapsedNs;
        public final long utcMs;
        public final long exposureNs;
        public final int iso;
        public final float focusDistance;
        public final int aeState;
        public final int width;
        public final int height;
        public final String cameraId;
        public final float processingMs;

        public FrameMetadata(
                long cameraTimestampNs,
                long elapsedNs,
                long utcMs,
                long exposureNs,
                int iso,
                float focusDistance,
                int aeState,
                int width,
                int height,
                String cameraId,
                float processingMs) {
            this.cameraTimestampNs = cameraTimestampNs;
            this.elapsedNs = elapsedNs;
            this.utcMs = utcMs;
            this.exposureNs = exposureNs;
            this.iso = iso;
            this.focusDistance = focusDistance;
            this.aeState = aeState;
            this.width = width;
            this.height = height;
            this.cameraId = cameraId == null ? "" : cameraId;
            this.processingMs = processingMs;
        }
    }

    public static final class DatasetEntry {
        public final String name;
        public final boolean hasRaw;
        public final boolean hasZip;
        public final long rawBytes;
        public final long zipBytes;
        public final long durationMs;
        public final long frames;
        public final long createdMs;

        DatasetEntry(
                String name,
                boolean hasRaw,
                boolean hasZip,
                long rawBytes,
                long zipBytes,
                long durationMs,
                long frames,
                long createdMs) {
            this.name = name;
            this.hasRaw = hasRaw;
            this.hasZip = hasZip;
            this.rawBytes = rawBytes;
            this.zipBytes = zipBytes;
            this.durationMs = durationMs;
            this.frames = frames;
            this.createdMs = createdMs;
        }
    }

    private static final class PendingFrame {
        final long frameId;
        final byte[] jpeg;
        final FrameMetadata metadata;

        PendingFrame(long frameId, byte[] jpeg, FrameMetadata metadata) {
            this.frameId = frameId;
            this.jpeg = jpeg;
            this.metadata = metadata;
        }
    }

    private final Context context;
    private final File rootDir;
    private final Object textLock = new Object();
    private final AtomicBoolean recording = new AtomicBoolean();
    private final ArrayBlockingQueue<PendingFrame> frameQueue =
            new ArrayBlockingQueue<>(FRAME_QUEUE_CAPACITY);
    private final ExecutorService packageExecutor = Executors.newSingleThreadExecutor();

    private volatile String state = STATE_IDLE;
    private volatile String lastError = "";
    private volatile String sessionId = "";
    private volatile File sessionDir;
    private volatile File latestZip;
    private volatile long startElapsedNs;
    private volatile long startUtcMs;
    private volatile long stopUtcMs;
    private volatile long frameCount;
    private volatile long imuCount;
    private volatile long gpsCount;
    private volatile long controlCount;
    private volatile long vehicleStatusCount;
    private volatile long droppedFrames;
    private volatile long bytesWritten;
    private volatile long lastFrameElapsedNs;
    private volatile long zipBytes;
    private volatile long finalizeStartedMs;
    private volatile long finalizeFinishedMs;
    private Thread frameWriterThread;
    private BufferedWriter frameWriter;
    private BufferedWriter imuWriter;
    private BufferedWriter gpsWriter;
    private BufferedWriter controlWriter;
    private BufferedWriter vehicleWriter;
    private BufferedWriter eventWriter;
    private int textRowsSinceFlush;

    public DataRecorder(Context context) {
        this.context = context.getApplicationContext();
        File external = this.context.getExternalFilesDir(null);
        if (external == null) {
            external = this.context.getFilesDir();
        }
        rootDir = new File(external, "ttcar_datasets");
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            Log.e(TAG, "cannot create dataset root " + rootDir);
        }
        refreshLatestZip();
    }

    public synchronized boolean start(AppSettings settings, String cameraJson) {
        if (recording.get() || STATE_FINALIZING.equals(state)) {
            lastError = "当前会话尚未结束";
            return false;
        }
        try {
            requireFreeSpace();
            long nowUtc = System.currentTimeMillis();
            long nowElapsed = SystemClock.elapsedRealtimeNanos();
            startUtcMs = nowUtc;
            stopUtcMs = 0L;
            startElapsedNs = nowElapsed;
            lastFrameElapsedNs = nowElapsed;
            sessionId = "session-"
                    + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(nowUtc));
            sessionDir = new File(rootDir, sessionId);
            File framesDir = new File(sessionDir, "frames");
            File metaDir = new File(sessionDir, "meta");
            if (!framesDir.mkdirs() || !metaDir.mkdirs()) {
                throw new IOException("cannot create session directories");
            }
            frameCount = 0;
            imuCount = 0;
            gpsCount = 0;
            controlCount = 0;
            vehicleStatusCount = 0;
            droppedFrames = 0;
            bytesWritten = 0;
            zipBytes = 0;
            finalizeStartedMs = 0;
            finalizeFinishedMs = 0;
            textRowsSinceFlush = 0;
            frameQueue.clear();
            openTextWriters(metaDir);
            writeSessionJson(settings, cameraJson);
            writeReadme();
            recording.set(true);
            state = STATE_RECORDING;
            lastError = "";
            startFrameWriter();
            eventUnchecked("采集", "开始数据采集");
            Log.i(TAG, "recording started: " + sessionDir);
            return true;
        } catch (Exception exc) {
            lastError = exc.getMessage() == null
                    ? exc.getClass().getSimpleName()
                    : exc.getMessage();
            recording.set(false);
            state = STATE_ERROR;
            closeTextWriters();
            Log.e(TAG, "start failed", exc);
            return false;
        }
    }

    public void stop(String reason) {
        if (!recording.getAndSet(false)) {
            return;
        }
        stopUtcMs = System.currentTimeMillis();
        synchronized (textLock) {
            eventUnchecked(
                    "采集",
                    reason == null || reason.isEmpty()
                            ? "结束数据采集"
                            : "结束数据采集：" + reason);
        }
        state = STATE_FINALIZING;
        finalizeStartedMs = System.currentTimeMillis();
        final File session = sessionDir;
        packageExecutor.execute(() -> finalizeSession(session));
    }

    public boolean isRecording() {
        return recording.get();
    }

    public boolean isFinalizing() {
        return STATE_FINALIZING.equals(state);
    }

    public String state() {
        return state;
    }

    public String lastError() {
        return lastError;
    }

    public long recordedFrames() {
        return frameCount;
    }

    public long recordedBytes() {
        return bytesWritten;
    }

    public long droppedFrames() {
        return droppedFrames;
    }

    public long durationMs() {
        if (startUtcMs <= 0) {
            return 0L;
        }
        long end = stopUtcMs > 0 ? stopUtcMs : System.currentTimeMillis();
        return Math.max(0L, end - startUtcMs);
    }

    public File latestZipFile() {
        File zip = latestZip;
        return zip != null && zip.isFile() ? zip : null;
    }

    public String latestZipName() {
        File zip = latestZipFile();
        return zip == null ? "" : zip.getName();
    }

    public List<File> listZipFiles() {
        List<File> result = new ArrayList<>();
        File[] files = rootDir.listFiles(
                file -> file.isFile()
                        && file.getName().startsWith("TT-Car-Data-")
                        && file.getName().endsWith(".zip"));
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            result.addAll(Arrays.asList(files));
        }
        return result;
    }

    public List<DatasetEntry> listDatasets() {
        Set<String> names = new LinkedHashSet<>();
        File[] files = rootDir.listFiles();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (file.isDirectory() && isDatasetName(name)) {
                    names.add(name);
                } else if (file.isFile()
                        && name.startsWith("TT-Car-Data-")
                        && name.endsWith(".zip")) {
                    String session = name.substring(
                            "TT-Car-Data-".length(),
                            name.length() - 4);
                    if (isDatasetName(session)) {
                        names.add(session);
                    }
                }
            }
        }
        List<DatasetEntry> entries = new ArrayList<>();
        for (String name : names) {
            File raw = new File(rootDir, name);
            File zip = new File(rootDir, "TT-Car-Data-" + name + ".zip");
            boolean hasRaw = raw.isDirectory();
            boolean hasZip = zip.isFile();
            if (!hasRaw && !hasZip) {
                continue;
            }
            long duration = 0L;
            long frames = 0L;
            long rawBytes = 0L;
            String quality = hasRaw
                    ? readSmallText(new File(raw, "quality.json"), 32 * 1024)
                    : "";
            if (!quality.isEmpty()) {
                duration = jsonLong(quality, "duration_ms", 0L);
                frames = jsonLong(quality, "frames", 0L);
                rawBytes = jsonLong(quality, "bytes_before_zip", 0L);
            }
            if (hasRaw && rawBytes <= 0L) {
                rawBytes = directoryBytes(raw);
            }
            long created = hasRaw ? raw.lastModified() : zip.lastModified();
            entries.add(new DatasetEntry(
                    name,
                    hasRaw,
                    hasZip,
                    rawBytes,
                    hasZip ? zip.length() : 0L,
                    duration,
                    frames,
                    created));
        }
        entries.sort((first, second) ->
                Long.compare(second.createdMs, first.createdMs));
        return entries;
    }

    public String datasetsJson() {
        List<DatasetEntry> entries = listDatasets();
        StringBuilder out = new StringBuilder(entries.size() * 180 + 2);
        out.append('[');
        boolean first = true;
        for (DatasetEntry entry : entries) {
            if (!first) {
                out.append(',');
            }
            out.append("{\"name\":\"")
                    .append(Json.escape(entry.name))
                    .append("\",\"has_raw\":")
                    .append(entry.hasRaw)
                    .append(",\"has_zip\":")
                    .append(entry.hasZip)
                    .append(",\"raw_bytes\":")
                    .append(entry.rawBytes)
                    .append(",\"zip_bytes\":")
                    .append(entry.zipBytes)
                    .append(",\"duration_ms\":")
                    .append(entry.durationMs)
                    .append(",\"frames\":")
                    .append(entry.frames)
                    .append(",\"created_ms\":")
                    .append(entry.createdMs)
                    .append('}');
            first = false;
        }
        out.append(']');
        return out.toString();
    }

    public boolean deleteDataset(String name) {
        if (recording.get() || STATE_FINALIZING.equals(state)) {
            lastError = "采集中不能删除数据集";
            return false;
        }
        if (!isDatasetName(name)) {
            lastError = "数据集名称无效";
            return false;
        }
        File raw = new File(rootDir, name);
        File zip = new File(rootDir, "TT-Car-Data-" + name + ".zip");
        try {
            ensureInsideRoot(raw);
            ensureInsideRoot(zip);
            if (raw.exists() && !deleteRecursively(raw)) {
                lastError = "删除原始数据失败";
                return false;
            }
            if (zip.exists() && !zip.delete()) {
                lastError = "删除数据包失败";
                return false;
            }
            lastError = "";
            refreshLatestZip();
            if (latestZip == null) {
                state = STATE_IDLE;
                zipBytes = 0L;
            }
            return true;
        } catch (Exception exc) {
            lastError = exc.getMessage() == null
                    ? exc.getClass().getSimpleName()
                    : exc.getMessage();
            Log.e(TAG, "delete dataset failed", exc);
            return false;
        }
    }

    public File findZip(String name) {
        if (name == null || !name.matches("[A-Za-z0-9._-]{1,160}")) {
            return null;
        }
        File file = new File(rootDir, name);
        return file.isFile() ? file : null;
    }

    public void recordFrame(
            byte[] jpeg,
            long cameraTimestampNs,
            long elapsedNs,
            long utcMs,
            long exposureNs,
            int iso,
            float focusDistance,
            int aeState,
            int width,
            int height,
            String cameraId,
            float processingMs) {
        if (!recording.get() || jpeg == null || jpeg.length == 0) {
            return;
        }
        long id = frameCount++;
        PendingFrame pending = new PendingFrame(
                id,
                jpeg,
                new FrameMetadata(
                        cameraTimestampNs,
                        elapsedNs,
                        utcMs,
                        exposureNs,
                        iso,
                        focusDistance,
                        aeState,
                        width,
                        height,
                        cameraId,
                        processingMs));
        if (!frameQueue.offer(pending)) {
            frameCount--;
            droppedFrames++;
        }
        lastFrameElapsedNs = elapsedNs;
    }

    public void recordImu(
            long timestampNs,
            String sensor,
            float x,
            float y,
            float z,
            float w,
            int accuracy) {
        if (!recording.get()) {
            return;
        }
        String line = String.format(
                Locale.US,
                "%d,%d,%s,%.7f,%.7f,%.7f,%.7f,%d",
                timestampNs,
                System.currentTimeMillis(),
                csv(sensor),
                x,
                y,
                z,
                w,
                accuracy);
        writeText(imuWriter, line, true);
        imuCount++;
    }

    public void recordGps(
            long elapsedNs,
            long utcMs,
            String provider,
            double latitude,
            double longitude,
            double altitude,
            float speedMps,
            float bearingDeg,
            float accuracyM,
            float verticalAccuracyM,
            long ageMs) {
        if (!recording.get()) {
            return;
        }
        String line = String.format(
                Locale.US,
                "%d,%d,%s,%.8f,%.8f,%.3f,%.4f,%.2f,%.3f,%.3f,%d",
                elapsedNs,
                utcMs,
                csv(provider),
                latitude,
                longitude,
                altitude,
                speedMps,
                bearingDeg,
                accuracyM,
                verticalAccuracyM,
                ageMs);
        writeText(gpsWriter, line, true);
        gpsCount++;
    }

    public void recordControl(String source, int steerDeg, int throttlePct, int mode) {
        if (!recording.get()) {
            return;
        }
        String line = String.format(
                Locale.US,
                "%d,%d,%s,%d,%d,%d",
                SystemClock.elapsedRealtimeNanos(),
                System.currentTimeMillis(),
                csv(source),
                steerDeg,
                throttlePct,
                mode);
        writeText(controlWriter, line, true);
        controlCount++;
    }

    public void recordVehicleStatus(
            int angle,
            int targetAngle,
            int throttle,
            int targetThrottle,
            int drivePct,
            int cmdAgeMs,
            boolean connected,
            String error) {
        if (!recording.get()) {
            return;
        }
        String line = String.format(
                Locale.US,
                "%d,%d,%s,%d,%d,%d,%d,%d,%d,%s",
                SystemClock.elapsedRealtimeNanos(),
                System.currentTimeMillis(),
                connected,
                angle,
                targetAngle,
                throttle,
                targetThrottle,
                drivePct,
                cmdAgeMs,
                csv(error));
        writeText(vehicleWriter, line, true);
        vehicleStatusCount++;
    }

    public void event(String tag, String message) {
        if (!recording.get()) {
            return;
        }
        synchronized (textLock) {
            eventUnchecked(tag, message);
        }
    }

    public String statusJson() {
        long now = System.currentTimeMillis();
        long durationMs = startUtcMs <= 0
                ? 0
                : Math.max(0, (stopUtcMs > 0 ? stopUtcMs : now) - startUtcMs);
        double captureFps = durationMs > 0
                ? frameCount * 1000.0 / durationMs
                : 0.0;
        File zip = latestZipFile();
        String statusState = STATE_READY.equals(state) && zip == null
                ? STATE_IDLE
                : state;
        return String.format(
                Locale.US,
                "{\"state\":\"%s\",\"recording\":%s,\"finalizing\":%s,"
                        + "\"session\":\"%s\",\"duration_ms\":%d,"
                        + "\"frames\":%d,\"capture_fps\":%.2f,"
                        + "\"imu_samples\":%d,\"gps_samples\":%d,"
                        + "\"control_samples\":%d,\"vehicle_samples\":%d,"
                        + "\"dropped_frames\":%d,"
                        + "\"bytes\":%d,\"zip_name\":\"%s\",\"zip_bytes\":%d,"
                        + "\"zip_ready\":%s,\"zip_url\":\"%s\","
                        + "\"finalize_ms\":%d,\"error\":\"%s\"}",
                Json.escape(statusState),
                recording.get(),
                STATE_FINALIZING.equals(state),
                Json.escape(sessionId),
                durationMs,
                frameCount,
                captureFps,
                imuCount,
                gpsCount,
                controlCount,
                vehicleStatusCount,
                droppedFrames,
                bytesWritten,
                zip == null ? "" : Json.escape(zip.getName()),
                zipBytes,
                zip != null,
                zip == null ? "" : "/api/data/latest.zip",
                finalizeFinishedMs > 0 && finalizeStartedMs > 0
                        ? finalizeFinishedMs - finalizeStartedMs
                        : 0,
                Json.escape(lastError));
    }

    private void startFrameWriter() {
        frameWriterThread = new Thread(() -> {
            while (recording.get() || !frameQueue.isEmpty()) {
                try {
                    PendingFrame frame = frameQueue.poll(200, TimeUnit.MILLISECONDS);
                    if (frame == null) {
                        continue;
                    }
                    writeFrame(frame);
                } catch (InterruptedException exc) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "ttcar-frame-writer");
        frameWriterThread.start();
    }

    private void writeFrame(PendingFrame frame) {
        File file = new File(sessionDir, "frames/" + fileName(frame.frameId, ".jpg"));
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(frame.jpeg);
        } catch (IOException exc) {
            incrementError("写入图像失败", exc);
            return;
        }
        bytesWritten += frame.jpeg.length;
        FrameMetadata meta = frame.metadata;
        synchronized (textLock) {
            writeText(
                    frameWriter,
                    String.format(
                            Locale.US,
                            "%d,%d,%d,%d,%s,%d,%d,%d,%d,%.4f,%d,%.2f,%s",
                            frame.frameId,
                            meta.cameraTimestampNs,
                            meta.elapsedNs,
                            meta.utcMs,
                            csv(meta.cameraId),
                            meta.width,
                            meta.height,
                            meta.exposureNs,
                            meta.iso,
                            meta.focusDistance,
                            meta.aeState,
                            meta.processingMs,
                            fileName(frame.frameId, ".jpg")),
                    true);
        }
    }

    private void finalizeSession(File session) {
        try {
            if (frameWriterThread != null) {
                frameWriterThread.join(30000L);
            }
            synchronized (textLock) {
                flushTextWriters();
                closeTextWriters();
            }
            writeQualityJson(session);
            File zip = packageSession(session);
            latestZip = zip;
            zipBytes = zip.length();
            finalizeFinishedMs = System.currentTimeMillis();
            state = STATE_READY;
            Log.i(TAG, "data package ready: " + zip);
        } catch (Exception exc) {
            lastError = exc.getMessage() == null
                    ? exc.getClass().getSimpleName()
                    : exc.getMessage();
            finalizeFinishedMs = System.currentTimeMillis();
            state = STATE_ERROR;
            Log.e(TAG, "finalize failed", exc);
        }
    }

    private File packageSession(File session) throws IOException {
        File target = new File(rootDir, "TT-Car-Data-" + session.getName() + ".zip");
        File temporary = new File(rootDir, target.getName() + ".part");
        if (temporary.exists() && !temporary.delete()) {
            throw new IOException("cannot remove old temporary zip");
        }
        List<File> files = new ArrayList<>();
        collectFiles(session, files);
        files.sort(Comparator.comparing(File::getAbsolutePath));
        try (ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(temporary, false)))) {
            zip.setLevel(0);
            byte[] buffer = new byte[128 * 1024];
            for (File file : files) {
                String relative = session.toURI()
                        .relativize(file.toURI())
                        .getPath()
                        .replace('\\', '/');
                ZipEntry entry = new ZipEntry(relative);
                entry.setTime(file.lastModified());
                zip.putNextEntry(entry);
                try (FileInputStream input = new FileInputStream(file)) {
                    int count;
                    while ((count = input.read(buffer)) >= 0) {
                        zip.write(buffer, 0, count);
                    }
                }
                zip.closeEntry();
            }
        }
        if (target.exists() && !target.delete()) {
            throw new IOException("cannot replace " + target.getName());
        }
        if (!temporary.renameTo(target)) {
            throw new IOException("cannot finalize zip");
        }
        return target;
    }

    private static void collectFiles(File directory, List<File> result) {
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                collectFiles(file, result);
            } else if (file.isFile()) {
                result.add(file);
            }
        }
    }

    private void openTextWriters(File metaDir) throws IOException {
        frameWriter = writer(metaDir, "frames.csv",
                "frame_id,camera_ts_ns,elapsed_ns,utc_ms,camera_id,width,height,"
                        + "exposure_ns,iso,focus_distance,ae_state,processing_ms,file");
        imuWriter = writer(metaDir, "imu.csv",
                "timestamp_ns,utc_ms,sensor,x,y,z,w,accuracy");
        gpsWriter = writer(metaDir, "gps.csv",
                "elapsed_ns,utc_ms,provider,lat,lon,alt,speed_mps,bearing_deg,"
                        + "accuracy_m,vertical_accuracy_m,age_ms");
        controlWriter = writer(metaDir, "control.csv",
                "elapsed_ns,utc_ms,source,steer_deg,throttle_pct,mode");
        vehicleWriter = writer(metaDir, "vehicle_status.csv",
                "elapsed_ns,utc_ms,connected,angle,target_angle,throttle,"
                        + "target_throttle,drive_pct,cmd_age_ms,error");
        eventWriter = writer(metaDir, "events.jsonl", "");
    }

    private static BufferedWriter writer(File dir, String name, String header)
            throws IOException {
        BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(
                        new FileOutputStream(new File(dir, name), false),
                        StandardCharsets.UTF_8));
        if (!header.isEmpty()) {
            writer.write(header);
            writer.newLine();
        }
        return writer;
    }

    private void writeText(BufferedWriter writer, String line, boolean countBytes) {
        if (!recording.get() && writer != frameWriter) {
            return;
        }
        synchronized (textLock) {
            if (writer == null) {
                return;
            }
            try {
                writer.write(line);
                writer.newLine();
                if (countBytes) {
                    bytesWritten += line.length() + 1L;
                }
                textRowsSinceFlush++;
                if (textRowsSinceFlush >= 32) {
                    textRowsSinceFlush = 0;
                    frameWriter.flush();
                    imuWriter.flush();
                    gpsWriter.flush();
                    controlWriter.flush();
                    vehicleWriter.flush();
                    eventWriter.flush();
                }
            } catch (IOException exc) {
                lastError = "写入CSV失败: " + exc.getMessage();
            }
        }
    }

    private void writeSessionJson(AppSettings settings, String cameraJson) throws IOException {
        String versionName = "";
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            versionName = info.versionName == null ? "" : info.versionName;
        } catch (Exception ignored) {
        }
        String json = "{\n"
                + "  \"schema\":\"ttcar-e2e-data-v1\",\n"
                + "  \"session_id\":\"" + Json.escape(sessionId) + "\",\n"
                + "  \"app_package\":\"" + Json.escape(context.getPackageName()) + "\",\n"
                + "  \"app_version\":\"" + Json.escape(versionName) + "\",\n"
                + "  \"device\":\"" + Json.escape(Build.MANUFACTURER + " " + Build.MODEL) + "\",\n"
                + "  \"android\":\"" + Json.escape(Build.VERSION.RELEASE) + "\",\n"
                + "  \"start_utc_ms\":" + startUtcMs + ",\n"
                + "  \"start_elapsed_ns\":" + startElapsedNs + ",\n"
                + "  \"settings\":" + settings.toJson() + ",\n"
                + "  \"camera\":" + (cameraJson == null || cameraJson.isEmpty()
                ? "{}" : cameraJson) + "\n"
                + "}\n";
        try (FileOutputStream out = new FileOutputStream(
                new File(sessionDir, "session.json"), false)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeReadme() throws IOException {
        String text = "TT-Car end-to-end data package\n\n"
                + "session.json       session metadata and settings\n"
                + "frames/            synchronized JPEG frames\n"
                + "meta/frames.csv    frame timestamps and camera metadata\n"
                + "meta/imu.csv       raw sensor events\n"
                + "meta/gps.csv       raw location callbacks\n"
                + "meta/control.csv   manual commands and ESP32 send records\n"
                + "meta/vehicle_status.csv  ESP32 state feedback\n"
                + "meta/events.jsonl  recording and mode events\n";
        try (FileOutputStream out = new FileOutputStream(
                new File(sessionDir, "README.txt"), false)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeQualityJson(File session) throws IOException {
        long end = stopUtcMs > 0 ? stopUtcMs : System.currentTimeMillis();
        String json = String.format(
                Locale.US,
                "{\n"
                        + "  \"duration_ms\":%d,\n"
                        + "  \"frames\":%d,\n"
                        + "  \"capture_fps\":%.3f,\n"
                        + "  \"imu_samples\":%d,\n"
                        + "  \"gps_samples\":%d,\n"
                        + "  \"control_samples\":%d,\n"
                        + "  \"vehicle_samples\":%d,\n"
                        + "  \"dropped_frames\":%d,\n"
                        + "  \"bytes_before_zip\":%d,\n"
                        + "  \"last_frame_elapsed_ns\":%d\n"
                        + "}\n",
                Math.max(0L, end - startUtcMs),
                frameCount,
                startUtcMs > 0 ? frameCount * 1000.0 / Math.max(1L, end - startUtcMs) : 0.0,
                imuCount,
                gpsCount,
                controlCount,
                vehicleStatusCount,
                droppedFrames,
                bytesWritten,
                lastFrameElapsedNs);
        try (FileOutputStream out = new FileOutputStream(
                new File(session, "quality.json"), false)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void eventUnchecked(String tag, String message) {
        if (eventWriter == null) {
            return;
        }
        try {
            eventWriter.write(String.format(
                    Locale.US,
                    "{\"elapsed_ns\":%d,\"utc_ms\":%d,\"tag\":\"%s\",\"message\":\"%s\"}",
                    SystemClock.elapsedRealtimeNanos(),
                    System.currentTimeMillis(),
                    Json.escape(tag),
                    Json.escape(message)));
            eventWriter.newLine();
        } catch (IOException exc) {
            lastError = "写入事件失败: " + exc.getMessage();
        }
    }

    private void closeTextWriters() {
        BufferedWriter[] writers = {
                frameWriter, imuWriter, gpsWriter, controlWriter,
                vehicleWriter, eventWriter
        };
        for (BufferedWriter writer : writers) {
            if (writer == null) {
                continue;
            }
            try {
                writer.flush();
                writer.close();
            } catch (IOException ignored) {
            }
        }
        frameWriter = null;
        imuWriter = null;
        gpsWriter = null;
        controlWriter = null;
        vehicleWriter = null;
        eventWriter = null;
    }

    private void flushTextWriters() {
        BufferedWriter[] writers = {
                frameWriter, imuWriter, gpsWriter, controlWriter,
                vehicleWriter, eventWriter
        };
        for (BufferedWriter writer : writers) {
            if (writer == null) {
                continue;
            }
            try {
                writer.flush();
            } catch (IOException ignored) {
            }
        }
    }

    private void requireFreeSpace() throws IOException {
        StatFs stat = new StatFs(rootDir.getAbsolutePath());
        long available = stat.getAvailableBytes();
        if (available < MIN_FREE_BYTES) {
            throw new IOException(
                    "手机剩余空间不足 256 MB: " + available / (1024 * 1024) + " MB");
        }
    }

    private static boolean isDatasetName(String name) {
        return name != null
                && name.matches("session-[0-9]{8}-[0-9]{6}");
    }

    private void ensureInsideRoot(File file) throws IOException {
        String rootPath = rootDir.getCanonicalPath() + File.separator;
        String filePath = file.getCanonicalPath();
        if (!filePath.startsWith(rootPath)) {
            throw new IOException("dataset path escapes root");
        }
    }

    private static boolean deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return file.delete();
    }

    private static long directoryBytes(File directory) {
        long bytes = 0L;
        File[] files = directory.listFiles();
        if (files == null) {
            return 0L;
        }
        for (File file : files) {
            bytes += file.isDirectory()
                    ? directoryBytes(file)
                    : Math.max(0L, file.length());
        }
        return bytes;
    }

    private static String readSmallText(File file, int maxBytes) {
        if (!file.isFile() || file.length() <= 0L || file.length() > maxBytes) {
            return "";
        }
        byte[] bytes = new byte[(int) file.length()];
        try (FileInputStream input = new FileInputStream(file)) {
            int offset = 0;
            while (offset < bytes.length) {
                int count = input.read(bytes, offset, bytes.length - offset);
                if (count < 0) {
                    break;
                }
                offset += count;
            }
            return new String(bytes, 0, offset, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static long jsonLong(String json, String key, long fallback) {
        String token = "\"" + key + "\":";
        int start = json.indexOf(token);
        if (start < 0) {
            return fallback;
        }
        start += token.length();
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < json.length()
                && (Character.isDigit(json.charAt(end))
                || json.charAt(end) == '-')) {
            end++;
        }
        if (end <= start) {
            return fallback;
        }
        try {
            return Long.parseLong(json.substring(start, end));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void incrementError(String prefix, Exception exc) {
        lastError = prefix + ": "
                + (exc.getMessage() == null ? exc.getClass().getSimpleName() : exc.getMessage());
        Log.e(TAG, prefix, exc);
    }

    private void refreshLatestZip() {
        List<File> zips = listZipFiles();
        latestZip = zips.isEmpty() ? null : zips.get(0);
        if (latestZip != null) {
            zipBytes = latestZip.length();
        }
    }

    private static String fileName(long index, String suffix) {
        return String.format(Locale.US, "%08d%s", index, suffix);
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') < 0
                && value.indexOf('"') < 0
                && value.indexOf('\n') < 0
                && value.indexOf('\r') < 0) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
