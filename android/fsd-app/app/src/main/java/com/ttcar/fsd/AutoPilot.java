package com.ttcar.fsd;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AutoPilot implements AutoCloseable {
    private static final String TAG = "TtAuto";
    private static final float MAP_FORWARD_MIN = 0.05f;
    private static final float MAP_FORWARD_MAX = 8.00f;
    private static final float MAP_HALF_WIDTH = 4.00f;
    private static final float MAP_RES = 0.04f;
    private static final int MAP_NX = Math.round(
            (MAP_FORWARD_MAX - MAP_FORWARD_MIN) / MAP_RES);
    private static final int MAP_NY = Math.round(2f * MAP_HALF_WIDTH / MAP_RES);
    private static final float WHEELBASE_M = 0.16f;
    private static final float HALF_WIDTH_M = 0.085f;
    private static final float SAFETY_MARGIN_M = 0.03f;
    private static final float PLANNER_START_M = 0.16f;
    private static final float PATH_LENGTH_M = 6.00f;
    private static final float PATH_STEP_M = 0.04f;
    private static final float PATH_STEER_HOLD_M = 1.10f;
    private static final float PATH_STEER_RELEASE_M = 3.00f;
    private static final float CENTER_LOOKAHEAD_M = 1.40f;
    private static final float FAR_CENTER_LOOKAHEAD_M = 4.00f;
    private static final float CENTERLINE_LOOKAHEAD_M = 7.60f;
    private static final float CENTERLINE_STEP_M = 0.08f;
    private static final float MIN_CORRIDOR_WIDTH_M = 0.24f;
    private static final float CENTERLINE_MAX_DELTA_M = 0.32f;
    private static final float MAX_STEER_RATE_DPS = 42f;
    private static final float IMU_HEADING_KP = 0.72f;
    private static final float IMU_YAW_RATE_KD = 0.12f;
    private static final float IMU_CURVE_YAW_RATE_KD = 0.045f;
    private static final float IMU_MAX_CORRECTION_DEG = 8f;
    private static final float INFLATE_RADIUS_M = HALF_WIDTH_M + SAFETY_MARGIN_M;

    public static final class Plan {
        float steerDeg;
        float targetSteerDeg;
        int throttlePct;
        int launchAssistPct;
        boolean stop;
        float pathFreeM;
        float centerErrorM;
        float clearanceM;
        float centerlineConfidence;
        float pathTangentDeg;
        float imuCorrectionDeg;
        float[] pathX = new float[0];
        float[] pathY = new float[0];
        String state = "关闭";
    }

    static final class Ground {
        float[] normal;
        float offset;
        float metersPerUnit;
        float[] forward;
        float[] left;
        float[] origin;
        float inlierRatio;
        float residualM;
        boolean hold;
        boolean metric;
    }

    static final class LocalMap {
        boolean[] occupied;
        float[] height;
        int obstacleCells;
    }

    private static final class Centerline {
        float[] x;
        float[] y;
        float confidence;
        float tangentDeg;
        float corridorWidthM;
    }

    private static final class FreeRun {
        float leftEdgeM;
        float rightEdgeM;
        boolean leftPhysical;
        boolean rightPhysical;
    }

    private static final class PathData {
        float[] x;
        float[] y;
        float[] distance;
    }

    private static final class Candidate {
        float steer;
        float[] x;
        float[] y;
        float validLength;
        float score;
    }

    private final Context context;
    private final VehicleController controller;
    private final AppSettings settings;
    private final DriveLogger driveLogger;
    private final SensorCollector sensors;
    private final DepthEngine depthEngine;
    private final VisionRenderer visionRenderer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Random random = new Random(7);
    private Ground previousGround;
    private Ground pendingGround;
    private int pendingGroundFrames;
    private int holdFrames;
    private boolean lastGroundHoldActive;
    private long previousFrameTimestampMs;
    private float inferenceFps;
    private float previousSteer;
    private float[] previousCenterlineValues = new float[0];
    private float previousHalfWidthM = -1f;
    private float straightHeadingReferenceDeg;
    private int straightHeadingFrames;
    private long lastStabilityLogMs;
    private int lastMode = VehicleController.MODE_STOP;
    private volatile boolean running;
    private String lastLoggedState = "";
    private long lastGroundLogMs;

    public AutoPilot(
            Context context,
            VehicleController controller,
            AppSettings settings,
            DriveLogger driveLogger,
            SensorCollector sensors,
            FrameHub frameHub) {
        this.context = context.getApplicationContext();
        this.controller = controller;
        this.settings = settings;
        this.driveLogger = driveLogger;
        this.sensors = sensors;
        depthEngine = new DepthEngine(this.context);
        visionRenderer = new VisionRenderer(frameHub, settings);
    }

    public void start() {
        start(null);
    }

    public void start(Runnable onInitialized) {
        if (running) {
            return;
        }
        running = true;
        driveLogger.event("感知", "开始加载 Depth Anything V2 单帧深度模型");
        executor.execute(() -> {
            boolean loaded = depthEngine.initialize();
            if (!loaded) {
                controller.autoTelemetry().state = "深度模型错误";
                driveLogger.event("感知", "深度模型加载失败: " + depthEngine.error());
            } else {
                driveLogger.event(
                        "感知",
                        String.format(
                                Locale.US,
                                "Depth Anything V2 加载完成，耗时 %.0f 毫秒，后端=%s",
                                depthEngine.modelLoadMs(),
                                depthEngine.acceleration()));
            }
            if (onInitialized != null) {
                onInitialized.run();
            }
        });
    }

    public void onFrame(Bitmap frame) {
        if (!running) {
            frame.recycle();
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            frame.recycle();
            return;
        }
        executor.execute(() -> {
            try {
                processFrame(frame);
            } catch (Exception exc) {
                Log.e(TAG, "processFrame", exc);
                driveLogger.log("异常", exc);
                safeStop("自动控制故障");
            } finally {
                frame.recycle();
                busy.set(false);
            }
        });
    }

    private void processFrame(Bitmap frame) {
        if (!depthEngine.ready()) {
            safeStop(depthEngine.error().isEmpty() ? "深度模型加载中" : "深度模型错误");
            return;
        }
        int mode = controller.mode();
        if (mode == VehicleController.MODE_AUTO && lastMode != VehicleController.MODE_AUTO) {
            previousSteer = 0f;
            holdFrames = 0;
            straightHeadingFrames = 0;
            straightHeadingReferenceDeg = 0f;
            sensors.resetHeading();
            driveLogger.event("循迹", "进入自动模式：重置 IMU 航向基准，直线段启用航向/横摆闭环");
        }
        lastMode = mode;

        DepthEngine.DepthFrame depth = depthEngine.infer(frame);
        if (depth == null) {
            safeStop("深度推理失败");
            return;
        }
        visionRenderer.renderDepth(depth);
        long now = System.currentTimeMillis();
        float dt = 1f / Math.max(settings.autoProcessFps(), 1);
        if (previousFrameTimestampMs > 0) {
            long deltaMs = Math.max(1L, now - previousFrameTimestampMs);
            float instant = 1000f / deltaMs;
            inferenceFps = inferenceFps <= 0
                    ? instant
                    : inferenceFps * 0.8f + instant * 0.2f;
            dt = deltaMs / 1000f;
        }
        previousFrameTimestampMs = now;
        VehicleController.AutoTelemetry telemetry = controller.autoTelemetry();
        telemetry.inferenceMs = depth.inferenceMs;
        telemetry.framesPerSecond = inferenceFps;
        telemetry.depthMinM = depth.minMeters;
        telemetry.depthMedianM = depth.medianMeters;
        telemetry.depthMaxM = depth.maxMeters;
        telemetry.depthDisplayMinM = depth.displayMinMeters;
        telemetry.depthDisplayMaxM = depth.displayMaxMeters;
        telemetry.depthBackend = depthEngine.acceleration();
        telemetry.frameTimestampMs = now;

        Ground ground;
        try {
            ground = fitAndTrackGround(depth, dt, now);
        } catch (RuntimeException exc) {
            holdFrames++;
            if (previousGround != null) {
                Ground held = previousGround;
                held.hold = true;
                ground = held;
            } else {
                safeStop("搜索地面");
                return;
            }
        }
        if (ground.hold) {
            holdFrames++;
        } else {
            holdFrames = 0;
            previousGround = ground;
        }

        LocalMap map = buildMap(depth, ground);
        Centerline centerline = buildCenterline(map);
        Plan plan = plan(map, centerline, dt);
        plan.clearanceM = Math.min(plan.clearanceM, rayClearance(map, 0f));
        boolean groundHoldActive = holdFrames >= 3;
        if (groundHoldActive) {
            plan.stop = true;
            plan.throttlePct = 0;
            plan.state = "地面保持";
            if (!lastGroundHoldActive) {
                driveLogger.event(
                        "判停",
                        String.format(
                                Locale.US,
                                "进入地面保持：holdFrames=%d 路径=%.2f米 障碍格=%d 候选=%s",
                                holdFrames,
                                plan.pathFreeM,
                                map.obstacleCells,
                                pendingGroundFrames > 0
                                        ? "连续稳定" + pendingGroundFrames + "帧"
                                        : "无稳定候选"));
            }
        } else if (lastGroundHoldActive) {
            driveLogger.event(
                    "判停",
                    String.format(
                            Locale.US,
                            "退出地面保持：holdFrames=%d 状态=%s",
                            holdFrames,
                            plan.state));
        }
        lastGroundHoldActive = groundHoldActive;

        boolean autoMode = mode == VehicleController.MODE_AUTO;
        plan.launchAssistPct = controller.launchAssistPct();
        if (plan.launchAssistPct > 0) {
            plan.state = plan.state + " · 起步助力";
        }

        telemetry.pathFreeM = plan.pathFreeM;
        telemetry.centerErrorM = plan.centerErrorM;
        telemetry.clearanceM = plan.clearanceM;
        telemetry.centerlineConfidence = plan.centerlineConfidence;
        telemetry.pathTangentDeg = plan.pathTangentDeg;
        telemetry.imuCorrectionDeg = plan.imuCorrectionDeg;
        telemetry.headingDeg = sensors.headingDeg();
        telemetry.yawRateDps = sensors.yawRateDps();
        telemetry.obstacleCells = map.obstacleCells;
        telemetry.groundHold = ground.hold;
        telemetry.launchAssistPct = controller.launchAssistPct();
        telemetry.motionRms = sensors.motionRms();
        telemetry.pathX = plan.pathX;
        telemetry.pathY = plan.pathY;
        telemetry.frameTimestampMs = now;
        telemetry.state = plan.state;
        visionRenderer.renderSr(ground, map, plan);

        telemetry.ready = autoMode && !plan.stop;
        controller.setAutoReady(telemetry.ready);
        if (autoMode) {
            controller.autoControl(
                    Math.round(plan.steerDeg),
                    plan.stop ? 0 : plan.throttlePct);
        }
    }

    private void safeStop(String state) {
        VehicleController.AutoTelemetry telemetry = controller.autoTelemetry();
        telemetry.state = state;
        telemetry.ready = false;
        telemetry.pathX = new float[0];
        telemetry.pathY = new float[0];
        telemetry.frameTimestampMs = System.currentTimeMillis();
        controller.setAutoReady(false);
        if (controller.mode() == VehicleController.MODE_AUTO) {
            controller.autoControl(0, 0);
        }
        if (!lastLoggedState.equals(state)) {
            lastLoggedState = state;
            Log.i(TAG, "auto state -> " + state);
            driveLogger.event("感知", "自动状态变更: " + state);
        }
    }

    public void resetPerception(String source) {
        if (!running) {
            resetPerceptionState(source);
            return;
        }
        executor.execute(() -> resetPerceptionState(source));
    }

    private void resetPerceptionState(String source) {
        previousGround = null;
        pendingGround = null;
        pendingGroundFrames = 0;
        holdFrames = 0;
        lastGroundHoldActive = false;
        previousSteer = 0f;
        previousCenterlineValues = new float[0];
        previousHalfWidthM = -1f;
        straightHeadingReferenceDeg = 0f;
        straightHeadingFrames = 0;
        sensors.resetHeading();
        depthEngine.resetTemporal();
        controller.setAutoReady(false);
        VehicleController.AutoTelemetry telemetry = controller.autoTelemetry();
        telemetry.state = "重新搜索地面";
        telemetry.ready = false;
        telemetry.groundHold = false;
        if (controller.mode() == VehicleController.MODE_AUTO) {
            controller.autoControl(0, 0);
        }
        String origin = source == null || source.isEmpty() ? "本地" : source;
        driveLogger.event("复位", origin + "请求重置感知：清除地面跟踪、转向锁定和居中历史");
    }

    private Ground fitAndTrackGround(
            DepthEngine.DepthFrame depth,
            float dt,
            long now) {
        Ground candidate = fitGround(depth);
        boolean absoluteValid = absoluteGroundValid(candidate);
        if (absoluteValid) {
            if (pendingGround == null
                    || groundAngle(pendingGround, candidate) > 12f) {
                pendingGround = copyGround(candidate);
                pendingGroundFrames = 1;
            } else {
                pendingGround = copyGround(candidate);
                pendingGroundFrames++;
            }
        } else {
            pendingGround = null;
            pendingGroundFrames = 0;
        }
        if (previousGround == null) {
            if (!absoluteValid) {
                logGroundCandidate("initial", candidate, "no previous ground");
                throw new RuntimeException("ground quality");
            }
            if (pendingGroundFrames < 3) {
                logGroundCandidate(
                        "initial-confirm",
                        candidate,
                        String.format(
                                Locale.US,
                                "waiting for stable candidate %d/3",
                                pendingGroundFrames));
                throw new RuntimeException("ground confirmation");
            }
            candidate.hold = false;
            pendingGround = null;
            pendingGroundFrames = 0;
            driveLogger.event(
                    "地面",
                    String.format(
                            Locale.US,
                            "初始锁定：内点=%.3f 残差=%.4f 候选=%.2f米",
                            candidate.inlierRatio,
                            candidate.residualM,
                            candidate.offset * candidate.metersPerUnit));
            return candidate;
        }
        boolean temporalValid = absoluteValid
                && temporalGroundValid(previousGround, candidate, dt);
        if (absoluteValid && (temporalValid || pendingGroundFrames >= 3)) {
            if (!temporalValid) {
                driveLogger.event(
                        "地面",
                        String.format(
                                Locale.US,
                                "重新锁定：连续%d帧稳定候选，旧跟踪夹角=%.1f度 内点=%.3f 残差=%.4f",
                                pendingGroundFrames,
                                groundAngle(previousGround, candidate),
                                candidate.inlierRatio,
                                candidate.residualM));
                pendingGround = null;
                pendingGroundFrames = 0;
                candidate.hold = false;
                return candidate;
            }
            float normalAlpha = 0.22f;
            float offsetAlpha = 0.18f;
            float[] normal = new float[3];
            for (int i = 0; i < 3; i++) {
                normal[i] = previousGround.normal[i] * (1f - normalAlpha)
                        + candidate.normal[i] * normalAlpha;
            }
            normalize(normal);
            float offset = previousGround.offset * (1f - offsetAlpha)
                    + candidate.offset * offsetAlpha;
            Ground smoothed = createGround(
                    normal,
                    offset,
                    candidate.inlierRatio,
                    candidate.residualM,
                    false,
                    candidate.metric);
            pendingGround = null;
            pendingGroundFrames = 0;
            return smoothed;
        }
        logGroundCandidate(
                "tracking",
                candidate,
                String.format(
                        Locale.US,
                        "absolute=%s temporal=%s angle=%.1f pending=%d",
                        absoluteValid,
                        temporalValid,
                        groundAngle(previousGround, candidate),
                        pendingGroundFrames));
        Ground held = copyGround(previousGround);
        held.hold = true;
        held.inlierRatio = candidate.inlierRatio;
        held.residualM = candidate.residualM;
        return held;
    }

    private void logGroundCandidate(String reason, Ground ground, String detail) {
        long now = System.currentTimeMillis();
        if (now - lastGroundLogMs < 1100) {
            return;
        }
        lastGroundLogMs = now;
        float pitch = (float) Math.toDegrees(Math.atan2(
                ground.normal[2],
                Math.hypot(ground.normal[0], ground.normal[1])));
        float roll = (float) Math.toDegrees(Math.atan2(
                ground.normal[0],
                -ground.normal[1]));
        Log.i(
                TAG,
                String.format(
                        Locale.US,
                        "ground %s rejected: inliers=%.3f residual=%.4f pitch=%.1f roll=%.1f ny=%.3f hold=%s",
                        reason,
                        ground.inlierRatio,
                        ground.residualM,
                        pitch,
                        roll,
                        ground.normal[1],
                        ground.hold));
        driveLogger.event(
                "地面",
                String.format(
                        Locale.US,
                        "候选拒绝(%s)：内点=%.3f 残差=%.4f 俯仰=%.1f 横滚=%.1f ny=%.3f %s",
                        reason,
                        ground.inlierRatio,
                        ground.residualM,
                        pitch,
                        roll,
                        ground.normal[1],
                        detail));
    }

    private Ground fitGround(DepthEngine.DepthFrame depth) {
        int width = depth.width;
        int height = depth.height;
        float focal = width / (2f * (float) Math.tan(
                Math.toRadians(settings.horizontalFovDeg()) * 0.5f));
        float cx = width * 0.5f;
        float cy = height * 0.5f;
        int maxSamples = (height / 3 + 1) * (width / 3 + 1);
        float[] px = new float[maxSamples];
        float[] py = new float[maxSamples];
        float[] pz = new float[maxSamples];
        float[] norms = new float[maxSamples];
        int count = 0;
        int edgeX = Math.max(4, Math.round(width * 0.05f));
        int startY = Math.max(1, Math.round(height * 0.68f));
        int endY = Math.min(height - 2, Math.round(height * 0.96f));
        for (int y = startY; y <= endY; y += 3) {
            for (int x = edgeX; x < width - edgeX; x += 3) {
                float d = depth.meters[y * width + x];
                if (d <= 0.05f || d >= (depth.metric ? 40f : 0.995f)) {
                    continue;
                }
                float z = depth.metric ? d : 1f / Math.max(d, 0.03f);
                float rayX = (x - cx) / focal;
                float rayY = (y - cy) / focal;
                px[count] = rayX * z;
                py[count] = rayY * z;
                pz[count] = z;
                norms[count] = (float) Math.sqrt(
                        px[count] * px[count]
                                + py[count] * py[count]
                                + pz[count] * pz[count]);
                count++;
            }
        }
        if (count < 30) {
            throw new RuntimeException("not enough ground points");
        }
        if (!depth.metric) {
            float[] sortedNorms = Arrays.copyOf(norms, count);
            Arrays.sort(sortedNorms);
            float medianNorm = sortedNorms[count / 2];
            if (!(medianNorm > 1e-5f)) {
                throw new RuntimeException("invalid depth scale");
            }
            for (int i = 0; i < count; i++) {
                px[i] /= medianNorm;
                py[i] /= medianNorm;
                pz[i] /= medianNorm;
            }
        }

        float[] bestNormal = null;
        float bestOffset = 0f;
        int bestCount = -1;
        int sampleCap = Math.min(count, 4000);
        int iterations = 150;
        for (int iter = 0; iter < iterations; iter++) {
            int i0 = random.nextInt(sampleCap);
            int i1 = random.nextInt(sampleCap);
            int i2 = random.nextInt(sampleCap);
            if (i0 == i1 || i1 == i2 || i0 == i2) {
                continue;
            }
            float ax = px[i1] - px[i0];
            float ay = py[i1] - py[i0];
            float az = pz[i1] - pz[i0];
            float bx = px[i2] - px[i0];
            float by = py[i2] - py[i0];
            float bz = pz[i2] - pz[i0];
            float nx = ay * bz - az * by;
            float ny = az * bx - ax * bz;
            float nz = ax * by - ay * bx;
            float norm = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (norm < 1e-7f) {
                continue;
            }
            nx /= norm;
            ny /= norm;
            nz /= norm;
            float offset = -(nx * px[i0] + ny * py[i0] + nz * pz[i0]);
            if (offset < 0f) {
                nx = -nx;
                ny = -ny;
                nz = -nz;
                offset = -offset;
            }
            if (ny > -0.65f) {
                continue;
            }
            int inliers = 0;
            for (int i = 0; i < sampleCap; i++) {
                float dist = Math.abs(nx * px[i] + ny * py[i] + nz * pz[i] + offset);
                if (dist < 0.02f) {
                    inliers++;
                }
            }
            if (inliers > bestCount) {
                bestCount = inliers;
                bestNormal = new float[]{nx, ny, nz};
                bestOffset = offset;
            }
        }
        if (bestNormal == null || bestCount < 20) {
            throw new RuntimeException("ground plane fit failed");
        }
        float[] inlierX = new float[count];
        float[] inlierY = new float[count];
        float[] inlierZ = new float[count];
        int inlierCount = 0;
        float sumX = 0f;
        float sumY = 0f;
        float sumZ = 0f;
        for (int i = 0; i < count; i++) {
            float dist = Math.abs(
                    bestNormal[0] * px[i]
                            + bestNormal[1] * py[i]
                            + bestNormal[2] * pz[i]
                            + bestOffset);
            if (dist < 0.02f) {
                inlierX[inlierCount] = px[i];
                inlierY[inlierCount] = py[i];
                inlierZ[inlierCount] = pz[i];
                sumX += px[i];
                sumY += py[i];
                sumZ += pz[i];
                inlierCount++;
            }
        }
        if (inlierCount < 20) {
            throw new RuntimeException("ground inliers");
        }
        float meanX = sumX / inlierCount;
        float meanY = sumY / inlierCount;
        float meanZ = sumZ / inlierCount;
        double[][] cov = new double[3][3];
        for (int i = 0; i < inlierCount; i++) {
            double x = inlierX[i] - meanX;
            double y = inlierY[i] - meanY;
            double z = inlierZ[i] - meanZ;
            cov[0][0] += x * x;
            cov[0][1] += x * y;
            cov[0][2] += x * z;
            cov[1][1] += y * y;
            cov[1][2] += y * z;
            cov[2][2] += z * z;
        }
        cov[1][0] = cov[0][1];
        cov[2][0] = cov[0][2];
        cov[2][1] = cov[1][2];
        double[] refined = smallestEigenvector(cov);
        float[] normal = new float[]{
                (float) refined[0],
                (float) refined[1],
                (float) refined[2]
        };
        normalize(normal);
        float offset = -(normal[0] * meanX + normal[1] * meanY + normal[2] * meanZ);
        if (offset < 0) {
            normal[0] = -normal[0];
            normal[1] = -normal[1];
            normal[2] = -normal[2];
            offset = -offset;
        }
        if (offset <= 1e-4f || normal[1] > -0.65f) {
            normal = bestNormal;
            offset = -(
                    normal[0] * meanX
                            + normal[1] * meanY
                            + normal[2] * meanZ);
            if (offset < 0) {
                normal[0] = -normal[0];
                normal[1] = -normal[1];
                normal[2] = -normal[2];
                offset = -offset;
            }
        }
        int inliers = 0;
        float[] residual = new float[count];
        int residualCount = 0;
        for (int i = 0; i < count; i++) {
            float dist = Math.abs(
                    normal[0] * px[i]
                            + normal[1] * py[i]
                            + normal[2] * pz[i]
                            + offset);
            if (dist < 0.02f) {
                inliers++;
                residual[residualCount++] = dist;
            }
        }
        float medianResidual = 0f;
        if (residualCount > 0) {
            Arrays.sort(residual, 0, residualCount);
            medianResidual = residual[residualCount / 2];
        }
        return createGround(
                normal,
                offset,
                inliers / (float) count,
                medianResidual,
                false,
                depth.metric);
    }

    private Ground createGround(
            float[] normal,
            float offset,
            float inlierRatio,
            float residual,
            boolean hold,
            boolean metric) {
        normalize(normal);
        if (offset < 0) {
            normal[0] = -normal[0];
            normal[1] = -normal[1];
            normal[2] = -normal[2];
            offset = -offset;
        }
        float[] forward = new float[]{0f, 0f, 1f};
        float dot = dot(forward, normal);
        for (int i = 0; i < 3; i++) {
            forward[i] -= dot * normal[i];
        }
        normalize(forward);
        if (forward[2] < 0) {
            forward[0] = -forward[0];
            forward[1] = -forward[1];
            forward[2] = -forward[2];
        }
        float[] left = cross(normal, forward);
        normalize(left);
        Ground ground = new Ground();
        ground.normal = normal;
        ground.offset = offset;
        ground.metersPerUnit = metric
                ? 1f
                : settings.cameraHeightM() / Math.max(offset, 1e-6f);
        ground.forward = forward;
        ground.left = left;
        ground.origin = new float[]{
                -offset * normal[0],
                -offset * normal[1],
                -offset * normal[2]
        };
        ground.inlierRatio = inlierRatio;
        ground.residualM = residual;
        ground.hold = hold;
        ground.metric = metric;
        return ground;
    }

    private boolean absoluteGroundValid(Ground ground) {
        float pitch = (float) Math.toDegrees(Math.atan2(
                ground.normal[2],
                Math.hypot(ground.normal[0], ground.normal[1])));
        float roll = (float) Math.toDegrees(Math.atan2(
                ground.normal[0],
                -ground.normal[1]));
        float minInlierRatio = ground.metric ? 0.55f : 0.28f;
        return ground.inlierRatio >= minInlierRatio
                && ground.residualM <= 0.012f
                && ground.normal[1] <= -0.86f
                && (!ground.metric
                || (ground.offset >= 0.04f && ground.offset <= 2.0f))
                && pitch >= -40f
                && pitch <= 40f
                && Math.abs(roll) <= 20f;
    }

    private boolean temporalGroundValid(Ground previous, Ground candidate, float dt) {
        float dot = dot(previous.normal, candidate.normal);
        if (dot <= 0f) {
            return false;
        }
        float angle = (float) Math.toDegrees(Math.acos(
                Math.max(-1f, Math.min(1f, dot))));
        return angle <= 60f * Math.max(dt, 0.05f);
    }

    private static float groundAngle(Ground first, Ground second) {
        float dot = dot(first.normal, second.normal);
        return (float) Math.toDegrees(Math.acos(
                Math.max(-1f, Math.min(1f, dot))));
    }

    private LocalMap buildMap(DepthEngine.DepthFrame depth, Ground ground) {
        int width = depth.width;
        int height = depth.height;
        float focal = width / (2f * (float) Math.tan(
                Math.toRadians(settings.horizontalFovDeg()) * 0.5f));
        float cx = width * 0.5f;
        float cy = height * 0.5f;
        int[] counts = new int[MAP_NX * MAP_NY];
        float[] heights = new float[MAP_NX * MAP_NY];
        int edgeX = Math.max(4, Math.round(width * 0.05f));
        for (int y = 0; y < height; y += 2) {
            for (int x = edgeX; x < width - edgeX; x += 2) {
                float d = depth.meters[y * width + x];
                if (d <= 0.05f || d >= (depth.metric ? 40f : 0.997f)) {
                    continue;
                }
                float z = depth.metric ? d : 1f / Math.max(d, 0.03f);
                float pointX = (x - cx) / focal * z;
                float pointY = (y - cy) / focal * z;
                float pointZ = z;
                float heightUnits =
                        pointX * ground.normal[0]
                                + pointY * ground.normal[1]
                                + pointZ * ground.normal[2]
                                + ground.offset;
                float heightM = heightUnits * ground.metersPerUnit;
                float groundX = pointX - heightUnits * ground.normal[0];
                float groundY = pointY - heightUnits * ground.normal[1];
                float groundZ = pointZ - heightUnits * ground.normal[2];
                float relX = groundX - ground.origin[0];
                float relY = groundY - ground.origin[1];
                float relZ = groundZ - ground.origin[2];
                float forward = dot(new float[]{relX, relY, relZ}, ground.forward)
                        * ground.metersPerUnit;
                float lateral = dot(new float[]{relX, relY, relZ}, ground.left)
                        * ground.metersPerUnit;
                if (forward <= 0.02f
                        || forward >= MAP_FORWARD_MAX + 0.4f
                        || Math.abs(lateral) >= MAP_HALF_WIDTH + 0.3f
                        || forward <= PLANNER_START_M
                        || heightM <= settings.obstacleHeightM()) {
                    continue;
                }
                int ix = (int) Math.floor((forward - MAP_FORWARD_MIN) / MAP_RES);
                int iy = (int) Math.floor((lateral + MAP_HALF_WIDTH) / MAP_RES);
                if (ix >= 0 && ix < MAP_NX && iy >= 0 && iy < MAP_NY) {
                    int index = ix * MAP_NY + iy;
                    counts[index]++;
                    heights[index] = Math.max(
                            heights[index],
                            Math.min(1.2f, heightM));
                }
            }
        }
        boolean[] occupied = new boolean[MAP_NX * MAP_NY];
        int obstacleCells = 0;
        for (int i = 0; i < occupied.length; i++) {
            int ix = i / MAP_NY;
            int iy = i - ix * MAP_NY;
            float forward = MAP_FORWARD_MIN + (ix + 0.5f) * MAP_RES;
            int required = forward > 7.0f ? 1 : 2;
            boolean farPointSupported = forward <= 5.5f
                    || hasDepthSupport(counts, ix, iy);
            if (counts[i] >= required && farPointSupported) {
                occupied[i] = true;
                obstacleCells++;
            }
        }
        boolean[] inflated = occupied.clone();
        int radius = Math.max(1, Math.round(INFLATE_RADIUS_M / MAP_RES));
        int radius2 = radius * radius;
        for (int ix = 0; ix < MAP_NX; ix++) {
            for (int iy = 0; iy < MAP_NY; iy++) {
                int index = ix * MAP_NY + iy;
                if (!occupied[index]) {
                    continue;
                }
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dy = -radius; dy <= radius; dy++) {
                        if (dx * dx + dy * dy > radius2) {
                            continue;
                        }
                        int nx = ix + dx;
                        int ny = iy + dy;
                        if (nx >= 0 && nx < MAP_NX && ny >= 0 && ny < MAP_NY) {
                            int target = nx * MAP_NY + ny;
                            inflated[target] = true;
                            heights[target] = Math.max(heights[target], heights[index]);
                        }
                    }
                }
            }
        }
        LocalMap map = new LocalMap();
        map.occupied = inflated;
        map.height = heights;
        map.obstacleCells = obstacleCells;
        return map;
    }

    private static boolean hasDepthSupport(int[] counts, int ix, int iy) {
        for (int dx = -1; dx <= 1; dx++) {
            int nx = ix + dx;
            if (nx < 0 || nx >= MAP_NX) {
                continue;
            }
            int row = nx * MAP_NY;
            for (int dy = -1; dy <= 1; dy++) {
                int ny = iy + dy;
                if ((dx != 0 || dy != 0)
                        && ny >= 0
                        && ny < MAP_NY
                        && counts[row + ny] > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private Centerline buildCenterline(LocalMap map) {
        float maxForward = Math.min(
                CENTERLINE_LOOKAHEAD_M,
                MAP_FORWARD_MAX - MAP_RES * 0.5f);
        int count = Math.max(
                2,
                (int) Math.floor(
                        (maxForward - PLANNER_START_M) / CENTERLINE_STEP_M) + 1);
        float[] x = new float[count];
        float[] y = new float[count];
        float[] pairedHalfWidths = new float[count];
        int pairedCount = 0;
        float halfWidth = previousHalfWidthM > 0f ? previousHalfWidthM : -1f;
        float predicted = previousCenterlineValues.length > 0
                ? previousCenterlineValues[0]
                : 0f;
        float confidenceSum = 0f;
        for (int i = 0; i < count; i++) {
            float forward = PLANNER_START_M + i * CENTERLINE_STEP_M;
            x[i] = forward;
            int ix = (int) Math.floor((forward - MAP_FORWARD_MIN) / MAP_RES);
            if (ix < 0 || ix >= MAP_NX) {
                y[i] = predicted;
                continue;
            }
            FreeRun run = findCentralFreeRun(map, ix, predicted);
            float target = predicted * 0.985f;
            float confidence = 0f;
            boolean bounded = false;
            if (run != null) {
                float width = run.leftEdgeM - run.rightEdgeM;
                bounded = run.leftPhysical || run.rightPhysical;
                if (run.leftPhysical && run.rightPhysical) {
                    target = 0.5f * (run.leftEdgeM + run.rightEdgeM);
                    confidence = 1f;
                    halfWidth = Math.max(0.12f, width * 0.5f);
                    if (width >= MIN_CORRIDOR_WIDTH_M && width <= 7.6f) {
                        pairedHalfWidths[pairedCount++] = halfWidth;
                    }
                } else if (run.rightPhysical) {
                    target = halfWidth > 0f
                            ? run.rightEdgeM + halfWidth
                            : Math.max(predicted, run.rightEdgeM + MAP_RES);
                    confidence = halfWidth > 0f ? 0.56f : 0.16f;
                } else if (run.leftPhysical) {
                    target = halfWidth > 0f
                            ? run.leftEdgeM - halfWidth
                            : Math.min(predicted, run.leftEdgeM - MAP_RES);
                    confidence = halfWidth > 0f ? 0.56f : 0.16f;
                }
            }
            if (bounded) {
                target = Math.max(
                        -MAP_HALF_WIDTH + MAP_RES,
                        Math.min(MAP_HALF_WIDTH - MAP_RES, target));
                float delta = target - predicted;
                if (Math.abs(delta) > CENTERLINE_MAX_DELTA_M) {
                    target = predicted
                            + Math.signum(delta) * CENTERLINE_MAX_DELTA_M;
                }
            }
            float previousFrame = i < previousCenterlineValues.length
                    ? previousCenterlineValues[i]
                    : target;
            float temporalAlpha = confidence >= 0.9f
                    ? 0.58f
                    : confidence > 0.1f ? 0.34f : 0.14f;
            float filtered = previousFrame
                    + temporalAlpha * (target - previousFrame);
            if (i > 0) {
                filtered = y[i - 1] * 0.24f + filtered * 0.76f;
            }
            y[i] = filtered;
            confidenceSum += confidence;
            predicted = filtered;
        }
        if (pairedCount >= 3) {
            float[] widths = Arrays.copyOf(pairedHalfWidths, pairedCount);
            Arrays.sort(widths);
            float medianHalfWidth = widths[pairedCount / 2];
            previousHalfWidthM = previousHalfWidthM <= 0f
                    ? medianHalfWidth
                    : previousHalfWidthM * 0.82f + medianHalfWidth * 0.18f;
        }
        Centerline line = new Centerline();
        line.x = x;
        line.y = y;
        line.confidence = confidenceSum / count;
        float tangentStart = Math.min(maxForward, 1.15f);
        float tangentEnd = Math.min(maxForward, 2.85f);
        if (tangentEnd > tangentStart + 0.2f) {
            float y0 = interp(x, y, tangentStart);
            float y1 = interp(x, y, tangentEnd);
            line.tangentDeg = (float) Math.toDegrees(
                    Math.atan2(y1 - y0, tangentEnd - tangentStart));
        }
        line.corridorWidthM = previousHalfWidthM > 0f
                ? previousHalfWidthM * 2f
                : 0f;
        previousCenterlineValues = Arrays.copyOf(y, y.length);
        return line;
    }

    private static FreeRun findCentralFreeRun(
            LocalMap map,
            int ix,
            float predictedCenter) {
        int row = ix * MAP_NY;
        FreeRun best = null;
        float bestScore = -Float.MAX_VALUE;
        int start = -1;
        for (int iy = 0; iy <= MAP_NY; iy++) {
            boolean free = iy < MAP_NY && !map.occupied[row + iy];
            if (free && start < 0) {
                start = iy;
                continue;
            }
            if (free || start < 0) {
                continue;
            }
            int end = iy - 1;
            float rightEdge = -MAP_HALF_WIDTH + start * MAP_RES;
            float leftEdge = -MAP_HALF_WIDTH + (end + 1) * MAP_RES;
            if (leftEdge - rightEdge >= MIN_CORRIDOR_WIDTH_M) {
                FreeRun run = new FreeRun();
                run.rightEdgeM = rightEdge;
                run.leftEdgeM = leftEdge;
                run.rightPhysical = start > 0 && map.occupied[row + start - 1];
                run.leftPhysical = end + 1 < MAP_NY
                        && map.occupied[row + end + 1];
                float center = 0.5f * (leftEdge + rightEdge);
                boolean containsPredicted =
                        predictedCenter >= rightEdge && predictedCenter <= leftEdge;
                boolean containsVehicle = rightEdge <= 0f && leftEdge >= 0f;
                float score = (leftEdge - rightEdge) * 0.10f
                        - Math.abs(center - predictedCenter) * 1.70f
                        - Math.abs(center) * 0.04f
                        + (containsPredicted ? 2.40f : 0f)
                        + (containsVehicle ? 0.35f : 0f);
                if (score > bestScore) {
                    bestScore = score;
                    best = run;
                }
            }
            start = -1;
        }
        return best;
    }

    private Plan plan(LocalMap map, Centerline centerline, float dt) {
        Plan plan = new Plan();
        if (centerline.x == null || centerline.x.length < 2) {
            plan.stop = true;
            plan.state = "无可通行走廊";
            return plan;
        }
        int maxSteer = settings.maxSteerDeg();
        List<Candidate> candidates = new ArrayList<>();
        Candidate best = null;
        for (int steer = -maxSteer; steer <= maxSteer; steer += 2) {
            Candidate candidate = arcCandidate(map, centerline, steer);
            candidates.add(candidate);
            if (best == null || candidate.score > best.score) {
                best = candidate;
            }
        }

        List<Candidate> valid = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.validLength >= 0.22f
                    && candidate.validLength >= HALF_WIDTH_M + 0.02f) {
                valid.add(candidate);
            }
        }
        if (!valid.isEmpty()) {
            float maxProgress = 0f;
            for (Candidate candidate : valid) {
                maxProgress = Math.max(maxProgress, candidate.validLength);
            }
            float preferredProgress = Math.max(
                    0.85f,
                    maxProgress - 0.45f);
            List<Candidate> preferred = new ArrayList<>();
            for (Candidate candidate : valid) {
                if (candidate.validLength >= preferredProgress) {
                    preferred.add(candidate);
                }
            }
            List<Candidate> pool = preferred.isEmpty() ? valid : preferred;
            best = pool.get(0);
            for (Candidate candidate : pool) {
                if (candidate.score > best.score) {
                    best = candidate;
                }
            }
        }
        if (best == null) {
            plan.stop = true;
            plan.state = "无安全路径";
            return plan;
        }

        float centerClearance = Math.min(
                rayClearance(map, -HALF_WIDTH_M * 0.6f),
                Math.min(
                        rayClearance(map, 0f),
                        rayClearance(map, HALF_WIDTH_M * 0.6f)));
        plan.stop = valid.isEmpty()
                || best.validLength < settings.stopDistanceM()
                || centerClearance < 0.12f;
        float visualCenterError = centerError(
                buildPath(best.steer),
                centerline,
                CENTER_LOOKAHEAD_M);
        float imuCorrection = imuStraightSteeringCorrection(
                centerline,
                best.steer,
                visualCenterError,
                dt);
        float targetSteer = best.steer + imuCorrection;
        targetSteer = Math.max(-maxSteer, Math.min(maxSteer, targetSteer));
        float maxSteerDelta = MAX_STEER_RATE_DPS * Math.max(dt, 1f / 30f);
        if (targetSteer - previousSteer > maxSteerDelta) {
            targetSteer = previousSteer + maxSteerDelta;
        } else if (targetSteer - previousSteer < -maxSteerDelta) {
            targetSteer = previousSteer - maxSteerDelta;
        }
        float alpha = Math.max(0f, Math.min(1f, dt / 0.30f));
        float steering = previousSteer + alpha * (targetSteer - previousSteer);
        if (Math.abs(steering) < 0.55f && Math.abs(targetSteer) < 0.75f) {
            steering = 0f;
        }
        steering = Math.max(-maxSteer, Math.min(maxSteer, steering));
        previousSteer = steering;

        int throttle = 0;
        if (!plan.stop) {
            float clearance = Math.min(best.validLength, centerClearance);
            float normalized = Math.max(0f, Math.min(
                    1f,
                    (clearance - settings.stopDistanceM()) / 0.9f));
            int maxThrottle = settings.maxThrottle();
            throttle = Math.round(12f + (maxThrottle - 12f) * normalized);
            if (Math.abs(steering) > 12f) {
                throttle = Math.min(throttle, 22);
            }
            throttle = Math.max(0, Math.min(maxThrottle, throttle));
        }
        PathData finalPath = buildPath(steering);
        plan.steerDeg = steering;
        plan.targetSteerDeg = targetSteer;
        plan.centerlineConfidence = centerline.confidence;
        plan.pathTangentDeg = centerline.tangentDeg;
        plan.imuCorrectionDeg = imuCorrection;
        plan.throttlePct = throttle;
        plan.pathFreeM = best.validLength;
        plan.centerErrorM = centerError(
                finalPath,
                centerline,
                CENTER_LOOKAHEAD_M);
        plan.clearanceM = Math.min(best.validLength, centerClearance);
        plan.pathX = finalPath.x;
        plan.pathY = finalPath.y;
        if (plan.stop) {
            plan.state = "安全停车";
        } else if (Math.abs(steering) > 3f) {
            plan.state = steering > 0 ? "左转避障" : "右转避障";
        } else if (Math.abs(imuCorrection) >= 0.25f) {
            plan.state = "直线保持 · IMU";
        } else {
            plan.state = "居中行驶";
        }
        long now = System.currentTimeMillis();
        if (controller.mode() == VehicleController.MODE_AUTO
                && now - lastStabilityLogMs >= 1800L) {
            lastStabilityLogMs = now;
            driveLogger.event(
                    "循迹",
                    String.format(
                            Locale.US,
                            "航向=%.1f° 横摆=%.1f°/s IMU修正=%.1f° 走廊置信=%.2f 切线=%.1f° 走廊宽=%.2f米 中心误差=%.2f米 转向=%.1f°",
                            sensors.headingDeg(),
                            sensors.yawRateDps(),
                            imuCorrection,
                            centerline.confidence,
                            centerline.tangentDeg,
                            centerline.corridorWidthM,
                            plan.centerErrorM,
                            steering));
        }
        return plan;
    }

    private float imuStraightSteeringCorrection(
            Centerline centerline,
            float visualSteerDeg,
            float visualCenterErrorM,
            float dt) {
        float heading = sensors.headingDeg();
        float yawRate = sensors.yawRateDps();
        boolean straightPath = Math.abs(centerline.tangentDeg) <= 6.5f
                && Math.abs(visualSteerDeg) <= 3.2f
                && visualCenterErrorM <= 0.22f;
        if (!straightPath) {
            straightHeadingFrames = 0;
            float follow = Math.max(0f, Math.min(1f, dt / 0.80f));
            float referenceDelta = wrapDegrees(
                    heading - straightHeadingReferenceDeg);
            straightHeadingReferenceDeg = wrapDegrees(
                    straightHeadingReferenceDeg + referenceDelta * follow);
            float damping = -IMU_CURVE_YAW_RATE_KD * yawRate;
            return Math.max(-2f, Math.min(2f, damping));
        }
        straightHeadingFrames++;
        if (straightHeadingFrames < 2) {
            return 0f;
        }
        float ramp = Math.min(1f, (straightHeadingFrames - 1) / 3f);
        float headingError = wrapDegrees(
                heading - straightHeadingReferenceDeg);
        float correction = -IMU_HEADING_KP * headingError
                - IMU_YAW_RATE_KD * yawRate;
        correction = Math.max(
                -IMU_MAX_CORRECTION_DEG,
                Math.min(IMU_MAX_CORRECTION_DEG, correction));
        return correction * ramp;
    }

    private Candidate arcCandidate(LocalMap map, Centerline centerline, float steer) {
        PathData path = buildPath(steer);
        float[] xs = path.x;
        float[] ys = path.y;
        int blocked = -1;
        for (int i = 0; i < xs.length; i++) {
            if (occupied(map, xs[i], ys[i])) {
                blocked = i;
                break;
            }
        }
        float validLength = blocked < 0
                ? path.distance[path.distance.length - 1]
                : path.distance[Math.max(0, blocked - 1)];
        float mean = 0f;
        float p90 = 0f;
        float look = 0f;
        float farLook = 0f;
        if (centerline.x != null && centerline.x.length >= 2) {
            float[] errors = new float[xs.length];
            int scoreCount = 0;
            for (int i = 0; i < xs.length; i++) {
                if (xs[i] < centerline.x[0]
                        || xs[i] > centerline.x[centerline.x.length - 1]) {
                    continue;
                }
                float target = interp(centerline.x, centerline.y, xs[i]);
                errors[scoreCount] = Math.abs(ys[i] - target);
                mean += errors[scoreCount];
                scoreCount++;
            }
            if (scoreCount > 0) {
                mean /= scoreCount;
                Arrays.sort(errors, 0, scoreCount);
                p90 = errors[(int) Math.min(
                        scoreCount - 1,
                        scoreCount * 0.9f)];
            }
            float lookDistance = Math.min(
                    CENTER_LOOKAHEAD_M,
                    path.distance[path.distance.length - 1]);
            float lookX = pathXAtDistance(path, lookDistance);
            look = Math.abs(
                    pathYAtDistance(path, lookDistance)
                            - interp(centerline.x, centerline.y, lookX));
            float farDistance = Math.min(
                    FAR_CENTER_LOOKAHEAD_M,
                    path.distance[path.distance.length - 1]);
            float farX = pathXAtDistance(path, farDistance);
            farLook = Math.abs(
                    pathYAtDistance(path, farDistance)
                            - interp(centerline.x, centerline.y, farX));
        }
        Candidate candidate = new Candidate();
        candidate.steer = steer;
        candidate.x = xs;
        candidate.y = ys;
        candidate.validLength = validLength;
        candidate.score = validLength
                + Math.min(validLength, 0.6f) * 0.8f
                - settings.centeringWeight()
                * (1.20f * look + 0.62f * farLook
                + 0.12f * mean + 0.06f * p90)
                - Math.abs(steer) / Math.max(settings.maxSteerDeg(), 1f) * 0.55f
                - Math.abs(steer - previousSteer)
                / Math.max(settings.maxSteerDeg(), 1f) * 0.26f;
        if (validLength < 0.22f || validLength < HALF_WIDTH_M + 0.02f) {
            candidate.score -= 2f;
        }
        return candidate;
    }

    private float rayClearance(LocalMap map, float lateral) {
        for (float forward = PLANNER_START_M;
             forward < MAP_FORWARD_MAX - 0.2f;
             forward += MAP_RES * 0.5f) {
            if (occupied(map, forward, lateral)) {
                return forward;
            }
        }
        return MAP_FORWARD_MAX - 0.2f;
    }

    private static boolean occupied(LocalMap map, float forward, float lateral) {
        int ix = (int) Math.floor((forward - MAP_FORWARD_MIN) / MAP_RES);
        int iy = (int) Math.floor((lateral + MAP_HALF_WIDTH) / MAP_RES);
        if (ix < 0 || ix >= MAP_NX || iy < 0 || iy >= MAP_NY) {
            return true;
        }
        return map.occupied[ix * MAP_NY + iy];
    }

    private static PathData buildPath(float steerDeg) {
        int steps = Math.max(
                2,
                (int) Math.ceil(PATH_LENGTH_M / PATH_STEP_M) + 1);
        PathData path = new PathData();
        path.x = new float[steps];
        path.y = new float[steps];
        path.distance = new float[steps];
        float delta = (float) Math.toRadians(steerDeg);
        float heading = 0f;
        float x = PLANNER_START_M;
        float y = 0f;
        float step = PATH_LENGTH_M / (steps - 1);
        for (int i = 0; i < steps; i++) {
            float distance = i * step;
            path.x[i] = x;
            path.y[i] = y;
            path.distance[i] = distance;
            if (i == steps - 1) {
                break;
            }
            float steering = steeringAtDistance(
                    distance + step * 0.5f,
                    delta);
            float nextHeading = heading
                    + (float) Math.tan(steering) / WHEELBASE_M * step;
            float midHeading = 0.5f * (heading + nextHeading);
            x += (float) Math.cos(midHeading) * step;
            y += (float) Math.sin(midHeading) * step;
            heading = nextHeading;
        }
        return path;
    }

    private static float steeringAtDistance(float distance, float delta) {
        if (distance < PATH_STEER_HOLD_M) {
            return delta;
        }
        if (distance < PATH_STEER_HOLD_M + PATH_STEER_RELEASE_M) {
            float t = (distance - PATH_STEER_HOLD_M) / PATH_STEER_RELEASE_M;
            t = Math.max(0f, Math.min(1f, t));
            float release = 1f - t * t * (3f - 2f * t);
            return delta * release;
        }
        return 0f;
    }

    private static float centerError(
            PathData path,
            Centerline centerline,
            float lookahead) {
        if (centerline.x == null || centerline.x.length < 2) {
            return 0f;
        }
        float distance = Math.min(
                Math.max(0f, lookahead),
                path.distance[path.distance.length - 1]);
        float x = pathXAtDistance(path, distance);
        return Math.abs(
                pathYAtDistance(path, distance)
                        - interp(centerline.x, centerline.y, x));
    }

    private static float pathXAtDistance(PathData path, float distance) {
        distance = Math.max(
                0f,
                Math.min(path.distance[path.distance.length - 1], distance));
        int index = pathIndexAtDistance(path, distance);
        if (index <= 0) {
            return path.x[0];
        }
        if (index >= path.distance.length) {
            return path.x[path.x.length - 1];
        }
        float previousDistance = path.distance[index - 1];
        float nextDistance = path.distance[index];
        float t = (distance - previousDistance)
                / Math.max(1e-6f, nextDistance - previousDistance);
        return path.x[index - 1] + (path.x[index] - path.x[index - 1]) * t;
    }

    private static float pathYAtDistance(PathData path, float distance) {
        distance = Math.max(
                0f,
                Math.min(path.distance[path.distance.length - 1], distance));
        int index = pathIndexAtDistance(path, distance);
        if (index <= 0) {
            return path.y[0];
        }
        if (index >= path.distance.length) {
            return path.y[path.y.length - 1];
        }
        float previousDistance = path.distance[index - 1];
        float nextDistance = path.distance[index];
        float t = (distance - previousDistance)
                / Math.max(1e-6f, nextDistance - previousDistance);
        return path.y[index - 1] + (path.y[index] - path.y[index - 1]) * t;
    }

    private static int pathIndexAtDistance(PathData path, float distance) {
        int low = 0;
        int high = path.distance.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (path.distance[mid] < distance) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    private static float interp(float[] xs, float[] ys, float x) {
        if (x <= xs[0]) {
            return ys[0];
        }
        if (x >= xs[xs.length - 1]) {
            return ys[ys.length - 1];
        }
        int low = 0;
        int high = xs.length - 1;
        while (low + 1 < high) {
            int mid = (low + high) >>> 1;
            if (xs[mid] <= x) {
                low = mid;
            } else {
                high = mid;
            }
        }
        float span = Math.max(1e-6f, xs[high] - xs[low]);
        float t = (x - xs[low]) / span;
        return ys[low] + (ys[high] - ys[low]) * t;
    }

    private static Ground copyGround(Ground source) {
        Ground copy = new Ground();
        copy.normal = source.normal.clone();
        copy.offset = source.offset;
        copy.metersPerUnit = source.metersPerUnit;
        copy.forward = source.forward.clone();
        copy.left = source.left.clone();
        copy.origin = source.origin.clone();
        copy.inlierRatio = source.inlierRatio;
        copy.residualM = source.residualM;
        copy.hold = source.hold;
        copy.metric = source.metric;
        return copy;
    }

    private static double[] smallestEigenvector(double[][] covariance) {
        double[][] a = new double[3][3];
        double[][] v = new double[3][3];
        for (int i = 0; i < 3; i++) {
            System.arraycopy(covariance[i], 0, a[i], 0, 3);
            v[i][i] = 1.0;
        }
        for (int iteration = 0; iteration < 24; iteration++) {
            int p = 0;
            int q = 1;
            double max = Math.abs(a[0][1]);
            if (Math.abs(a[0][2]) > max) {
                max = Math.abs(a[0][2]);
                p = 0;
                q = 2;
            }
            if (Math.abs(a[1][2]) > max) {
                max = Math.abs(a[1][2]);
                p = 1;
                q = 2;
            }
            if (max < 1e-12) {
                break;
            }
            double theta = 0.5 * Math.atan2(
                    2.0 * a[p][q],
                    a[q][q] - a[p][p]);
            double c = Math.cos(theta);
            double s = Math.sin(theta);
            double app = a[p][p];
            double aqq = a[q][q];
            double apq = a[p][q];
            a[p][p] = c * c * app - 2.0 * s * c * apq + s * s * aqq;
            a[q][q] = s * s * app + 2.0 * s * c * apq + c * c * aqq;
            a[p][q] = 0.0;
            a[q][p] = 0.0;
            for (int k = 0; k < 3; k++) {
                if (k != p && k != q) {
                    double akp = a[k][p];
                    double akq = a[k][q];
                    a[k][p] = c * akp - s * akq;
                    a[p][k] = a[k][p];
                    a[k][q] = s * akp + c * akq;
                    a[q][k] = a[k][q];
                }
            }
            for (int k = 0; k < 3; k++) {
                double vkp = v[k][p];
                double vkq = v[k][q];
                v[k][p] = c * vkp - s * vkq;
                v[k][q] = s * vkp + c * vkq;
            }
        }
        int smallest = 0;
        if (a[1][1] < a[smallest][smallest]) {
            smallest = 1;
        }
        if (a[2][2] < a[smallest][smallest]) {
            smallest = 2;
        }
        return new double[]{v[0][smallest], v[1][smallest], v[2][smallest]};
    }

    private static void normalize(float[] vector) {
        float norm = (float) Math.sqrt(
                vector[0] * vector[0]
                        + vector[1] * vector[1]
                        + vector[2] * vector[2]);
        if (norm < 1e-8f) {
            vector[0] = 0f;
            vector[1] = 0f;
            vector[2] = 1f;
            return;
        }
        vector[0] /= norm;
        vector[1] /= norm;
        vector[2] /= norm;
    }

    private static float dot(float[] a, float[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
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

    private static float[] cross(float[] a, float[] b) {
        return new float[]{
                a[1] * b[2] - a[2] * b[1],
                a[2] * b[0] - a[0] * b[2],
                a[0] * b[1] - a[1] * b[0]
        };
    }

    @Override
    public void close() {
        running = false;
        executor.shutdownNow();
        depthEngine.close();
    }
}
