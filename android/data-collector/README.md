# Open-FSD 端到端数据采集 App

这是与 `android/fsd-app` 智能驾驶 App 完全独立的采集版本：

- 应用名称：`TT-Car 数据采集`
- applicationId：`com.ttcar.fsd.collector`
- 平板控制端口：`8766`
- 当前版本：`0.1.1`

它只保留数据采集真正需要的功能：相机图传、手动遥控、急停、镜头切换、IMU/GPS、
ESP32 状态、文件写入和自动打包。自动避障、Depth Anything、三维占用和自动模式已移除，
避免它们占用 CPU 或改变人工遥控标签。

采集版本默认关闭自动起步增扭，记录的人工油门、实际发送油门和 ESP32 回传分别保存。

## 采集内容

```text
ttcar_datasets/session-YYYYMMDD-HHmmss/
  session.json              配置、相机和会话元数据
  README.txt
  frames/                   480x640 JPEG 图像序列
  meta/frames.csv           相机传感器时间戳、曝光、ISO、处理耗时
  meta/imu.csv              accel / gyro / mag / rotation_vector 原始事件
  meta/gps.csv              GPS 经纬度、速度、航向、精度
  meta/control.csv          人工输入、模式切换、ESP32 实际发送
  meta/vehicle_status.csv   ESP32 5 Hz 状态回传
  meta/events.jsonl         开始、结束、模式等事件
  quality.json              帧数、FPS、丢帧和体积统计
```

采集期间图像以 JPEG 质量 `88` 保存。APK 不包含深度模型，体积约 140 KB。

## 构建与安装

要求 JDK 17、Android SDK Platform 35 / Build Tools 35 和 `adb`。仓库已包含 Gradle Wrapper。

```powershell
cd android\data-collector
.\install.ps1
```

APK 输出：

```text
android\dist\TT-Car-DataCollector-0.1.1.apk
```

先卸载或停用另一个正在占用相机的 App。两个 App 可以使用不同端口同时安装，但同一颗相机
不能被两个 App 同时打开。

## 使用流程

1. 小车和手机连接同一个 Wi-Fi，确认 App 顶部显示平板地址。
2. iPad 浏览器打开：

```text
http://<手机IP>:8766/
```

3. 检查车辆在线、相机画面、IMU 和车体状态正常。
4. 点击平板的“开始采集”。App 会停在停止模式，不会自动给油。
5. 点击“手动”，使用摇杆开始遥控。
6. 结束时点击“结束并打包”。车辆立即停车，后台自动生成 ZIP。
7. 状态变为“可下载”后，在电脑浏览器打开：

```text
http://<手机IP>:8766/api/data/latest.zip
```

也可以在平板上点击“下载最新包”，或使用仓库中的 `pull_data.ps1` 通过 ADB 拉取。
电脑和手机在同一网络时也可以用 HTTP 下载：

```powershell
cd android\data-collector
.\download_latest.ps1 -PhoneIp <PHONE_IP>
```

## 数据目录

手机外部私有目录：

```text
/sdcard/Android/data/com.ttcar.fsd.collector/files/ttcar_datasets/
```

ADB 拉取全部数据包：

```powershell
cd android\data-collector
.\pull_data.ps1
```

指定设备：

```powershell
.\pull_data.ps1 -Device <PHONE_IP>:5555
```

## 平板数据接口

```text
GET /api/data/start          开始采集，并确保车辆停止
GET /api/data/stop           停止车辆、结束采集、后台打包
GET /api/data/status         当前采集状态
GET /api/data/datasets       列出手机中的原始 session 和 ZIP
GET /api/data/delete?name=... 删除指定 session 及其 ZIP
GET /api/data/latest.zip     下载最近完成的数据包
GET /api/data/list           列出数据包
GET /api/data/zip?name=...   下载指定数据包
GET /api/data/event?tag=...&message=...  写入人工事件标记
```

## 限制

- 当前没有轮速编码器和真实前轮角度反馈，未来轨迹标签后续需要用 IMU/GPS/视觉里程计离线融合。
- 手机外部存储需要至少 256 MB 剩余空间才能开始。
- ZIP 打包期间保持 App 在前台或后台存活；打包完成后才可下载。
- 每个 session 建议控制在 30-60 分钟，方便标记和重采。
- 手机端“数据集管理”会列出每个 session 的时长、帧数、原始体积和 ZIP 状态；
  删除操作会同时删除原始图像、CSV 和 ZIP，需要二次确认，采集中禁止删除。

完整字段和采集策略见 [`../../docs/E2E_DATA_COLLECTION.md`](../../docs/E2E_DATA_COLLECTION.md)。
