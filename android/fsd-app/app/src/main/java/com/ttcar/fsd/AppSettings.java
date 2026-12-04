package com.ttcar.fsd;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;
import java.util.Map;

public final class AppSettings {
    public static final int SERVER_PORT = 8765;
    public static final int MAX_STEER_DEG_LIMIT = 20;
    private static final String PREFS = "ttcar_settings";

    private final SharedPreferences preferences;
    private String carHost = "192.168.1.200";
    private int carPort = 80;
    private int maxThrottle = 32;
    private int maxSteerDeg = 20;
    private float stopDistanceM = 0.55f;
    private float cameraHeightM = 0.16f;
    private float horizontalFovDeg = 69.0f;
    private String cameraId = "";
    private float obstacleHeightM = 0.04f;
    private float centeringWeight = 6.0f;
    private int launchBoostPct = 100;
    private int autoProcessFps = 4;
    private int streamFps = 10;
    private int streamQuality = 68;

    public AppSettings() {
        this(null);
    }

    public AppSettings(Context context) {
        preferences = context == null
                ? null
                : context.getApplicationContext()
                        .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized String carHost() {
        return carHost;
    }

    public synchronized boolean setCarEndpoint(String host, int port) {
        if (!validHost(host)) {
            return false;
        }
        String nextHost = host.trim();
        int nextPort = clamp(port, 1, 65535);
        if (nextHost.equals(carHost) && nextPort == carPort) {
            return false;
        }
        carHost = nextHost;
        carPort = nextPort;
        save();
        return true;
    }

    public synchronized int carPort() {
        return carPort;
    }

    public synchronized int maxThrottle() {
        return maxThrottle;
    }

    public synchronized int maxSteerDeg() {
        return maxSteerDeg;
    }

    public synchronized float stopDistanceM() {
        return stopDistanceM;
    }

    public synchronized float cameraHeightM() {
        return cameraHeightM;
    }

    public synchronized float horizontalFovDeg() {
        return horizontalFovDeg;
    }

    public synchronized void setHorizontalFovDeg(float value) {
        if (value >= 30.0f && value <= 140.0f) {
            horizontalFovDeg = value;
            save();
        }
    }

    public synchronized String cameraId() {
        return cameraId;
    }

    public synchronized void setCameraId(String value) {
        cameraId = value == null ? "" : value.trim();
        save();
    }

    public synchronized float obstacleHeightM() {
        return obstacleHeightM;
    }

    public synchronized float centeringWeight() {
        return centeringWeight;
    }

    public synchronized int launchBoostPct() {
        return launchBoostPct;
    }

    public synchronized int launchBreakawayThrottle(int steerDeg) {
        if (preferences == null) {
            return 0;
        }
        return clamp(
                preferences.getInt(
                        "launchBreakaway" + launchBucket(steerDeg),
                        0),
                0,
                100);
    }

    public synchronized void recordLaunchBreakaway(
            int steerDeg,
            int throttlePct) {
        if (preferences == null) {
            return;
        }
        preferences.edit()
                .putInt(
                        "launchBreakaway" + launchBucket(steerDeg),
                        clamp(throttlePct, 0, 100))
                .apply();
    }

    public synchronized int autoProcessFps() {
        return autoProcessFps;
    }

    public synchronized int streamFps() {
        return streamFps;
    }

    public synchronized int streamQuality() {
        return streamQuality;
    }

    public synchronized void update(Map<String, String> values) {
        String value;
        if ((value = values.get("host")) != null && validHost(value)) {
            carHost = value.trim();
        }
        if ((value = values.get("port")) != null) {
            carPort = clamp(parseInt(value, carPort), 1, 65535);
        }
        if ((value = values.get("maxThrottle")) != null) {
            maxThrottle = clamp(parseInt(value, maxThrottle), 5, 60);
        }
        if ((value = values.get("maxSteer")) != null) {
            maxSteerDeg = clamp(
                    parseInt(value, maxSteerDeg),
                    8,
                    MAX_STEER_DEG_LIMIT);
        }
        if ((value = values.get("stopDistance")) != null) {
            stopDistanceM = clamp(parseFloat(value, stopDistanceM), 0.0f, 1.20f);
        }
        if ((value = values.get("cameraHeight")) != null) {
            cameraHeightM = clamp(parseFloat(value, cameraHeightM), 0.06f, 0.70f);
        }
        if ((value = values.get("fov")) != null) {
            horizontalFovDeg = clamp(parseFloat(value, horizontalFovDeg), 30.0f, 140.0f);
        }
        if ((value = values.get("obstacleHeight")) != null) {
            obstacleHeightM = clamp(parseFloat(value, obstacleHeightM), 0.02f, 0.30f);
        }
        if ((value = values.get("centeringWeight")) != null) {
            centeringWeight = clamp(parseFloat(value, centeringWeight), 0.0f, 18.0f);
        }
        if ((value = values.get("launchBoost")) != null) {
            launchBoostPct = clamp(parseInt(value, launchBoostPct), 0, 100);
        }
        if ((value = values.get("autoFps")) != null) {
            autoProcessFps = clamp(parseInt(value, autoProcessFps), 1, 10);
        }
        if ((value = values.get("streamFps")) != null) {
            streamFps = clamp(parseInt(value, streamFps), 2, 15);
        }
        if ((value = values.get("streamQuality")) != null) {
            streamQuality = clamp(parseInt(value, streamQuality), 35, 90);
        }
        save();
    }

    private void load() {
        if (preferences == null) {
            return;
        }
        carHost = preferences.getString("host", carHost);
        carPort = clamp(preferences.getInt("port", carPort), 1, 65535);
        maxThrottle = clamp(preferences.getInt("maxThrottle", maxThrottle), 5, 60);
        maxSteerDeg = clamp(
                preferences.getInt("maxSteer", maxSteerDeg),
                8,
                MAX_STEER_DEG_LIMIT);
        stopDistanceM = clamp(
                preferences.getFloat("stopDistance", stopDistanceM),
                0.0f,
                1.20f);
        cameraHeightM = clamp(
                preferences.getFloat("cameraHeight", cameraHeightM),
                0.06f,
                0.70f);
        horizontalFovDeg = clamp(
                preferences.getFloat("fov", horizontalFovDeg),
                30.0f,
                140.0f);
        cameraId = preferences.getString("cameraId", cameraId);
        obstacleHeightM = clamp(
                preferences.getFloat("obstacleHeight", obstacleHeightM),
                0.02f,
                0.30f);
        centeringWeight = clamp(
                preferences.getFloat("centeringWeight", centeringWeight),
                0.0f,
                18.0f);
        launchBoostPct = clamp(
                preferences.getInt("launchBoost", launchBoostPct),
                0,
                100);
        if (!preferences.getBoolean("launchBoostAdaptiveV3", false)) {
            launchBoostPct = 100;
            preferences.edit()
                    .putInt("launchBoost", launchBoostPct)
                    .putBoolean("launchBoostAdaptiveV3", true)
                    .apply();
        }
        autoProcessFps = clamp(
                preferences.getInt("autoFps", autoProcessFps),
                1,
                10);
        streamFps = clamp(
                preferences.getInt("streamFps", streamFps),
                2,
                15);
        streamQuality = clamp(
                preferences.getInt("streamQuality", streamQuality),
                35,
                90);
    }

    private void save() {
        if (preferences == null) {
            return;
        }
        preferences.edit()
                .putString("host", carHost)
                .putInt("port", carPort)
                .putInt("maxThrottle", maxThrottle)
                .putInt("maxSteer", maxSteerDeg)
                .putFloat("stopDistance", stopDistanceM)
                .putFloat("cameraHeight", cameraHeightM)
                .putFloat("fov", horizontalFovDeg)
                .putString("cameraId", cameraId)
                .putFloat("obstacleHeight", obstacleHeightM)
                .putFloat("centeringWeight", centeringWeight)
                .putInt("launchBoost", launchBoostPct)
                .putInt("autoFps", autoProcessFps)
                .putInt("streamFps", streamFps)
                .putInt("streamQuality", streamQuality)
                .apply();
    }

    public synchronized String toJson() {
        return String.format(
                Locale.US,
                "{\"host\":\"%s\",\"port\":%d,\"maxThrottle\":%d,\"maxSteer\":%d,"
                        + "\"stopDistance\":%.3f,\"cameraHeight\":%.3f,"
                        + "\"fov\":%.1f,\"cameraId\":\"%s\",\"obstacleHeight\":%.3f,"
                        + "\"centeringWeight\":%.2f,\"launchBoost\":%d,\"autoFps\":%d,"
                        + "\"streamFps\":%d,\"streamQuality\":%d}",
                Json.escape(carHost),
                carPort,
                maxThrottle,
                maxSteerDeg,
                stopDistanceM,
                cameraHeightM,
                horizontalFovDeg,
                Json.escape(cameraId),
                obstacleHeightM,
                centeringWeight,
                launchBoostPct,
                autoProcessFps,
                streamFps,
                streamQuality);
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static float parseFloat(String value, float fallback) {
        try {
            return Float.parseFloat(value.trim());
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int launchBucket(int steerDeg) {
        int magnitude = Math.abs(steerDeg);
        int bucket = magnitude < 8 ? 0 : magnitude < 15 ? 1 : 2;
        return steerDeg < 0 ? bucket + 3 : bucket;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean validHost(String value) {
        String trimmed = value.trim();
        return trimmed.matches("[A-Za-z0-9._-]{1,64}");
    }
}
