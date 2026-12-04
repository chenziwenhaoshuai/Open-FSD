package com.ttcar.fsd;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 10;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final FrameHub frameHub = new FrameHub();
    private AppSettings settings;
    private DriveLogger driveLogger;
    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            updateUi();
            uiHandler.postDelayed(this, 250);
        }
    };

    private VehicleController controller;
    private CarLink carLink;
    private CarDiscovery carDiscovery;
    private SensorCollector sensors;
    private AutoPilot autoPilot;
    private CameraController camera;
    private HttpControlServer server;
    private PowerManager.WakeLock wakeLock;
    private TextView serverText;
    private TextView stateText;
    private TextView carText;
    private TextView autoText;
    private Button stopButton;
    private Button manualButton;
    private Button autoButton;
    private Button resetButton;
    private Button cameraButton;
    private TextView cameraText;
    private TextView permissionText;
    private long lastStatusLogMs;
    private int lastLoggedMode = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new AppSettings(this);
        driveLogger = new DriveLogger(this);
        driveLogger.event(
                "配置",
                String.format(
                        Locale.CHINA,
                        "车辆=%s:%d 最大油门=%d 最大转角=%d 安全距离=%.2f米 "
                                + "相机高度=%.2f米 视场角=%.1f度 起步助力=%d%% 自动帧率=%d",
                        settings.carHost(),
                        settings.carPort(),
                        settings.maxThrottle(),
                        settings.maxSteerDeg(),
                        settings.stopDistanceM(),
                        settings.cameraHeightM(),
                        settings.horizontalFovDeg(),
                        settings.launchBoostPct(),
                        settings.autoProcessFps()));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();
        buildUi();

        controller = new VehicleController(settings);
        carDiscovery = new CarDiscovery(this, settings, driveLogger);
        carLink = new CarLink(settings, controller::currentCommand, driveLogger);
        controller.attachCarLink(carLink);
        sensors = new SensorCollector(this);
        controller.attachSensors(sensors);
        controller.attachLogger(driveLogger);
        autoPilot = new AutoPilot(
                this,
                controller,
                settings,
                driveLogger,
                sensors,
                frameHub);
        camera = new CameraController(
                this,
                findViewById(R.id.camera_preview),
                frameHub,
                settings,
                driveLogger,
                autoPilot::onFrame);
        server = new HttpControlServer(
                this,
                settings,
                controller,
                frameHub,
                camera,
                sensors,
                autoPilot,
                driveLogger);

        if (hasCameraPermission()) {
            startPipeline();
        } else {
            requestPermissions(new String[]{
                    Manifest.permission.CAMERA,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQUEST_PERMISSIONS);
        }
        uiHandler.post(uiTick);
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        ImageView preview = new ImageView(this);
        preview.setId(R.id.camera_preview);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.BLACK);
        root.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(18), dp(16), dp(18), dp(10));
        top.setBackgroundColor(Color.argb(150, 2, 7, 12));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("TT-CAR  智能驾驶");
        title.setTextColor(Color.rgb(237, 247, 255));
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1));
        stateText = new TextView(this);
        stateText.setText("启动中");
        stateText.setTextColor(Color.rgb(90, 245, 160));
        stateText.setTextSize(14);
        stateText.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(stateText);
        top.addView(titleRow);

        serverText = new TextView(this);
        serverText.setTextColor(Color.rgb(150, 175, 195));
        serverText.setTextSize(11);
        serverText.setPadding(0, dp(4), 0, 0);
        top.addView(serverText);
        root.addView(top, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        permissionText = new TextView(this);
        permissionText.setTextColor(Color.rgb(255, 205, 120));
        permissionText.setTextSize(16);
        permissionText.setGravity(Gravity.CENTER);
        permissionText.setPadding(dp(24), dp(24), dp(24), dp(24));
        permissionText.setVisibility(View.GONE);
        root.addView(permissionText, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(18), dp(12), dp(18), dp(18));
        bottom.setBackgroundColor(Color.argb(190, 3, 9, 15));

        carText = new TextView(this);
        carText.setTextColor(Color.rgb(210, 225, 238));
        carText.setTextSize(13);
        carText.setText("车辆  离线");
        bottom.addView(carText);

        autoText = new TextView(this);
        autoText.setTextColor(Color.rgb(150, 175, 195));
        autoText.setTextSize(12);
        autoText.setPadding(0, dp(4), 0, dp(10));
        autoText.setText("自动控制  关闭");
        bottom.addView(autoText);

        cameraText = new TextView(this);
        cameraText.setTextColor(Color.rgb(150, 190, 220));
        cameraText.setTextSize(12);
        cameraText.setPadding(0, 0, 0, dp(10));
        cameraText.setText("摄像头  启动中");
        bottom.addView(cameraText);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        manualButton = actionButton("手动", Color.rgb(64, 185, 255));
        autoButton = actionButton("自动", Color.rgb(72, 235, 145));
        resetButton = actionButton("重置地面", Color.rgb(255, 205, 120));
        cameraButton = actionButton("切换镜头", Color.rgb(120, 210, 255));
        stopButton = actionButton("急停", Color.rgb(255, 76, 89));
        manualButton.setOnClickListener(v -> {
            controller.setMode(VehicleController.MODE_MANUAL);
            controller.manualControl(0, 0);
        });
        autoButton.setOnClickListener(v -> controller.setMode(VehicleController.MODE_AUTO));
        resetButton.setOnClickListener(v -> autoPilot.resetPerception("手机"));
        cameraButton.setOnClickListener(v -> {
            if (camera.cycleCamera("手机")) {
                autoPilot.resetPerception("手机切换镜头");
            }
        });
        stopButton.setOnClickListener(v -> controller.setMode(VehicleController.MODE_STOP));
        actions.addView(manualButton, actionParams());
        actions.addView(autoButton, actionParams());
        actions.addView(stopButton, actionParams());
        bottom.addView(actions);

        LinearLayout secondary = new LinearLayout(this);
        secondary.setOrientation(LinearLayout.HORIZONTAL);
        secondary.addView(resetButton, secondaryActionParams());
        secondary.addView(cameraButton, secondaryActionParams());
        bottom.addView(secondary);

        root.addView(bottom, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        setContentView(root);
    }

    private LinearLayout.LayoutParams actionParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0,
                dp(52),
                1);
        params.setMargins(dp(4), 0, dp(4), 0);
        return params;
    }

    private LinearLayout.LayoutParams secondaryActionParams() {
        LinearLayout.LayoutParams params = actionParams();
        params.topMargin = dp(8);
        return params;
    }

    private Button actionButton(String label, int color) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(color);
        button.setTextSize(13);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setBackgroundColor(Color.rgb(15, 24, 34));
        return button;
    }

    private void startPipeline() {
        permissionText.setVisibility(View.GONE);
        driveLogger.event("系统", "相机、感知、控制链路启动");
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = power.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "TT-Car-FSD::drive");
        wakeLock.acquire();
        sensors.start();
        carDiscovery.start();
        carLink.start();
        server.start();
        autoPilot.start(() -> runOnUiThread(camera::start));
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) {
            return;
        }
        if (hasCameraPermission()) {
            startPipeline();
        } else {
            permissionText.setVisibility(View.VISIBLE);
            permissionText.setText("需要相机权限才能运行\n请在系统设置中允许相机权限");
        }
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void updateUi() {
        if (controller == null) {
            return;
        }
        int mode = controller.mode();
        String modeName = VehicleController.modeName(mode);
        if (mode != lastLoggedMode) {
            lastLoggedMode = mode;
            driveLogger.event("控制", "模式切换为 " + modeName);
        }
        stateText.setText(modeName);
        stateText.setTextColor(mode == VehicleController.MODE_AUTO
                ? Color.rgb(72, 235, 145)
                : mode == VehicleController.MODE_MANUAL
                ? Color.rgb(64, 185, 255)
                : Color.rgb(255, 94, 106));
        CarLink.Status car = carLink.status();
        VehicleController.Command command = controller.currentCommand();
        carText.setText(String.format(
                Locale.US,
                "车辆 %s · 舵机 %d · 油门 %d%% · 驱动 %d%%",
                car.connected ? "在线" : "离线",
                command.servo,
                command.throttle,
                car.drivePct));
        carText.setTextColor(car.connected
                ? Color.rgb(210, 235, 225)
                : Color.rgb(255, 170, 120));
        VehicleController.AutoTelemetry auto = controller.autoTelemetry();
        autoText.setText(String.format(
                Locale.US,
                "相机 %.1f 帧/秒   深度 %s %.1f 帧/秒 / %.0f 毫秒   相对深度   %s\n"
                        + "路径 %.2f 米   误差 %.2f 米   起步助力 +%d%%   %s",
                frameHub.fps(),
                auto.inferenceMs > 0f ? "运行中" : "未就绪",
                auto.framesPerSecond,
                auto.inferenceMs,
                auto.depthBackend,
                auto.pathFreeM,
                auto.centerErrorM,
                auto.launchAssistPct,
                auto.state));
        cameraText.setText(String.format(
                Locale.US,
                "摄像头 %s · 视野 %.1f° · 可用后摄 %d 个",
                camera.activeCameraLabel(),
                camera.activeCameraFovDeg(),
                camera.cameraCount()));
        String ip = sensors.wifiIp();
        serverText.setText(ip.isEmpty()
                ? "无线网络未连接 · 等待局域网连接"
                : "平板控制地址: http://" + ip + ":" + AppSettings.SERVER_PORT
                        + "   ·   车体控制器: " + settings.carHost());
        long now = System.currentTimeMillis();
        long logInterval = mode == VehicleController.MODE_STOP ? 5000L : 1000L;
        if (now - lastStatusLogMs >= logInterval) {
            lastStatusLogMs = now;
            driveLogger.event(
                    "状态",
                    String.format(
                            Locale.US,
                            "模式=%s 指令=A%d/T%d 车辆=%s 角度=%d 油门=%d 驱动=%d%% "
                                    + "镜头=%s(id=%s,%.1f度) 相机=%.1f帧/秒 "
                                    + "深度=%.1f帧/秒/%.0f毫秒 相对深度=%.3f/%.3f/%.3f(最小/中位/最大) "
                                    + "深度后端=%s 自动=%s 起步助力=%d%% "
                                    + "IMU振动=%.2f 起步加速度=%.2f "
                                    + "路径=%.2f米 误差=%.2f米 净空=%.2f米 障碍格=%d "
                                    + "走廊置信=%.2f 切线=%.1f度 IMU修正=%.1f度 "
                                    + "航向=%.1f度 横摆=%.1f度/秒 "
                                    + "地面保持=%s 姿态=%.1f/%.1f GPS=%.1f米/%d毫秒 网络=%s 车辆错误=%s",
                            modeName,
                            command.servo,
                            command.throttle,
                            car.connected ? "在线" : "离线",
                            car.angle,
                            car.throttle,
                            car.drivePct,
                            camera.activeCameraLabel(),
                            settings.cameraId(),
                            camera.activeCameraFovDeg(),
                            frameHub.fps(),
                            auto.framesPerSecond,
                            auto.inferenceMs,
                            auto.depthMinM,
                            auto.depthMedianM,
                            auto.depthMaxM,
                            auto.depthBackend,
                            auto.state,
                            controller.launchAssistPct(),
                            sensors.motionRms(),
                            sensors.launchAccelMps2(),
                            auto.pathFreeM,
                            auto.centerErrorM,
                            auto.clearanceM,
                            auto.obstacleCells,
                            auto.centerlineConfidence,
                            auto.pathTangentDeg,
                            auto.imuCorrectionDeg,
                            auto.headingDeg,
                            auto.yawRateDps,
                            auto.groundHold,
                            sensors.rollDeg(),
                            sensors.pitchDeg(),
                            sensors.gpsAccuracyM(),
                            sensors.gpsAgeMs(),
                            ip.isEmpty() ? "未连接" : ip,
                            car.error == null || car.error.isEmpty() ? "无" : car.error));
        }
        stopButton.setBackgroundColor(mode == VehicleController.MODE_STOP
                ? Color.rgb(170, 28, 42)
                : Color.rgb(42, 18, 22));
        manualButton.setBackgroundColor(mode == VehicleController.MODE_MANUAL
                ? Color.rgb(12, 72, 105)
                : Color.rgb(15, 24, 34));
        autoButton.setBackgroundColor(mode == VehicleController.MODE_AUTO
                ? Color.rgb(10, 78, 49)
                : Color.rgb(15, 24, 34));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (driveLogger != null) {
            driveLogger.event("系统", "应用进入后台，自动切换为停车");
        }
        if (controller != null) {
            controller.setMode(VehicleController.MODE_STOP);
        }
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(uiTick);
        if (carLink != null) {
            carLink.stop();
        }
        if (carDiscovery != null) {
            carDiscovery.stop();
        }
        if (camera != null) {
            camera.stop();
        }
        if (server != null) {
            server.stop();
        }
        if (sensors != null) {
            sensors.stop();
        }
        if (autoPilot != null) {
            autoPilot.close();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (driveLogger != null) {
            driveLogger.close();
        }
        super.onDestroy();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
