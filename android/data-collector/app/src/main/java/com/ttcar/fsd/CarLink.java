package com.ttcar.fsd;

import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CarLink {
    private static final String TAG = "TtCarLink";

    public static final class Status {
        public static final Status OFFLINE = new Status(
                false, 90, 90, 0, 0, 0, 0, "OFFLINE");
        public final boolean connected;
        public final int angle;
        public final int targetAngle;
        public final int throttle;
        public final int targetThrottle;
        public final int drivePct;
        public final int cmdAgeMs;
        public final String error;

        Status(
                boolean connected,
                int angle,
                int targetAngle,
                int throttle,
                int targetThrottle,
                int drivePct,
                int cmdAgeMs,
                String error) {
            this.connected = connected;
            this.angle = angle;
            this.targetAngle = targetAngle;
            this.throttle = throttle;
            this.targetThrottle = targetThrottle;
            this.drivePct = drivePct;
            this.cmdAgeMs = cmdAgeMs;
            this.error = error;
        }
    }

    private final AppSettings settings;
    private final Supplier<VehicleController.Command> commandSupplier;
    private final DriveLogger driveLogger;
    private DataRecorder dataRecorder;
    private final SecureRandom random = new SecureRandom();
    private final Object sendLock = new Object();
    private volatile boolean running;
    private volatile Socket socket;
    private volatile OutputStream output;
    private volatile Status status = Status.OFFLINE;
    private volatile long lastCommandSendMs;
    private Thread connectThread;
    private Thread statusThread;
    private Thread readerThread;
    private volatile String lastLoggedError = "";
    private volatile String activeHost = "";
    private volatile int activePort;

    public CarLink(
            AppSettings settings,
            Supplier<VehicleController.Command> commandSupplier,
            DriveLogger driveLogger) {
        this.settings = settings;
        this.commandSupplier = commandSupplier;
        this.driveLogger = driveLogger;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        driveLogger.event(
                "车辆",
                "连接车体控制器 ws://" + settings.carHost() + ":" + settings.carPort() + "/ws");
        connectThread = new Thread(this::connectLoop, "car-ws-send");
        statusThread = new Thread(this::statusLoop, "car-http-status");
        connectThread.start();
        statusThread.start();
    }

    public void setDataRecorder(DataRecorder recorder) {
        dataRecorder = recorder;
    }

    public void stop() {
        running = false;
        closeSocket();
        if (connectThread != null) {
            connectThread.interrupt();
        }
        if (statusThread != null) {
            statusThread.interrupt();
        }
        status = Status.OFFLINE;
        driveLogger.event("车辆", "车辆链路停止");
    }

    public Status status() {
        return status;
    }

    private void connectLoop() {
        while (running) {
            if (socket != null
                    && (!settings.carHost().equals(activeHost)
                    || settings.carPort() != activePort)) {
                closeSocket();
            }
            if (socket == null) {
                try {
                    connectWebSocket();
                } catch (Exception exc) {
                    setError(exc.getMessage() == null ? exc.getClass().getSimpleName() : exc.getMessage());
                    closeSocket();
                    sleep(900);
                    continue;
                }
            }
            if (socket != null) {
                VehicleController.Command command = commandSupplier.get();
                try {
                    sendText(String.format(
                            Locale.US,
                            "A%d,T%d",
                            command.servo,
                            command.throttle));
                    lastCommandSendMs = System.currentTimeMillis();
                    if (dataRecorder != null) {
                        dataRecorder.recordControl(
                                "esp_send",
                                command.servo - 90,
                                command.throttle,
                                -1);
                    }
                } catch (IOException exc) {
                    setError(exc.getMessage() == null ? "send failed" : exc.getMessage());
                    closeSocket();
                }
            }
            sleep(100);
        }
    }

    private void statusLoop() {
        Pattern angle = Pattern.compile("\"angle\"\\s*:\\s*(-?\\d+)");
        Pattern targetAngle = Pattern.compile("\"targetAngle\"\\s*:\\s*(-?\\d+)");
        Pattern throttle = Pattern.compile("\"throttle\"\\s*:\\s*(-?\\d+)");
        Pattern targetThrottle = Pattern.compile("\"targetThrottle\"\\s*:\\s*(-?\\d+)");
        Pattern drivePct = Pattern.compile("\"drivePct\"\\s*:\\s*(-?\\d+)");
        Pattern cmdAge = Pattern.compile("\"cmdAgeMs\"\\s*:\\s*(-?\\d+)");
        while (running) {
            String body = null;
            try {
                body = httpGet("http://" + settings.carHost() + ":"
                        + settings.carPort() + "/api/status");
            } catch (Exception exc) {
                if (socket == null) {
                    setError(exc.getMessage() == null ? "car unreachable" : exc.getMessage());
                }
            }
            if (body != null) {
                boolean ws = socket != null;
                Status nextStatus = new Status(
                        ws,
                        matchInt(angle, body, 90),
                        matchInt(targetAngle, body, 90),
                        matchInt(throttle, body, 0),
                        matchInt(targetThrottle, body, 0),
                        matchInt(drivePct, body, 0),
                        matchInt(cmdAge, body, 0),
                        ws ? "" : "WebSocket reconnecting");
                status = nextStatus;
                if (dataRecorder != null) {
                    dataRecorder.recordVehicleStatus(
                            nextStatus.angle,
                            nextStatus.targetAngle,
                            nextStatus.throttle,
                            nextStatus.targetThrottle,
                            nextStatus.drivePct,
                            nextStatus.cmdAgeMs,
                            nextStatus.connected,
                            nextStatus.error);
                }
            } else if (socket == null) {
                status = new Status(
                        false,
                        90,
                        90,
                        0,
                        0,
                        0,
                        0,
                        status.error);
            }
            sleep(200);
        }
    }

    private void connectWebSocket() throws IOException {
        String host = settings.carHost();
        int port = settings.carPort();
        Socket candidate = new Socket();
        candidate.connect(new InetSocketAddress(host, port), 1400);
        candidate.setTcpNoDelay(true);
        candidate.setSoTimeout(2200);

        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
        String request = "GET /ws HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Origin: http://" + host + "\r\n"
                + "\r\n";
        OutputStream out = candidate.getOutputStream();
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        InputStream in = candidate.getInputStream();
        ByteArrayOutputStream header = new ByteArrayOutputStream(512);
        int matched = 0;
        while (header.size() < 8192) {
            int value = in.read();
            if (value < 0) {
                break;
            }
            header.write(value);
            if ((matched == 0 || matched == 2) && value == '\r') {
                matched++;
            } else if ((matched == 1 || matched == 3) && value == '\n') {
                matched++;
                if (matched == 4) {
                    break;
                }
            } else {
                matched = value == '\r' ? 1 : 0;
            }
        }
        String response = header.toString(StandardCharsets.US_ASCII.name());
        if (!response.startsWith("HTTP/1.1 101")) {
            candidate.close();
            throw new IOException("ESP32 WebSocket handshake failed");
        }

        candidate.setSoTimeout(0);
        synchronized (sendLock) {
            socket = candidate;
            output = out;
            activeHost = host;
            activePort = port;
        }
        lastCommandSendMs = System.currentTimeMillis();
        status = new Status(
                true,
                status.angle,
                status.targetAngle,
                status.throttle,
                status.targetThrottle,
                status.drivePct,
                status.cmdAgeMs,
                "");
        readerThread = new Thread(() -> readLoop(candidate, in), "car-ws-read");
        readerThread.start();
        Log.i(TAG, "WebSocket connected to " + host);
        lastLoggedError = "";
        driveLogger.event("车辆", "车体控制器连接成功 " + host + ":" + settings.carPort());
    }

    private void readLoop(Socket source, InputStream in) {
        byte[] buffer = new byte[512];
        try {
            while (running && source == socket) {
                int count = in.read(buffer);
                if (count < 0) {
                    break;
                }
            }
        } catch (IOException exc) {
            if (running) {
                setError(exc.getMessage() == null ? "WebSocket closed" : exc.getMessage());
            }
        } finally {
            if (source == socket) {
                closeSocket();
            }
        }
    }

    private void sendText(String text) throws IOException {
        byte[] payload = text.getBytes(StandardCharsets.US_ASCII);
        if (payload.length > 125) {
            throw new IOException("command too long");
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        byte[] frame = new byte[6 + payload.length];
        frame[0] = (byte) 0x81;
        frame[1] = (byte) (0x80 | payload.length);
        System.arraycopy(mask, 0, frame, 2, 4);
        for (int i = 0; i < payload.length; i++) {
            frame[6 + i] = (byte) (payload[i] ^ mask[i & 3]);
        }
        synchronized (sendLock) {
            OutputStream out = output;
            if (out == null) {
                throw new IOException("WebSocket not connected");
            }
            out.write(frame);
            out.flush();
        }
    }

    private String httpGet(String urlText) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
        connection.setConnectTimeout(1200);
        connection.setReadTimeout(1200);
        connection.setUseCaches(false);
        connection.setRequestProperty("Connection", "close");
        try {
            int code = connection.getResponseCode();
            if (code != 200) {
                return null;
            }
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(512);
                byte[] buffer = new byte[512];
                int count;
                while ((count = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, count);
                    if (out.size() > 8192) {
                        break;
                    }
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            connection.disconnect();
        }
    }

    private void closeSocket() {
        Socket old;
        synchronized (sendLock) {
            old = socket;
            socket = null;
            output = null;
            activeHost = "";
            activePort = 0;
        }
        if (old != null) {
            try {
                old.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void setError(String message) {
        String normalized = message == null ? "OFFLINE" : message;
        Status old = status;
        status = new Status(
                socket != null,
                old.angle,
                old.targetAngle,
                old.throttle,
                old.targetThrottle,
                old.drivePct,
                old.cmdAgeMs,
                normalized);
        if (!normalized.equals(lastLoggedError)) {
            lastLoggedError = normalized;
            driveLogger.event("车辆", "车辆链路异常: " + normalized);
        }
    }

    private static int matchInt(Pattern pattern, String text, int fallback) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return fallback;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException ignored) {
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
