package com.ttcar.fsd;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class HttpControlServer {
    private static final String TAG = "TtHttp";

    private final Context context;
    private final AppSettings settings;
    private final VehicleController controller;
    private final FrameHub frameHub;
    private final CameraController camera;
    private final SensorCollector sensors;
    private final DriveLogger driveLogger;
    private final DataRecorder dataRecorder;
    private final ExecutorService worker = Executors.newCachedThreadPool();
    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private String indexHtml;

    public HttpControlServer(
            Context context,
            AppSettings settings,
            VehicleController controller,
            FrameHub frameHub,
            CameraController camera,
            SensorCollector sensors,
            DriveLogger driveLogger,
            DataRecorder dataRecorder) {
        this.context = context.getApplicationContext();
        this.settings = settings;
        this.controller = controller;
        this.frameHub = frameHub;
        this.camera = camera;
        this.sensors = sensors;
        this.driveLogger = driveLogger;
        this.dataRecorder = dataRecorder;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "ttcar-http");
        acceptThread.start();
    }

    public void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        worker.shutdownNow();
    }

    public int port() {
        return AppSettings.SERVER_PORT;
    }

    private void acceptLoop() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(AppSettings.SERVER_PORT), 32);
            Log.i(TAG, "listening on " + AppSettings.SERVER_PORT);
            while (running) {
                Socket client = serverSocket.accept();
                client.setTcpNoDelay(true);
                worker.execute(() -> handleClient(client));
            }
        } catch (IOException exc) {
            if (running) {
                Log.e(TAG, "server stopped", exc);
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(2500);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.US),
                            line.substring(colon + 1).trim());
                }
            }

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendText(out, 400, "text/plain", "bad request");
                return;
            }
            String target = parts[1];
            String path = target;
            Map<String, String> query = new LinkedHashMap<>();
            int question = target.indexOf('?');
            if (question >= 0) {
                path = target.substring(0, question);
                query = parseQuery(target.substring(question + 1));
            }

            if ("/".equals(path) || "/index.html".equals(path)) {
                sendText(out, 200, "text/html; charset=utf-8", page());
            } else if ("/video".equals(path) || "/video.mjpg".equals(path)) {
                streamMjpeg(out, "camera");
            } else if ("/snapshot.jpg".equals(path)) {
                byte[] frame = frameHub.latestJpeg();
                if (frame == null) {
                    sendText(out, 503, "text/plain", "camera not ready");
                } else {
                    sendBytes(out, 200, "image/jpeg", frame, false);
                }
            } else if ("/api/status".equals(path)) {
                sendText(out, 200, "application/json; charset=utf-8", statusJson());
            } else if ("/api/control".equals(path)) {
                handleControl(query);
                sendText(out, 200, "application/json; charset=utf-8", statusJson());
            } else if ("/api/params".equals(path)) {
                settings.update(query);
                driveLogger.event("参数", "远程更新参数: " + query);
                sendText(out, 200, "application/json; charset=utf-8", statusJson());
            } else if ("/api/camera".equals(path)) {
                String id = query.get("id");
                if (camera.selectCamera(id, "平板")) {
                    sendText(out, 200, "application/json; charset=utf-8", statusJson());
                } else {
                    sendText(out, 400, "text/plain; charset=utf-8", "摄像头不存在");
                }
            } else if ("/api/data/start".equals(path)) {
                if (!camera.ready()) {
                    sendText(out, 503, "text/plain; charset=utf-8", "相机尚未就绪");
                } else if (dataRecorder.start(settings, camera.cameraMetadataJson())) {
                    controller.setMode(VehicleController.MODE_STOP);
                    driveLogger.event("采集", "平板开始采集数据");
                    sendText(out, 200, "application/json; charset=utf-8", statusJson());
                } else {
                    sendText(
                            out,
                            400,
                            "text/plain; charset=utf-8",
                            dataRecorder.lastError());
                }
            } else if ("/api/data/stop".equals(path)) {
                controller.setMode(VehicleController.MODE_STOP);
                dataRecorder.event("采集", "平板请求结束采集");
                dataRecorder.stop("平板结束");
                driveLogger.event("采集", "平板结束采集，正在自动打包");
                sendText(out, 200, "application/json; charset=utf-8", statusJson());
            } else if ("/api/data/status".equals(path)) {
                sendText(out, 200, "application/json; charset=utf-8", dataRecorder.statusJson());
            } else if ("/api/data/datasets".equals(path)) {
                sendText(out, 200, "application/json; charset=utf-8", dataRecorder.datasetsJson());
            } else if ("/api/data/delete".equals(path)) {
                if (dataRecorder.deleteDataset(query.get("name"))) {
                    driveLogger.event("采集", "删除数据集 " + query.get("name"));
                    sendText(
                            out,
                            200,
                            "application/json; charset=utf-8",
                            dataRecorder.datasetsJson());
                } else {
                    sendText(
                            out,
                            400,
                            "text/plain; charset=utf-8",
                            dataRecorder.lastError());
                }
            } else if ("/api/data/list".equals(path)) {
                sendText(out, 200, "application/json; charset=utf-8", dataZipListJson());
            } else if ("/api/data/latest.zip".equals(path)) {
                File zip = dataRecorder.latestZipFile();
                if (zip == null) {
                    sendText(out, 404, "text/plain; charset=utf-8", "暂无数据包");
                } else {
                    sendFileDownload(out, zip, "application/zip");
                }
            } else if ("/api/data/zip".equals(path)) {
                File zip = dataRecorder.findZip(query.get("name"));
                if (zip == null) {
                    sendText(out, 404, "text/plain; charset=utf-8", "数据包不存在");
                } else {
                    sendFileDownload(out, zip, "application/zip");
                }
            } else if ("/api/data/event".equals(path)) {
                String tag = query.get("tag");
                String message = query.get("message");
                dataRecorder.event(
                        tag == null || tag.isEmpty() ? "标记" : tag,
                        message == null ? "" : message);
                sendText(out, 200, "application/json; charset=utf-8", statusJson());
            } else if ("/api/logs".equals(path)) {
                sendText(out, 200, "application/json; charset=utf-8", driveLogger.listJson());
            } else if ("/api/logs/file".equals(path)) {
                String name = query.get("name");
                byte[] log = driveLogger.readBytes(name);
                if (log.length == 0) {
                    sendText(out, 404, "text/plain; charset=utf-8", "日志不存在");
                } else {
                    sendDownload(out, "text/plain; charset=utf-8", name, log);
                }
            } else if ("/api/logs/latest".equals(path)) {
                byte[] log = driveLogger.latestBytes();
                if (log.length == 0) {
                    sendText(out, 404, "text/plain; charset=utf-8", "暂无日志");
                } else {
                    sendDownload(
                            out,
                            "text/plain; charset=utf-8",
                            driveLogger.latestName(),
                            log);
                }
            } else if ("/favicon.ico".equals(path)) {
                sendBytes(out, 204, "image/x-icon", new byte[0], false);
            } else {
                sendText(out, 404, "text/plain", "not found");
            }
            out.flush();
        } catch (Exception exc) {
            Log.d(TAG, "client closed: " + exc.getMessage());
        }
    }

    private void handleControl(Map<String, String> query) {
        String mode = query.get("mode");
        if ("stop".equalsIgnoreCase(mode) || "estop".equalsIgnoreCase(mode)) {
            controller.setMode(VehicleController.MODE_STOP);
            driveLogger.event("控制", "平板切换为急停");
            return;
        }
        if ("manual".equalsIgnoreCase(mode)) {
            controller.setMode(VehicleController.MODE_MANUAL);
            int steer = parseInt(query.get("steer"), 0);
            int throttle = parseInt(query.get("throttle"), 0);
            controller.manualControl(steer, throttle);
            driveLogger.event(
                    "控制",
                    String.format(Locale.US, "平板手动控制 转向=%d 油门=%d", steer, throttle));
            return;
        }
        if ("speed".equalsIgnoreCase(query.get("action"))) {
            int steer = parseInt(query.get("steer"), 0);
            int throttle = parseInt(query.get("throttle"), 0);
            controller.manualControl(steer, throttle);
        }
    }

    private String statusJson() {
        String ip = sensors.wifiIp();
        return "{\"app\":\"ttcar-collector\","
                + "\"server\":{\"port\":" + AppSettings.SERVER_PORT
                + ",\"ip\":\"" + Json.escape(ip)
                + "\",\"url\":\"http://" + Json.escape(ip) + ":"
                + AppSettings.SERVER_PORT + "/\"},"
                + "\"camera\":" + camera.statusJson() + ","
                + "\"sensors\":" + sensors.sensorsJson() + ","
                + "\"network\":" + sensors.networkJson() + ","
                + "\"log\":" + driveLogger.statusJson() + ","
                + "\"data\":" + dataRecorder.statusJson() + ","
                + "\"vehicle\":" + controller.statusJson() + "}";
    }

    private String dataZipListJson() {
        StringBuilder out = new StringBuilder();
        out.append('[');
        boolean first = true;
        for (File file : dataRecorder.listZipFiles()) {
            if (!first) {
                out.append(',');
            }
            out.append("{\"name\":\"")
                    .append(Json.escape(file.getName()))
                    .append("\",\"bytes\":")
                    .append(file.length())
                    .append(",\"modified\":")
                    .append(file.lastModified())
                    .append('}');
            first = false;
        }
        out.append(']');
        return out.toString();
    }

    private String page() throws IOException {
        if (indexHtml == null) {
            try (InputStream in = context.getAssets().open("index.html")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(32 * 1024);
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, count);
                }
                indexHtml = out.toString(StandardCharsets.UTF_8.name());
            }
        }
        return indexHtml;
    }

    private void streamMjpeg(OutputStream out, String kind) throws IOException {
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n"
                + "Cache-Control: no-cache, no-store, must-revalidate\r\n"
                + "Pragma: no-cache\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        long lastId = -1;
        while (running) {
            long id;
            byte[] jpeg;
            if ("depth".equals(kind)) {
                id = frameHub.depthFrameId();
                jpeg = frameHub.latestDepthJpeg();
            } else if ("sr".equals(kind)) {
                id = frameHub.srFrameId();
                jpeg = frameHub.latestSrJpeg();
            } else {
                id = frameHub.frameId();
                jpeg = frameHub.latestJpeg();
            }
            if (id == lastId) {
                sleep(20);
                continue;
            }
            lastId = id;
            if (jpeg == null) {
                sleep(40);
                continue;
            }
            out.write("--frame\r\n".getBytes(StandardCharsets.US_ASCII));
            out.write("Content-Type: image/jpeg\r\n".getBytes(StandardCharsets.US_ASCII));
            out.write(("Content-Length: " + jpeg.length + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.write(jpeg);
            out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }

    private static void sendSnapshot(OutputStream out, byte[] frame) throws IOException {
        if (frame == null) {
            sendText(out, 503, "text/plain", "not ready");
        } else {
            sendBytes(out, 200, "image/jpeg", frame, false);
        }
    }

    private static void sendText(OutputStream out, int code, String type, String body)
            throws IOException {
        sendBytes(out, code, type, body.getBytes(StandardCharsets.UTF_8), true);
    }

    private static void sendDownload(
            OutputStream out,
            String type,
            String fileName,
            byte[] body) throws IOException {
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Disposition: attachment; filename=\"" + fileName + "\"\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void sendFileDownload(
            OutputStream out,
            File file,
            String type) throws IOException {
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Disposition: attachment; filename=\""
                + file.getName().replace("\"", "") + "\"\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Content-Length: " + file.length() + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        byte[] buffer = new byte[128 * 1024];
        try (FileInputStream input = new FileInputStream(file)) {
            int count;
            while ((count = input.read(buffer)) >= 0) {
                out.write(buffer, 0, count);
            }
        }
        out.flush();
    }

    private static void sendBytes(
            OutputStream out,
            int code,
            String type,
            byte[] body,
            boolean withLength) throws IOException {
        String status = code == 204 ? "204 No Content"
                : code == 400 ? "400 Bad Request"
                : code == 404 ? "404 Not Found"
                : code == 503 ? "503 Service Unavailable"
                : "200 OK";
        String header = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + (withLength ? "Content-Length: " + body.length + "\r\n" : "")
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        if (code != 204) {
            out.write(body);
        }
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(128);
        int value;
        while ((value = in.read()) >= 0) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                out.write(value);
            }
            if (out.size() > 4096) {
                break;
            }
        }
        if (value < 0 && out.size() == 0) {
            return null;
        }
        return out.toString(StandardCharsets.US_ASCII.name());
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> values = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return values;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                values.put(decode(part), "");
            } else {
                values.put(decode(part.substring(0, eq)), decode(part.substring(eq + 1)));
            }
        }
        return values;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            return text;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
