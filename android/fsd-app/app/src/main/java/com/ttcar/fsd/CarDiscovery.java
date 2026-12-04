package com.ttcar.fsd;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CarDiscovery {
    private static final String TAG = "TtDiscovery";
    private static final int DISCOVERY_PORT = 3333;
    private static final int SOCKET_TIMEOUT_MS = 600;
    private static final long QUERY_INTERVAL_MS = 1500;
    private static final String QUERY = "TTCAR_DISCOVER";
    private static final Pattern PORT_PATTERN =
            Pattern.compile("\"port\"\\s*:\\s*(\\d{1,5})");

    private final Context context;
    private final AppSettings settings;
    private final DriveLogger driveLogger;
    private volatile boolean running;
    private volatile DatagramSocket socket;
    private volatile long lastSeenMs;
    private volatile String lastError = "";
    private WifiManager.MulticastLock multicastLock;
    private Thread thread;

    public CarDiscovery(Context context, AppSettings settings, DriveLogger driveLogger) {
        this.context = context.getApplicationContext();
        this.settings = settings;
        this.driveLogger = driveLogger;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        acquireMulticastLock();
        thread = new Thread(this::discoveryLoop, "car-discovery");
        thread.start();
        driveLogger.event("网络", "自动发现已启动: UDP " + DISCOVERY_PORT);
    }

    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        closeSocket();
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
        releaseMulticastLock();
        driveLogger.event("网络", "自动发现已停止");
    }

    public boolean recentlySeen() {
        return lastSeenMs > 0
                && SystemClock.elapsedRealtime() - lastSeenMs < 6000;
    }

    private void discoveryLoop() {
        while (running) {
            DatagramSocket local = null;
            try {
                local = new DatagramSocket(null);
                local.setReuseAddress(true);
                local.setBroadcast(true);
                local.bind(new InetSocketAddress(DISCOVERY_PORT));
                local.setSoTimeout(SOCKET_TIMEOUT_MS);
                socket = local;
                lastError = "";
                Log.i(TAG, "listening on UDP " + DISCOVERY_PORT);
                receiveLoop(local);
            } catch (Exception exc) {
                reportError(exc);
                sleep(1500);
            } finally {
                if (socket == local) {
                    socket = null;
                }
                if (local != null) {
                    local.close();
                }
            }
        }
    }

    private void receiveLoop(DatagramSocket local) throws SocketException {
        byte[] buffer = new byte[1024];
        long nextQuery = 0;
        while (running && socket == local) {
            long now = SystemClock.elapsedRealtime();
            if (now >= nextQuery) {
                try {
                    sendQueries(local);
                } catch (Exception exc) {
                    reportError(exc);
                }
                nextQuery = now + QUERY_INTERVAL_MS;
            }

            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                local.receive(packet);
                handlePacket(packet);
            } catch (SocketTimeoutException ignored) {
                // Periodic query keeps discovery active without busy-looping.
            } catch (Exception exc) {
                if (running && socket == local) {
                    reportError(exc);
                }
            }
        }
    }

    private void sendQueries(DatagramSocket local) throws Exception {
        Set<InetAddress> targets = new LinkedHashSet<>();
        boolean hasWirelessInterface = false;
        for (NetworkInterface networkInterface : Collections.list(
                NetworkInterface.getNetworkInterfaces())) {
            if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                continue;
            }
            if (!isWirelessInterface(networkInterface.getName())) {
                continue;
            }
            hasWirelessInterface = true;
            for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
                if (!(address.getAddress() instanceof Inet4Address)) {
                    continue;
                }
                InetAddress broadcast = address.getBroadcast();
                if (broadcast != null) {
                    targets.add(broadcast);
                }
            }
        }
        if (!hasWirelessInterface) {
            return;
        }
        targets.add(InetAddress.getByName("255.255.255.255"));
        byte[] query = QUERY.getBytes(StandardCharsets.US_ASCII);
        for (InetAddress target : targets) {
            local.send(new DatagramPacket(
                    query,
                    query.length,
                    target,
                    DISCOVERY_PORT));
        }
    }

    private void handlePacket(DatagramPacket packet) {
        String payload = new String(
                packet.getData(),
                packet.getOffset(),
                packet.getLength(),
                StandardCharsets.UTF_8);
        if (!payload.contains("\"service\":\"ttcar\"")) {
            return;
        }
        InetAddress source = packet.getAddress();
        if (!(source instanceof Inet4Address)
                || source.isLoopbackAddress()
                || source.isAnyLocalAddress()
                || !source.isSiteLocalAddress()) {
            return;
        }

        int port = 80;
        Matcher matcher = PORT_PATTERN.matcher(payload);
        if (matcher.find()) {
            try {
                port = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                port = 80;
            }
        }
        String host = source.getHostAddress();
        lastSeenMs = SystemClock.elapsedRealtime();
        if (settings.setCarEndpoint(host, port)) {
            String message = String.format(
                    Locale.US,
                    "自动发现车体: %s:%d",
                    host,
                    port);
            Log.i(TAG, message);
            driveLogger.event("网络", message);
        }
    }

    private void acquireMulticastLock() {
        try {
            WifiManager manager = (WifiManager) context.getSystemService(
                    Context.WIFI_SERVICE);
            if (manager == null) {
                return;
            }
            multicastLock = manager.createMulticastLock("ttcar-discovery");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
        } catch (RuntimeException exc) {
            reportError(exc);
        }
    }

    private void releaseMulticastLock() {
        if (multicastLock != null) {
            try {
                if (multicastLock.isHeld()) {
                    multicastLock.release();
                }
            } catch (RuntimeException ignored) {
            }
            multicastLock = null;
        }
    }

    private void closeSocket() {
        DatagramSocket old = socket;
        socket = null;
        if (old != null) {
            old.close();
        }
    }

    private void reportError(Exception exc) {
        String message = exc.getMessage() == null
                ? exc.getClass().getSimpleName()
                : exc.getMessage();
        if (message.equals(lastError)) {
            return;
        }
        lastError = message;
        Log.w(TAG, "discovery error", exc);
        driveLogger.event("网络", "自动发现异常: " + message);
    }

    private static boolean isWirelessInterface(String name) {
        String normalized = name == null ? "" : name.toLowerCase(Locale.US);
        return normalized.startsWith("wlan")
                || normalized.startsWith("swlan")
                || normalized.startsWith("wifi")
                || normalized.startsWith("ap")
                || normalized.contains("softap");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
