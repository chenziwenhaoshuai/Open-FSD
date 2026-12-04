package com.ttcar.fsd;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Locale;

public final class SensorCollector implements SensorEventListener {
    private final Context context;
    private final SensorManager sensorManager;
    private final LocationManager locationManager;
    private volatile float accelX;
    private volatile float accelY;
    private volatile float accelZ;
    private volatile float gyroX;
    private volatile float gyroY;
    private volatile float gyroZ;
    private volatile float yawRateDps;
    private volatile float headingDeg;
    private volatile float motionRms;
    private volatile float launchAccel;
    private volatile float gpsSpeed;
    private float gravityX;
    private float gravityY;
    private float gravityZ;
    private boolean gravityReady;
    private float smoothedLinearX;
    private float smoothedLinearY;
    private float smoothedLinearZ;
    private long lastAccelTimestampNs;
    private long lastGyroTimestampNs;
    private float yawBiasDps;
    private volatile int batteryPct = -1;
    private volatile double latitude = Double.NaN;
    private volatile double longitude = Double.NaN;
    private volatile float gpsAccuracy = -1;
    private volatile long gpsTimestampMs;
    private DataRecorder dataRecorder;
    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                batteryPct = Math.round(level * 100f / scale);
            }
        }
    };

    public SensorCollector(Context context) {
        this.context = context.getApplicationContext();
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
    }

    public void start() {
        Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        Sensor gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        Sensor magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        Sensor rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (accel != null) {
            sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
        }
        if (gyro != null) {
            sensorManager.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
        }
        if (magnetometer != null) {
            sensorManager.registerListener(
                    this,
                    magnetometer,
                    SensorManager.SENSOR_DELAY_GAME);
        }
        if (rotationVector != null) {
            sensorManager.registerListener(
                    this,
                    rotationVector,
                    SensorManager.SENSOR_DELAY_GAME);
        }
        context.registerReceiver(
                batteryReceiver,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        startLocation();
    }

    public void stop() {
        sensorManager.unregisterListener(this);
        try {
            context.unregisterReceiver(batteryReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        if (locationManager != null) {
            locationManager.removeUpdates(locationListener);
        }
    }

    private void startLocation() {
        if (Build.VERSION.SDK_INT >= 23
                && context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (locationManager == null) {
            return;
        }
        for (String provider : new String[]{
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER}) {
            try {
                locationManager.requestLocationUpdates(provider, 1000, 0.2f, locationListener);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private final android.location.LocationListener locationListener =
            new android.location.LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    latitude = location.getLatitude();
                    longitude = location.getLongitude();
                    gpsAccuracy = location.hasAccuracy() ? location.getAccuracy() : -1;
                    gpsSpeed = location.hasSpeed() ? location.getSpeed() : 0f;
                    gpsTimestampMs = location.getTime();
                    DataRecorder recorder = dataRecorder;
                    if (recorder != null) {
                        recorder.recordGps(
                                location.getElapsedRealtimeNanos(),
                                System.currentTimeMillis(),
                                location.getProvider() == null ? "" : location.getProvider(),
                                location.getLatitude(),
                                location.getLongitude(),
                                location.hasAltitude() ? location.getAltitude() : 0.0,
                                gpsSpeed,
                                location.hasBearing() ? location.getBearing() : 0f,
                                location.hasAccuracy() ? location.getAccuracy() : -1f,
                                location.hasVerticalAccuracy()
                                        ? location.getVerticalAccuracyMeters()
                                        : -1f,
                                location.getTime() <= 0
                                        ? -1L
                                        : Math.max(0L, System.currentTimeMillis() - location.getTime()));
                    }
                }

                @Override
                public void onProviderEnabled(String provider) {
                }

                @Override
                public void onProviderDisabled(String provider) {
                }

                @Override
                public void onStatusChanged(String provider, int status, android.os.Bundle extras) {
                }
            };

    @Override
    public void onSensorChanged(SensorEvent event) {
        DataRecorder recorder = dataRecorder;
        int accuracy = event.accuracy;
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            if (recorder != null) {
                recorder.recordImu(
                        event.timestamp,
                        "accel",
                        event.values[0],
                        event.values[1],
                        event.values[2],
                        0f,
                        accuracy);
            }
            float dt = 0.02f;
            if (lastAccelTimestampNs > 0) {
                dt = Math.max(
                        0.005f,
                        Math.min(0.10f,
                                (event.timestamp - lastAccelTimestampNs) / 1e9f));
            }
            lastAccelTimestampNs = event.timestamp;
            accelX = event.values[0];
            accelY = event.values[1];
            accelZ = event.values[2];
            if (!gravityReady) {
                gravityX = accelX;
                gravityY = accelY;
                gravityZ = accelZ;
                gravityReady = true;
            }
            float alpha = 0.96f;
            gravityX = gravityX * alpha + accelX * (1f - alpha);
            gravityY = gravityY * alpha + accelY * (1f - alpha);
            gravityZ = gravityZ * alpha + accelZ * (1f - alpha);
            float lx = accelX - gravityX;
            float ly = accelY - gravityY;
            float lz = accelZ - gravityZ;
            float instant = (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
            motionRms = motionRms * 0.88f + instant * 0.12f;

            float filterAlpha = (float) Math.exp(-dt / 0.22f);
            smoothedLinearX = smoothedLinearX * filterAlpha + lx * (1f - filterAlpha);
            smoothedLinearY = smoothedLinearY * filterAlpha + ly * (1f - filterAlpha);
            smoothedLinearZ = smoothedLinearZ * filterAlpha + lz * (1f - filterAlpha);
            float gravityNorm = (float) Math.sqrt(
                    gravityX * gravityX
                            + gravityY * gravityY
                            + gravityZ * gravityZ);
            if (gravityNorm > 1e-4f) {
                float vertical = (
                        smoothedLinearX * gravityX
                                + smoothedLinearY * gravityY
                                + smoothedLinearZ * gravityZ) / gravityNorm;
                float horizontalX =
                        smoothedLinearX - vertical * gravityX / gravityNorm;
                float horizontalY =
                        smoothedLinearY - vertical * gravityY / gravityNorm;
                float horizontalZ =
                        smoothedLinearZ - vertical * gravityZ / gravityNorm;
                launchAccel = (float) Math.sqrt(
                        horizontalX * horizontalX
                                + horizontalY * horizontalY
                                + horizontalZ * horizontalZ);
            } else {
                launchAccel = 0f;
            }
        } else if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            if (recorder != null) {
                recorder.recordImu(
                        event.timestamp,
                        "gyro",
                        event.values[0],
                        event.values[1],
                        event.values[2],
                        0f,
                        accuracy);
            }
            gyroX = event.values[0];
            gyroY = event.values[1];
            gyroZ = event.values[2];
            updateHeading(event.timestamp);
        } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            if (recorder != null) {
                recorder.recordImu(
                        event.timestamp,
                        "mag",
                        event.values[0],
                        event.values[1],
                        event.values[2],
                        0f,
                        accuracy);
            }
        } else if (event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            if (recorder != null) {
                recorder.recordImu(
                        event.timestamp,
                        "rotation_vector",
                        event.values[0],
                        event.values[1],
                        event.values[2],
                        event.values.length > 3 ? event.values[3] : 0f,
                        accuracy);
            }
        }
    }

    public void setDataRecorder(DataRecorder recorder) {
        dataRecorder = recorder;
    }

    private void updateHeading(long timestampNs) {
        float gravityNorm = (float) Math.sqrt(
                gravityX * gravityX
                        + gravityY * gravityY
                        + gravityZ * gravityZ);
        if (gravityNorm < 1e-4f) {
            lastGyroTimestampNs = timestampNs;
            return;
        }
        float yawRateRaw = (float) Math.toDegrees(
                (gyroX * gravityX + gyroY * gravityY + gyroZ * gravityZ)
                        / gravityNorm);
        float corrected = yawRateRaw - yawBiasDps;
        if (motionRms < 0.08f && Math.abs(corrected) < 2.0f) {
            yawBiasDps += corrected * 0.0015f;
            corrected = yawRateRaw - yawBiasDps;
        }

        float dt = 0.02f;
        if (lastGyroTimestampNs > 0) {
            dt = Math.max(
                    0.005f,
                    Math.min(
                            0.10f,
                            (timestampNs - lastGyroTimestampNs) / 1e9f));
        }
        lastGyroTimestampNs = timestampNs;
        yawRateDps = yawRateDps * 0.72f + corrected * 0.28f;
        headingDeg = wrapDegrees(headingDeg + corrected * dt);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    public String wifiIp() {
        try {
            for (NetworkInterface networkInterface : Collections.list(
                    NetworkInterface.getNetworkInterfaces())) {
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }
                String name = networkInterface.getName();
                if (!isWirelessInterface(name)) {
                    continue;
                }
                for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static boolean isWirelessInterface(String name) {
        String normalized = name == null ? "" : name.toLowerCase(Locale.US);
        return normalized.startsWith("wlan")
                || normalized.startsWith("swlan")
                || normalized.startsWith("wifi")
                || normalized.startsWith("ap")
                || normalized.contains("softap");
    }

    public String networkJson() {
        String ip = wifiIp();
        String ssid = "";
        ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager != null && manager.getActiveNetwork() != null) {
            LinkProperties props = manager.getLinkProperties(manager.getActiveNetwork());
            if (props != null) {
                ssid = props.getInterfaceName() == null ? "" : props.getInterfaceName();
            }
        }
        return String.format(
                Locale.US,
                "{\"ip\":\"%s\",\"interface\":\"%s\"}",
                Json.escape(ip),
                Json.escape(ssid));
    }

    public String sensorsJson() {
        float roll = rollDeg();
        float pitch = pitchDeg();
        long gpsAge = gpsAgeMs();
        return String.format(
                Locale.US,
                "{\"battery\":%d,\"roll\":%.2f,\"pitch\":%.2f,"
                        + "\"gyroX\":%.3f,\"gyroY\":%.3f,\"gyroZ\":%.3f,"
                        + "\"yawRate\":%.2f,\"heading\":%.2f,"
                        + "\"motionRms\":%.3f,\"launchAccel\":%.3f,"
                        + "\"gpsSpeed\":%.3f,"
                        + "\"lat\":%s,\"lon\":%s,\"gpsAccuracy\":%.1f,\"gpsAgeMs\":%d}",
                batteryPct,
                roll,
                pitch,
                gyroX,
                gyroY,
                gyroZ,
                yawRateDps,
                headingDeg,
                motionRms,
                launchAccel,
                gpsSpeed,
                Double.isFinite(latitude) ? String.format(Locale.US, "%.7f", latitude) : "null",
                Double.isFinite(longitude) ? String.format(Locale.US, "%.7f", longitude) : "null",
                gpsAccuracy,
                gpsAge);
    }

    public float rollDeg() {
        return (float) Math.toDegrees(Math.atan2(
                accelX,
                Math.hypot(accelY, accelZ)));
    }

    public float pitchDeg() {
        return (float) Math.toDegrees(Math.atan2(
                -accelY,
                Math.hypot(accelX, accelZ)));
    }

    public float motionRms() {
        return motionRms;
    }

    public float launchAccelMps2() {
        return launchAccel;
    }

    public float yawRateDps() {
        return yawRateDps;
    }

    public float headingDeg() {
        return headingDeg;
    }

    public void resetHeading() {
        headingDeg = 0f;
        yawRateDps = 0f;
        lastGyroTimestampNs = 0;
    }

    public float gpsSpeedMps() {
        return gpsSpeed;
    }

    public float gpsAccuracyM() {
        return gpsAccuracy;
    }

    public long gpsAgeMs() {
        return gpsTimestampMs == 0
                ? -1
                : Math.max(0, System.currentTimeMillis() - gpsTimestampMs);
    }

    private static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360f;
        if (wrapped > 180f) {
            wrapped -= 360f;
        } else if (wrapped < -180f) {
            wrapped += 360f;
        }
        return wrapped;
    }
}
