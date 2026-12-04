package com.ttcar.fsd;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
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
    private CameraController camera;
    private DataRecorder dataRecorder;
    private HttpControlServer server;
    private PowerManager.WakeLock wakeLock;
    private TextView serverText;
    private TextView stateText;
    private TextView carText;
    private Button stopButton;
    private Button manualButton;
    private Button cameraButton;
    private TextView cameraText;
    private TextView dataText;
    private TextView permissionText;
    private Button dataStartButton;
    private Button dataStopButton;
    private Button datasetButton;
    private AlertDialog datasetDialog;
    private long lastStatusLogMs;
    private int lastLoggedMode = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new AppSettings(this);
        driveLogger = new DriveLogger(this);
        dataRecorder = new DataRecorder(this);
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
        controller.attachDataRecorder(dataRecorder);
        sensors.setDataRecorder(dataRecorder);
        carLink.setDataRecorder(dataRecorder);
        camera = new CameraController(
                this,
                findViewById(R.id.camera_preview),
                frameHub,
                settings,
                driveLogger);
        camera.setDataRecorder(dataRecorder);
        server = new HttpControlServer(
                this,
                settings,
                controller,
                frameHub,
                camera,
                sensors,
                driveLogger,
                dataRecorder);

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
        title.setText("TT-CAR  数据采集");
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

        dataText = new TextView(this);
        dataText.setTextColor(Color.rgb(255, 205, 120));
        dataText.setTextSize(12);
        dataText.setPadding(0, 0, 0, dp(8));
        dataText.setText("数据采集  空闲");
        bottom.addView(dataText);

        cameraText = new TextView(this);
        cameraText.setTextColor(Color.rgb(150, 190, 220));
        cameraText.setTextSize(12);
        cameraText.setPadding(0, 0, 0, dp(10));
        cameraText.setText("摄像头  启动中");
        bottom.addView(cameraText);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        manualButton = actionButton("手动", Color.rgb(64, 185, 255));
        stopButton = actionButton("急停", Color.rgb(255, 76, 89));
        cameraButton = actionButton("切换镜头", Color.rgb(120, 210, 255));
        manualButton.setOnClickListener(v -> {
            controller.setMode(VehicleController.MODE_MANUAL);
            controller.manualControl(0, 0);
        });
        cameraButton.setOnClickListener(v -> {
            camera.cycleCamera("手机");
        });
        stopButton.setOnClickListener(v -> controller.setMode(VehicleController.MODE_STOP));
        actions.addView(manualButton, actionParams());
        actions.addView(stopButton, actionParams());
        actions.addView(cameraButton, actionParams());
        bottom.addView(actions);

        LinearLayout dataActions = new LinearLayout(this);
        dataActions.setOrientation(LinearLayout.HORIZONTAL);
        dataStartButton = actionButton("开始采集", Color.rgb(72, 235, 145));
        dataStopButton = actionButton("结束并打包", Color.rgb(255, 205, 120));
        dataStartButton.setOnClickListener(v -> startDataRecording("手机"));
        dataStopButton.setOnClickListener(v -> stopDataRecording("手机结束"));
        dataActions.addView(dataStartButton, secondaryActionParams());
        dataActions.addView(dataStopButton, secondaryActionParams());
        bottom.addView(dataActions);

        LinearLayout datasetActions = new LinearLayout(this);
        datasetActions.setOrientation(LinearLayout.HORIZONTAL);
        datasetButton = actionButton("数据集管理", Color.rgb(120, 210, 255));
        datasetButton.setOnClickListener(v -> showDatasetDialog());
        datasetActions.addView(datasetButton, actionParams());
        bottom.addView(datasetActions);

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
        driveLogger.event("系统", "相机、遥控和采集链路启动");
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = power.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "TT-Car-FSD::drive");
        wakeLock.acquire();
        sensors.start();
        carDiscovery.start();
        carLink.start();
        server.start();
        camera.start();
    }

    private void startDataRecording(String source) {
        if (camera == null || !camera.ready()) {
            driveLogger.event("采集", source + "开始失败：相机未就绪");
            return;
        }
        controller.setMode(VehicleController.MODE_STOP);
        if (dataRecorder.start(settings, camera.cameraMetadataJson())) {
            driveLogger.event("采集", source + "开始采集数据");
        } else {
            driveLogger.event("采集", source + "开始失败：" + dataRecorder.lastError());
        }
        updateUi();
    }

    private void stopDataRecording(String reason) {
        controller.setMode(VehicleController.MODE_STOP);
        dataRecorder.event("采集", reason);
        dataRecorder.stop(reason);
        driveLogger.event("采集", "结束采集，正在自动打包");
        updateUi();
    }

    private void showDatasetDialog() {
        if (datasetDialog != null && datasetDialog.isShowing()) {
            datasetDialog.dismiss();
        }
        List<DataRecorder.DatasetEntry> entries = dataRecorder.listDatasets();
        boolean canDelete = !dataRecorder.isRecording()
                && !dataRecorder.isFinalizing();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));

        TextView summary = new TextView(this);
        summary.setText(canDelete
                ? "共 " + entries.size() + " 个数据集"
                : "采集或打包中，暂不能删除");
        summary.setTextColor(canDelete
                ? Color.rgb(150, 190, 220)
                : Color.rgb(255, 205, 120));
        summary.setTextSize(12);
        summary.setPadding(0, 0, 0, dp(8));
        content.addView(summary);

        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无已保存的数据集");
            empty.setTextColor(Color.rgb(170, 190, 205));
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(32), 0, dp(32));
            content.addView(empty);
        } else {
            for (DataRecorder.DatasetEntry entry : entries) {
                content.addView(datasetRow(entry, canDelete));
            }
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        datasetDialog = new AlertDialog.Builder(this)
                .setTitle("数据集管理")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("刷新", (dialog, which) -> showDatasetDialog())
                .create();
        datasetDialog.show();
    }

    private View datasetRow(DataRecorder.DatasetEntry entry, boolean canDelete) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setBackgroundColor(Color.rgb(15, 24, 34));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(8));
        row.setLayoutParams(rowParams);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        row.addView(info, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1));

        TextView title = new TextView(this);
        title.setText(entry.name);
        title.setTextColor(Color.rgb(235, 245, 255));
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(title);

        TextView detail = new TextView(this);
        String date = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date(entry.createdMs));
        detail.setText(String.format(
                Locale.US,
                "%s · %.1f秒 · %d帧\n原始 %s · ZIP %s",
                date,
                entry.durationMs / 1000f,
                entry.frames,
                entry.hasRaw ? formatBytes(entry.rawBytes) : "无",
                entry.hasZip ? formatBytes(entry.zipBytes) : "未打包"));
        detail.setTextColor(Color.rgb(145, 170, 190));
        detail.setTextSize(11);
        detail.setPadding(0, dp(3), dp(8), 0);
        info.addView(detail);

        Button delete = new Button(this);
        delete.setText("删除");
        delete.setTextColor(Color.rgb(255, 110, 120));
        delete.setTextSize(12);
        delete.setAllCaps(false);
        delete.setBackgroundColor(Color.rgb(42, 18, 22));
        delete.setEnabled(canDelete);
        delete.setOnClickListener(v -> confirmDeleteDataset(entry));
        row.addView(delete, new LinearLayout.LayoutParams(dp(74), dp(46)));
        return row;
    }

    private void confirmDeleteDataset(DataRecorder.DatasetEntry entry) {
        new AlertDialog.Builder(this)
                .setTitle("删除数据集")
                .setMessage(entry.name
                        + "\n\n将同时删除原始图像、CSV 和 ZIP 数据包，无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    boolean deleted = dataRecorder.deleteDataset(entry.name);
                    Toast.makeText(
                            MainActivity.this,
                            deleted ? "数据集已删除" : "删除失败：" + dataRecorder.lastError(),
                            Toast.LENGTH_SHORT).show();
                    updateUi();
                    if (datasetDialog != null) {
                        datasetDialog.dismiss();
                    }
                    showDatasetDialog();
                })
                .show();
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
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
        dataText.setText(String.format(
                Locale.US,
                "数据采集 %s · %d 秒 · 图像 %d 帧 · %.1f MB",
                dataRecorder.state(),
                dataRecorder.durationMs() / 1000L,
                dataRecorder.recordedFrames(),
                dataRecorder.recordedBytes() / (1024.0 * 1024.0)));
        dataStartButton.setEnabled(
                !dataRecorder.isRecording() && !dataRecorder.isFinalizing());
        dataStopButton.setEnabled(dataRecorder.isRecording());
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
                                    + "IMU振动=%.2f 起步加速度=%.2f 航向=%.1f度 横摆=%.1f度/秒 "
                                    + "采集=%s 图像=%d帧 丢帧=%d "
                                    + "姿态=%.1f/%.1f GPS=%.1f米/%d毫秒 网络=%s 车辆错误=%s",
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
                            sensors.motionRms(),
                            sensors.launchAccelMps2(),
                            sensors.headingDeg(),
                            sensors.yawRateDps(),
                            dataRecorder.state(),
                            dataRecorder.recordedFrames(),
                            dataRecorder.droppedFrames(),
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
