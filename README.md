# Open-FSD

Open-FSD 是一个面向低速四轮小车的“手机在环”自动驾驶原型：
手机摄像头负责感知和推理，ESP32-S3 负责确定性的转向、油门和失效保护，
平板浏览器作为实时图传、遥控和参数调试终端。

> 本项目是受监督的工程原型，不是量产自动驾驶系统。单目深度对玻璃、镜面、
> 细腿、强逆光和低照度并不可靠；必须保留物理急停，并在限定场地低速测试。

## 项目组成

| 目录 | 内容 |
| --- | --- |
| [`android/fsd-app`](android/fsd-app/) | 自动驾驶端：相机、Depth Anything V2、地面拟合、三维占用、路径规划、IMU 闭环、平板控制 |
| [`android/data-collector`](android/data-collector/) | 独立数据采集端：人工遥控、RGB/IMU/GPS/控制/车体状态落盘、ZIP 导出 |
| [`firmware`](firmware/) | ESP32-S3 固件：SG90、TT 电机、Wi-Fi、UDP 自动发现、HTTP/WebSocket、看门狗 |
| [`hardware`](hardware/) | TT-SG90 无螺丝底盘：3MF、STEP、可打印 STL、CAD 源文件、装配图与校核报告 |
| [`docs`](docs/) | 可行性、导航技术栈、机械设计和端到端数据规范 |

![整机预览](hardware/outputs_v2/preview/01_hero_v2.png)

## 当前能力

- 手机端 `Depth Anything V2 Small 256 INT8` 单帧深度推理，约 3 FPS（S20 Ultra 参考值）。
- 相机地面平面拟合与局部米制尺度恢复。
- 8 m 局部障碍栅格、走廊中心线提取、Ackermann 圆弧候选规划。
- 真实相机视角下的 3D 占用渲染、规划轨迹和状态叠加。
- IMU 航向保持、横摆阻尼和起步/堵转油门闭环。
- 自动、手动、急停三种模式。
- 平板实时查看相机、深度、3D 占用、规划轨迹和遥测。
- 通过 UDP `3333` 自动发现 DHCP 网络中的 ESP32。
- 独立采集 App 保留原始传感器和控制标签，供后续端到端模型训练。

## 系统架构

```text
Android 后摄
  -> Camera2
  -> Depth Anything V2 Small (ONNX Runtime, CPU INT8)
  -> 地面拟合 / 障碍栅格 / Ackermann 规划
  -> IMU 航向与油门闭环
  -> WebSocket A<servo>,T<throttle>
  -> ESP32-S3
  -> SG90 + TT 电机

Android 手机 --HTTP/MJPEG--> 平板浏览器
                    \-- 遥控、参数、急停、日志下载
```

## 快速开始

### 1. 打印底盘

先打印孔径适配片，再按模块打印前轴、后轴和顶板。模型与装配说明：

- [`hardware/outputs_v2/print_modules/MODULE_GUIDE.md`](hardware/outputs_v2/print_modules/MODULE_GUIDE.md)
- [`hardware/outputs_v2/PRINT_README.md`](hardware/outputs_v2/PRINT_README.md)
- [`hardware/outputs_v2/BOM.md`](hardware/outputs_v2/BOM.md)
- [`docs/mechanical.md`](docs/mechanical.md)

完整 Bambu Studio 工程：

- [`hardware/models/TT-Car.3mf`](hardware/models/TT-Car.3mf)
- [`hardware/models/TT-Car-assembly.glb`](hardware/models/TT-Car-assembly.glb)

### 2. 烧录 ESP32-S3

在已激活 ESP-IDF 环境的 PowerShell 中：

```powershell
cd firmware
.\build.ps1 -Ssid "YOUR_2_4GHZ_SSID" -Password "YOUR_WIFI_PASSWORD"
.\flash.ps1 -Port COM5
```

ESP32-S3、手机和平板必须连接同一个 2.4 GHz WPA2 网络。详细接线、协议和 `menuconfig`
配置见 [`firmware/README.md`](firmware/README.md)。

### 3. 构建 Android App

要求 JDK 17、Android SDK Platform 35 / Build Tools 35 和 `adb`。两个工程都包含
Gradle Wrapper。以下命令默认从仓库根目录的新终端开始执行。

```powershell
cd android\fsd-app
.\install.ps1
```

数据采集端（另一个终端，同样从仓库根目录进入）：

```powershell
cd android\data-collector
.\install.ps1
```

两个 App 可以同时安装，但同一时间只能有一个 App 占用相机。

### 4. 运行

1. 给小车上电，等待 ESP32 接入局域网。
2. 手机打开“TT-Car 智能驾驶”，再连接平板可访问的 Wi-Fi。
3. 平板浏览器打开 `http://<PHONE_IP>:8765/`。
4. 先在手动模式低速确认前进、后退、左右和急停。
5. 设置相机高度、水平视场角、安全距离、最大油门和最大转角后，再进入自动模式。

## 首次装车必须标定

- 相机离地高度与俯仰角；
- 当前镜头的水平视场角；
- 舵机 `70 / 90 / 110` 对应的实际右 / 中 / 左；
- 最大安全油门和停车距离；
- TT 电机在当前电池与地面上的起步死区；
- ESP32、手机和平板是否在同一子网且未开启客户端隔离。

参数错误会直接影响障碍距离和转向幅度。首次测试请架空车轮，并准备物理断电开关。

## 两个 Android App

| 项目 | 自动驾驶端 | 数据采集端 |
| --- | --- | --- |
| applicationId | `com.ttcar.fsd` | `com.ttcar.fsd.collector` |
| 平板端口 | `8765` | `8766` |
| 深度模型 | 有 | 无 |
| 自动避障 | 有 | 无 |
| 人工遥控 | 有 | 有 |
| 数据集管理 | 无 | 有 |
| 典型用途 | 实车自动行驶与调试 | 人工示教、数据采集和 ZIP 导出 |

## 文档

- [可行性分析](docs/FEASIBILITY.md)
- [大场景定位、目标探索与自动返航技术栈](docs/NAVIGATION_STACK.md)
- [端到端数据采集规范](docs/E2E_DATA_COLLECTION.md)
- [机械设计与装配](docs/mechanical.md)
- [第三方来源与声明](NOTICE.md)

## 已知限制

- 单目相对深度没有绝对尺度，必须借助相机安装高度恢复局部米制距离。
- 没有轮速编码器、真实前轮角度反馈和全局地图。
- GPS 只适合室外粗定位、航点和日志，不进入近距避障闭环。
- 当前没有室内/室外大场景目标导航和自动返航；相关规划见 `docs/NAVIGATION_STACK.md`。
- 局域网控制接口没有鉴权，只允许在可信网络使用。

## 许可证

项目原创代码、固件、文档和硬件设计以 MIT License 发布。第三方模型与参考资料遵循
各自许可证，详见 [`NOTICE.md`](NOTICE.md)。
