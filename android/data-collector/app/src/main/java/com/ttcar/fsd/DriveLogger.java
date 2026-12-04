package com.ttcar.fsd;

import android.content.Context;
import android.os.Build;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class DriveLogger implements AutoCloseable {
    private static final int MAX_FILES = 16;
    private static final long MAX_FILE_BYTES = 8L * 1024 * 1024;

    private final File logDir;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "ttcar-drive-log");
        thread.setDaemon(true);
        return thread;
    });
    private final SimpleDateFormat lineTime =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.CHINA);
    private final String sessionBase;
    private volatile File latestFile;
    private volatile boolean closed;
    private BufferedWriter output;
    private long fileBytes;
    private int fileIndex;

    public DriveLogger(Context context) {
        logDir = new File(context.getFilesDir(), "drive_logs");
        if (!logDir.exists() && !logDir.mkdirs()) {
            android.util.Log.e("TtDriveLog", "cannot create " + logDir);
        }
        cleanupOldFiles();
        sessionBase = "drive-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new Date());
        latestFile = new File(logDir, fileName(0));
        String version = "未知";
        try {
            version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0)
                    .versionName;
        } catch (Exception ignored) {
        }
        String header = String.format(
                Locale.CHINA,
                "应用=%s 版本=%s 设备=%s %s Android=%d "
                        + "模型=Depth Anything V2 Small 256 INT8 单帧相对深度",
                "TT-Car 智能驾驶",
                version,
                Build.MANUFACTURER,
                Build.MODEL,
                Build.VERSION.SDK_INT);
        event("系统", "日志会话开始；" + header);
    }

    public void event(String tag, String message) {
        log(tag, message);
    }

    public void log(String tag, String message) {
        if (closed) {
            return;
        }
        String safeTag = tag == null || tag.isEmpty() ? "记录" : tag;
        String safeMessage = message == null ? "" : message;
        try {
            writer.execute(() -> writeLine(safeTag, safeMessage));
        } catch (RejectedExecutionException ignored) {
        }
    }

    public void log(String tag, Throwable error) {
        if (error == null) {
            return;
        }
        StringWriter buffer = new StringWriter();
        error.printStackTrace(new PrintWriter(buffer));
        log(tag, buffer.toString());
    }

    public String latestName() {
        File file = latestFile;
        return file == null ? "" : file.getName();
    }

    public long latestSize() {
        File file = latestFile;
        return file != null && file.exists() ? file.length() : 0L;
    }

    public String statusJson() {
        return String.format(
                Locale.US,
                "{\"latest\":\"%s\",\"size\":%d}",
                Json.escape(latestName()),
                latestSize());
    }

    public String listJson() {
        File[] files = listLogFiles();
        StringBuilder out = new StringBuilder(files.length * 96 + 32);
        out.append("{\"latest\":\"")
                .append(Json.escape(latestName()))
                .append("\",\"files\":[");
        boolean first = true;
        for (File file : files) {
            if (!first) {
                out.append(',');
            }
            out.append("{\"name\":\"")
                    .append(Json.escape(file.getName()))
                    .append("\",\"size\":")
                    .append(file.length())
                    .append(",\"updated\":")
                    .append(file.lastModified())
                    .append('}');
            first = false;
        }
        out.append("]}");
        return out.toString();
    }

    public byte[] latestBytes() throws IOException {
        File file = latestFile;
        if (file == null || !file.exists()) {
            return new byte[0];
        }
        return readFile(file);
    }

    public byte[] readBytes(String name) throws IOException {
        if (name == null || name.isEmpty()) {
            return new byte[0];
        }
        for (File file : listLogFiles()) {
            if (file.getName().equals(name)) {
                return readFile(file);
            }
        }
        return new byte[0];
    }

    private static byte[] readFile(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream(
                     (int) Math.min(file.length(), 256 * 1024))) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            writer.execute(() -> {
                writeLine("系统", "日志会话结束");
                closeOutput();
            });
        } catch (RejectedExecutionException ignored) {
        }
        writer.shutdown();
        try {
            if (!writer.awaitTermination(1200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException exc) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void writeLine(String tag, String message) {
        if (output == null) {
            if (!openOutput()) {
                return;
            }
        }
        String normalized = message.replace('\r', ' ');
        String line = String.format(
                Locale.CHINA,
                "[%s] [%s] %s",
                lineTime.format(new Date()),
                tag,
                normalized);
        try {
            output.write(line);
            output.newLine();
            output.flush();
            fileBytes += line.getBytes(StandardCharsets.UTF_8).length + 1L;
            if (fileBytes >= MAX_FILE_BYTES && fileIndex < 99) {
                fileIndex++;
                closeOutput();
                latestFile = new File(logDir, fileName(fileIndex));
                openOutput();
            }
        } catch (IOException exc) {
            android.util.Log.e("TtDriveLog", "write failed", exc);
            closeOutput();
        }
    }

    private boolean openOutput() {
        File file = latestFile;
        if (file == null) {
            file = new File(logDir, fileName(fileIndex));
            latestFile = file;
        }
        try {
            output = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(file, true),
                    StandardCharsets.UTF_8));
            fileBytes = file.length();
            return true;
        } catch (IOException exc) {
            android.util.Log.e("TtDriveLog", "open failed: " + file, exc);
            output = null;
            return false;
        }
    }

    private void closeOutput() {
        if (output == null) {
            return;
        }
        try {
            output.flush();
            output.close();
        } catch (IOException ignored) {
        }
        output = null;
    }

    private String fileName(int index) {
        return index == 0
                ? sessionBase + ".log"
                : sessionBase + "-" + String.format(Locale.US, "%02d", index) + ".log";
    }

    private void cleanupOldFiles() {
        File[] files = listLogFiles();
        for (int i = MAX_FILES - 1; i < files.length; i++) {
            if (!files[i].delete()) {
                android.util.Log.w("TtDriveLog", "cannot delete " + files[i]);
            }
        }
    }

    private File[] listLogFiles() {
        File[] files = logDir.listFiles((dir, name) ->
                name.startsWith("drive-") && name.endsWith(".log"));
        if (files == null) {
            return new File[0];
        }
        List<File> ordered = new ArrayList<>(Arrays.asList(files));
        ordered.sort(Comparator.comparingLong(File::lastModified).reversed());
        return ordered.toArray(new File[0]);
    }
}
