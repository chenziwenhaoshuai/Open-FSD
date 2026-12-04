package com.ttcar.fsd;

import java.util.Locale;

public final class VehicleController {
    public static final int MODE_STOP = 0;
    public static final int MODE_MANUAL = 1;
    public static final int MODE_AUTO = 2;

    private static final int SERVO_CENTER = 90;
    private static final int SERVO_MIN = 70;
    private static final int SERVO_MAX = 110;
    private static final int MANUAL_ABSOLUTE_MAX_PCT = 100;
    private static final long MANUAL_TIMEOUT_MS = 650;
    private static final long AUTO_TIMEOUT_MS = 900;
    private static final float LAUNCH_STALL_DELAY_S = 0.20f;
    private static final float LAUNCH_MOTION_CONFIRM_S = 0.18f;
    private static final float LAUNCH_ACCEL_THRESHOLD = 0.07f;
    private static final float LAUNCH_RAMP_PCT_PER_S = 55f;
    private static final float LAUNCH_WINDOW_S = 6.0f;
    private static final long LAUNCH_HOLD_MS = 900L;
    private static final int LAUNCH_ABSOLUTE_MAX_PCT = 100;
    private static final int LAUNCH_LEARN_MARGIN_PCT = 3;

    public static final class Command {
        public final int servo;
        public final int throttle;

        public Command(int servo, int throttle) {
            this.servo = servo;
            this.throttle = throttle;
        }
    }

    public static final class AutoTelemetry {
        public volatile String state = "关闭";
        public volatile float inferenceMs;
        public volatile float framesPerSecond;
        public volatile float pathFreeM;
        public volatile float centerErrorM;
        public volatile float clearanceM;
        public volatile float centerlineConfidence;
        public volatile float pathTangentDeg;
        public volatile float imuCorrectionDeg;
        public volatile float headingDeg;
        public volatile float yawRateDps;
        public volatile float depthMinM;
        public volatile float depthMedianM;
        public volatile float depthMaxM;
        public volatile float depthDisplayMinM;
        public volatile float depthDisplayMaxM;
        public volatile String depthBackend = "";
        public volatile int launchAssistPct;
        public volatile float motionRms;
        public volatile int obstacleCells;
        public volatile boolean groundHold;
        public volatile boolean ready;
        public volatile long frameTimestampMs;
        public volatile float[] pathX = new float[0];
        public volatile float[] pathY = new float[0];
    }

    private final AppSettings settings;
    private final AutoTelemetry autoTelemetry = new AutoTelemetry();
    private CarLink carLink;
    private SensorCollector sensors;
    private DriveLogger driveLogger;
    private DataRecorder dataRecorder;

    private int mode = MODE_STOP;
    private int manualSteerDeg;
    private int manualThrottle;
    private long manualStampMs;
    private int autoSteerDeg;
    private int autoThrottle;
    private long autoStampMs;
    private boolean autoReady;
    private boolean launchStarted;
    private boolean launchMotionSeen;
    private int launchSign;
    private int launchAssistPct;
    private int launchOutputThrottle;
    private int launchSteerDeg;
    private long launchTickMs;
    private long launchHoldUntilMs;
    private long launchQuietSinceMs;
    private long lastLaunchLogMs;
    private float launchElapsedS;
    private float launchMotionS;

    public VehicleController(AppSettings settings) {
        this.settings = settings;
    }

    public void attachCarLink(CarLink link) {
        carLink = link;
    }

    public void attachSensors(SensorCollector collector) {
        sensors = collector;
    }

    public void attachLogger(DriveLogger logger) {
        driveLogger = logger;
    }

    public void attachDataRecorder(DataRecorder recorder) {
        dataRecorder = recorder;
    }

    public synchronized void setMode(int nextMode) {
        if (nextMode < MODE_STOP || nextMode > MODE_AUTO) {
            return;
        }
        boolean modeChanged = mode != nextMode;
        int previousMode = mode;
        mode = nextMode;
        if (modeChanged) {
            manualThrottle = 0;
            autoThrottle = 0;
            resetLaunchAssist();
            if (dataRecorder != null) {
                dataRecorder.recordControl(
                        "mode_" + previousMode + "_to_" + nextMode,
                        0,
                        0,
                        mode);
            }
        }
        if (nextMode == MODE_MANUAL) {
            manualStampMs = System.currentTimeMillis();
        } else if (nextMode == MODE_AUTO) {
            autoStampMs = System.currentTimeMillis();
        }
    }

    public synchronized int mode() {
        return mode;
    }

    public synchronized void manualControl(int steerDeg, int throttlePct) {
        if (mode == MODE_STOP) {
            mode = MODE_MANUAL;
        }
        if (mode != MODE_MANUAL) {
            return;
        }
        int limit = settings.maxSteerDeg();
        manualSteerDeg = clamp(steerDeg, -limit, limit);
        manualThrottle = clamp(
                throttlePct,
                -MANUAL_ABSOLUTE_MAX_PCT,
                MANUAL_ABSOLUTE_MAX_PCT);
        manualStampMs = System.currentTimeMillis();
        if (dataRecorder != null) {
            dataRecorder.recordControl(
                    "manual_input",
                    manualSteerDeg,
                    manualThrottle,
                    mode);
        }
    }

    public synchronized void autoControl(int steerDeg, int throttlePct) {
        if (mode != MODE_AUTO) {
            return;
        }
        int limit = settings.maxSteerDeg();
        int throttleLimit = Math.min(
                60,
                settings.maxThrottle() + settings.launchBoostPct());
        autoSteerDeg = clamp(steerDeg, -limit, limit);
        autoThrottle = clamp(throttlePct, 0, throttleLimit);
        autoStampMs = System.currentTimeMillis();
        if (dataRecorder != null) {
            dataRecorder.recordControl(
                    "auto_output",
                    autoSteerDeg,
                    autoThrottle,
                    mode);
        }
    }

    public synchronized void setAutoReady(boolean ready) {
        autoReady = ready;
    }

    public AutoTelemetry autoTelemetry() {
        return autoTelemetry;
    }

    public synchronized Command currentCommand() {
        long now = System.currentTimeMillis();
        updateLaunchAssist(now);
        if (mode == MODE_STOP) {
            return new Command(SERVO_CENTER, 0);
        }
        if (mode == MODE_MANUAL) {
            if (now - manualStampMs > MANUAL_TIMEOUT_MS) {
                return new Command(SERVO_CENTER, 0);
            }
            return new Command(
                    clamp(SERVO_CENTER + manualSteerDeg, SERVO_MIN, SERVO_MAX),
                    withLaunchAssist(manualThrottle));
        }
        if (!autoReady || now - autoStampMs > AUTO_TIMEOUT_MS) {
            return new Command(SERVO_CENTER, 0);
        }
        return new Command(
                clamp(SERVO_CENTER + autoSteerDeg, SERVO_MIN, SERVO_MAX),
                withLaunchAssist(autoThrottle));
    }

    public synchronized int launchAssistPct() {
        return launchAssistPct;
    }

    private int requestedLaunchThrottle(long now) {
        if (mode == MODE_MANUAL
                && now - manualStampMs <= MANUAL_TIMEOUT_MS) {
            return manualThrottle;
        }
        if (mode == MODE_AUTO
                && autoReady
                && now - autoStampMs <= AUTO_TIMEOUT_MS) {
            return autoThrottle;
        }
        return 0;
    }

    private void updateLaunchAssist(long now) {
        int baseThrottle = requestedLaunchThrottle(now);
        int sign = Integer.signum(baseThrottle);
        if (baseThrottle <= 0 || settings.launchBoostPct() <= 0) {
            resetLaunchAssist();
            return;
        }
        if (launchSign != 0 && launchSign != sign) {
            resetLaunchAssist();
        }
        float launchAccel = sensors == null ? 0f : sensors.launchAccelMps2();
        float motionRms = sensors == null ? 0f : sensors.motionRms();
        boolean quiet = launchAccel < 0.03f && motionRms < 0.04f;
        if (quiet) {
            if (launchQuietSinceMs == 0L) {
                launchQuietSinceMs = now;
            }
        } else {
            launchQuietSinceMs = 0L;
        }
        if (launchMotionSeen
                && !launchStarted
                && now >= launchHoldUntilMs) {
            int baseMagnitude = Math.abs(baseThrottle);
            int learned = settings.launchBreakawayThrottle(launchSteerDeg);
            int sustain = learned <= 0
                    ? baseMagnitude
                    : Math.max(
                            baseMagnitude,
                            Math.min(
                                    launchOutputThrottle,
                                    Math.round(learned * 0.75f)));
            if (sustain < launchOutputThrottle) {
                launchOutputThrottle = sustain;
                launchAssistPct = Math.max(0, sustain - baseMagnitude);
            }
            if (launchQuietSinceMs > 0L
                    && now - launchQuietSinceMs >= 700L) {
                launchMotionSeen = false;
                logLaunch("检测到车辆再次静止，重新进入起步闭环");
            }
        }
        if (!launchStarted && !launchMotionSeen) {
            int baseMagnitude = Math.abs(baseThrottle);
            int maxLaunch = Math.min(
                    LAUNCH_ABSOLUTE_MAX_PCT,
                    baseMagnitude + settings.launchBoostPct());
            int learned = settings.launchBreakawayThrottle(
                    requestedLaunchSteer());
            int feedForward = learned <= 0
                    ? baseMagnitude
                    : Math.max(
                            baseMagnitude,
                            Math.min(maxLaunch, learned - 8));
            launchStarted = true;
            launchMotionSeen = false;
            launchSign = sign;
            launchSteerDeg = requestedLaunchSteer();
            launchOutputThrottle = Math.max(
                    launchOutputThrottle,
                    feedForward);
            launchAssistPct = Math.max(
                    0,
                    launchOutputThrottle - baseMagnitude);
            launchElapsedS = 0f;
            launchMotionS = 0f;
            launchTickMs = now;
            launchHoldUntilMs = 0L;
            if (launchAssistPct > 0) {
                logLaunch(String.format(
                        Locale.US,
                        "学习到该转向负载的起步油门 %d%%，本次预置到 T%d",
                        learned,
                        launchOutputThrottle));
            }
        }
        if (!launchStarted) {
            return;
        }
        float dt = launchTickMs <= 0
                ? 0f
                : Math.max(
                        0.01f,
                        Math.min(0.25f, (now - launchTickMs) / 1000f));
        launchTickMs = now;
        launchElapsedS += dt;

        boolean gpsMoving = sensors != null
                && sensors.gpsAccuracyM() > 0f
                && sensors.gpsAccuracyM() <= 8f
                && sensors.gpsAgeMs() <= 2000L
                && Math.abs(sensors.gpsSpeedMps()) >= 0.15f;
        boolean moving = launchAccel >= LAUNCH_ACCEL_THRESHOLD || gpsMoving;
        if (moving) {
            launchMotionS += dt;
        } else {
            launchMotionS = Math.max(0f, launchMotionS - dt * 1.5f);
        }
        if (launchElapsedS >= 0.20f
                && launchMotionS >= LAUNCH_MOTION_CONFIRM_S) {
            launchMotionSeen = true;
            launchStarted = false;
            launchHoldUntilMs = now + LAUNCH_HOLD_MS;
            int learned = Math.min(
                    LAUNCH_ABSOLUTE_MAX_PCT,
                    launchOutputThrottle + LAUNCH_LEARN_MARGIN_PCT);
            settings.recordLaunchBreakaway(
                    launchSteerDeg,
                    learned);
            logLaunch(String.format(
                    Locale.US,
                    "检测到起步，实际油门 T%d，记录该转向负载阈值 %d%%：IMU %.2f m/s²",
                    launchOutputThrottle,
                    learned,
                    launchAccel));
            return;
        }
        int baseMagnitude = Math.abs(baseThrottle);
        int maxLaunch = Math.min(
                LAUNCH_ABSOLUTE_MAX_PCT,
                baseMagnitude + settings.launchBoostPct());
        launchOutputThrottle = Math.max(launchOutputThrottle, baseMagnitude);
        if (launchElapsedS >= LAUNCH_STALL_DELAY_S) {
            float motionRatio = Math.min(
                    1f,
                    launchAccel / LAUNCH_ACCEL_THRESHOLD);
            int previous = launchOutputThrottle;
            launchOutputThrottle = Math.min(
                    maxLaunch,
                    Math.round(
                            launchOutputThrottle
                                    + LAUNCH_RAMP_PCT_PER_S
                                    * (1f - motionRatio)
                                    * dt));
            launchAssistPct = launchOutputThrottle - baseMagnitude;
            if (launchOutputThrottle > previous
                    && now - lastLaunchLogMs >= 250L) {
                lastLaunchLogMs = now;
                logLaunch(String.format(
                        Locale.US,
                        "基础油门 T%d 未检测到移动，闭环爬升到 T%d：IMU %.2f m/s²",
                        baseThrottle,
                        launchOutputThrottle,
                        launchAccel));
            }
        }
        if (launchElapsedS >= LAUNCH_WINDOW_S) {
            launchStarted = false;
            launchMotionSeen = true;
            launchHoldUntilMs = now;
            launchOutputThrottle = 0;
            launchAssistPct = 0;
            logLaunch("已到达起步油门上限仍未检测到移动，停止增扭");
        }
    }

    private int withLaunchAssist(int throttle) {
        if (throttle == 0
                || launchOutputThrottle <= Math.abs(throttle)
                || Integer.signum(throttle) != launchSign) {
            return throttle;
        }
        return launchSign * clamp(
                launchOutputThrottle,
                0,
                LAUNCH_ABSOLUTE_MAX_PCT);
    }

    private void resetLaunchAssist() {
        launchStarted = false;
        launchMotionSeen = false;
        launchSign = 0;
        launchAssistPct = 0;
        launchOutputThrottle = 0;
        launchSteerDeg = 0;
        launchTickMs = 0L;
        launchHoldUntilMs = 0L;
        launchQuietSinceMs = 0L;
        lastLaunchLogMs = 0L;
        launchElapsedS = 0f;
        launchMotionS = 0f;
    }

    private int requestedLaunchSteer() {
        return mode == MODE_AUTO ? autoSteerDeg : manualSteerDeg;
    }

    private void logLaunch(String message) {
        if (driveLogger != null) {
            driveLogger.event("起步", message);
        }
    }

    public synchronized String statusJson() {
        Command command = currentCommand();
        CarLink.Status car = carLink == null ? CarLink.Status.OFFLINE : carLink.status();
        AutoTelemetry auto = autoTelemetry;
        long frameAge = auto.frameTimestampMs <= 0
                ? -1
                : Math.max(0, System.currentTimeMillis() - auto.frameTimestampMs);
        return String.format(
                Locale.US,
                "{\"mode\":%d,\"modeName\":\"%s\","
                        + "\"command\":{\"servo\":%d,\"throttle\":%d},"
                        + "\"car\":{\"connected\":%s,\"host\":\"%s\","
                        + "\"angle\":%d,\"targetAngle\":%d,\"throttle\":%d,"
                        + "\"targetThrottle\":%d,\"drivePct\":%d,\"cmdAgeMs\":%d,"
                        + "\"error\":\"%s\"},"
                        + "\"auto\":{\"state\":\"%s\",\"ready\":%s,"
                        + "\"inferenceMs\":%.1f,\"fps\":%.1f,"
                        + "\"pathFree\":%.3f,\"centerError\":%.3f,"
                        + "\"centerlineConfidence\":%.3f,"
                        + "\"pathTangent\":%.2f,\"imuCorrection\":%.2f,"
                        + "\"heading\":%.2f,\"yawRate\":%.2f,"
                        + "\"clearance\":%.3f,\"obstacleCells\":%d,"
                        + "\"depthMin\":%.3f,\"depthMedian\":%.3f,"
                        + "\"depthMax\":%.3f,\"depthDisplayMin\":%.3f,"
                        + "\"depthDisplayMax\":%.3f,\"depthBackend\":\"%s\","
                        + "\"launchAssist\":%d,\"motionRms\":%.3f,"
                        + "\"launchAccel\":%.3f,"
                        + "\"groundHold\":%s,\"frameAgeMs\":%d,"
                        + "\"path\":%s},"
                        + "\"params\":%s}",
                mode,
                modeName(mode),
                command.servo,
                command.throttle,
                car.connected,
                Json.escape(settings.carHost()),
                car.angle,
                car.targetAngle,
                car.throttle,
                car.targetThrottle,
                car.drivePct,
                car.cmdAgeMs,
                Json.escape(car.error),
                Json.escape(auto.state),
                auto.ready,
                auto.inferenceMs,
                auto.framesPerSecond,
                auto.pathFreeM,
                auto.centerErrorM,
                auto.centerlineConfidence,
                auto.pathTangentDeg,
                auto.imuCorrectionDeg,
                auto.headingDeg,
                auto.yawRateDps,
                auto.clearanceM,
                auto.obstacleCells,
                auto.depthMinM,
                auto.depthMedianM,
                auto.depthMaxM,
                auto.depthDisplayMinM,
                auto.depthDisplayMaxM,
                Json.escape(auto.depthBackend),
                launchAssistPct,
                sensors == null ? auto.motionRms : sensors.motionRms(),
                sensors == null ? 0f : sensors.launchAccelMps2(),
                auto.groundHold,
                frameAge,
                pathJson(auto),
                settings.toJson());
    }

    private static String pathJson(AutoTelemetry telemetry) {
        float[] xs = telemetry.pathX;
        float[] ys = telemetry.pathY;
        int count = Math.min(xs == null ? 0 : xs.length, ys == null ? 0 : ys.length);
        StringBuilder out = new StringBuilder(count * 18 + 2);
        out.append('[');
        int stride = Math.max(1, count / 36);
        boolean first = true;
        for (int i = 0; i < count; i += stride) {
            if (!first) {
                out.append(',');
            }
            out.append('[')
                    .append(String.format(Locale.US, "%.3f", xs[i]))
                    .append(',')
                    .append(String.format(Locale.US, "%.3f", ys[i]))
                    .append(']');
            first = false;
        }
        out.append(']');
        return out.toString();
    }

    public static String modeName(int mode) {
        if (mode == MODE_MANUAL) {
            return "手动";
        }
        if (mode == MODE_AUTO) {
            return "自动";
        }
        return "停止";
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
