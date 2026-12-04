# TT-Car 端到端自动驾驶数据采集规范

版本：v0.1  
目标：使用人工遥控数据训练手机端端到端驾驶策略，并保留后续扩展为“视觉策略 + 深度安全约束”的能力。

## 1. 先确定模型输出，再决定标签

不建议只训练“图像 -> 原始舵机和油门”。人工遥控的舵机动作会有抖动，ESP32 电机存在
死区、负载变化和网络延迟，直接拟合原始 PWM 很容易学到操作者的手抖，而不是稳定驾驶。

首批模型建议采用多任务输出：

```text
最近 4-8 帧 RGB（可选：深度、IMU、历史动作、当前速度）
  -> 未来轨迹点：[x, y] @ 0.25 / 0.50 / 1.00 / 1.50 / 2.00 秒
  -> 目标速度或停车概率
  -> 归一化转向、油门（辅助输出）
  -> 深度/占用辅助头（可选）
```

这样即使人工控制存在延迟，也可以从未来车辆轨迹和短时速度积分中恢复更稳定的监督信号。
实际部署时仍可由轨迹点经过纯跟踪或当前局部规划器转换为舵机、油门命令。

采集数据必须同时保留以下三种标签，离线时可以任选训练目标：

1. 原始人工控制：转向、油门、模式、发送时间。
2. 车体真实回传：目标舵机、当前舵机、目标油门、实际驱动占空比。
3. 融合轨迹：IMU 航向 + 轮速/GPS/视觉里程计积分出的未来轨迹。

## 2. 必采数据

### 2.1 相机图像

| 字段 | 建议 |
| --- | --- |
| 图像 | 480x640 JPEG，质量 85-92；首版 10-15 FPS |
| 相机 | 固定使用同一颗镜头，建议超广角，训练和部署必须一致 |
| 时间戳 | Camera2 `Image.getTimestamp()` + `elapsedRealtimeNanos` + UTC |
| 帧号 | 单调递增，不能只依赖文件名时间 |
| 相机参数 | cameraId、分辨率、旋转、FOV、焦距像素、主点、畸变参数 |
| 曝光参数 | 曝光时间、ISO、对焦距离、AE/AF 状态、是否过曝 |
| 丢帧信息 | 采集间隔、处理耗时、队列丢弃数 |

当前 Camera2 管线只保留处理后的 Bitmap，没有保存相机传感器时间戳和曝光元数据。训练采集器
必须在图像回调阶段直接落盘，不能复用平板 MJPEG 码流。

### 2.2 控制与车体状态

每帧前后都需要有时间戳连续的控制记录：

```text
elapsed_ns,utc_ms,mode,
manual_steer_deg,manual_throttle_pct,
servo_target,servo_actual,
throttle_target,throttle_actual,drive_pct,
cmd_send_ms,car_rx_age_ms,connected
```

至少记录以下频率：

- 人工控制输入：20-50 Hz。
- App 发往 ESP32 的命令：10-20 Hz。
- ESP32 状态回传：5-10 Hz；目前 1 Hz 对训练不够。
- 模式切换、急停、复位、碰撞/擦碰事件：事件发生即记录。

ESP32 的时钟和手机时钟不同，必须另外记录手机发送时间、ESP32 回传时间及往返延迟估计。
训练前应估计 0-400 ms 的控制延迟，离线搜索最佳对齐偏移。

### 2.3 IMU

使用 Android 原始传感器事件，不再只保存最新值：

```text
timestamp_ns,ax,ay,az,gx,gy,gz,mx,my,mz,
roll,pitch,yaw,yaw_rate,
rotation_vector_x,rotation_vector_y,rotation_vector_z,rotation_vector_w
```

建议频率 50-100 Hz。至少采集加速度计、陀螺仪和旋转矢量；如果设备提供磁力计，也一并保存。
原始值和融合姿态都要保留，便于离线重新做姿态估计。

### 2.4 GPS

```text
elapsed_ns,utc_ms,provider,lat,lon,alt,
speed_mps,bearing_deg,accuracy_m,vertical_accuracy_m,
is_mock,age_ms
```

室内 GPS 基本不可用，不能作为主要速度或轨迹标签；室外用于全局轨迹、路段切分和回放验证。

### 2.5 采集会话和场景元数据

每个会话至少记录：

```text
session_id, route_id, start_utc, duration_s,
driver, firmware_version, app_version, model_version,
camera_id, camera_label, resolution, fps, fov,
camera_height_m, camera_pitch_deg, camera_roll_deg, camera_yaw_deg,
wheelbase_m, track_width_m, wheel_radius_m,
max_steer_deg, servo_min, servo_center, servo_max,
environment, floor_type, lighting, weather,
scene_tags[], notes
```

`scene_tags` 可包含：走廊、房间、大厅、室外、平整地砖、水泥、草地边缘、逆光、低照度、
白墙、玻璃、反光地面、椅子腿、纸箱、行人、门槛、减速带等。

## 3. 强烈建议补充的传感器

### 3.1 后轮速度编码器

这是当前平台最值得补的一项。没有轮速时，人工驾驶轨迹只能依靠 IMU 二次积分、GPS 或离线
视觉里程计，短时间可用，长时间会明显漂移。建议在后轴或轮胎侧面增加：

- 单通道光电/磁编码器：可测速度，但不能判断方向。
- 两通道正交编码器：可测速度和前进/后退方向，优先。
- 码盘线数不需要很高；20-60 线/转配合 10-20 Hz 采样已足够低速小车。

ESP32 记录编码器脉冲数和时间，并随状态回传：

```text
wheel_ticks,wheel_speed_mps,wheel_distance_m,encoder_timestamp_us
```

有轮速后，未来轨迹标签的可靠性会显著提高，也可以把输出从原始油门改成目标速度。

### 3.2 舵机真实角度反馈

如果机械结构允许，增加电位器或磁角度传感器，记录真实前轮转角。没有角度反馈时，至少保留
目标舵机、ESP32 输出舵机和摄像头画面；速度较低时可以近似使用目标值。

### 3.3 电机电流/电压

INA219 等电流传感器可以帮助识别堵转、上坡、地毯和电池电压下降。它们不是首批模型输入，
但对数据清洗、油门归一化和故障分析很有价值。

### 3.4 碰撞/接近事件

可选增加前保险杠微动开关，或在平板上提供“擦碰/危险/人工接管”按钮。事件时间戳比事后回忆
可靠，能用于负样本、风险建模和数据筛选。

## 4. 辅助监督数据

### 4.1 深度和占用

如果端到端模型仍要带深度安全头，建议同步保存现有 Depth Anything V2 输出：

```text
depth/{frame_id}.bin
```

格式可以使用 `120x160 uint8` 相对深度，模型版本、预处理参数和归一化范围写入元数据。
深度主要用于辅助训练、安全检查和失败分析，不建议只依赖它生成最终控制标签。

### 4.2 现有规划器影子输出

人工驾驶时仍运行当前视觉规划器，但不把它的控制命令发给车，只记录：

```text
planner/path_x[], path_y[], path_free_m, center_error_m,
centerline_confidence, clearance_m, obstacle_cells, planner_state
```

这些数据可用于：

- 比较人工驾驶和旧规划器的差异。
- 蒸馏旧规划器的安全行为。
- 训练失败检测和接管模型。
- 端到端模型与几何规划器的 A/B 离线评估。

### 4.3 多摄像头

首批不建议同时混用多颗镜头训练。若需要，必须记录 cameraId/FOV，并把不同镜头作为不同
输入域或加入 camera embedding。建议先固定超广角，完成第一版数据闭环后再扩展主摄。

## 5. 推荐目录结构

```text
dataset/
  sessions/
    20261204-210000_route-a/
      session.json
      calibration/
        camera_front.json
        imu_camera_extrinsics.json
        vehicle.json
      frames/
        00000000.jpg
        00000001.jpg
      meta/
        frames.csv
        imu.csv
        gps.csv
        control.csv
        vehicle_status.csv
        events.jsonl
      aux/
        depth/
          00000000.bin
        planner/
          00000000.json
      checks/
        quality.json
```

每一帧的索引至少包含：

```text
frame_id,camera_timestamp_ns,elapsed_ns,utc_ms,
image_path,camera_id,width,height,
exposure_ns,iso,focus_distance,
imu_sample_index,control_sample_index,
speed_mps,yaw_rate_dps,
dropped_since_previous,processing_ms
```

## 6. 建议采集频率和数据量

首版可以使用：

| 数据 | 频率 |
| --- | --- |
| 图像 | 10-15 Hz |
| IMU | 50-100 Hz |
| 原始控制输入 | 20-50 Hz |
| 车辆状态 | 5-10 Hz |
| GPS | 1-5 Hz 或系统回调频率 |
| 深度 | 与端到端帧率相同，首版可降为 5 Hz |

480x640、JPEG 质量 88、10 FPS 时，图像通常约 0.5-1.5 GB/小时，具体取决于画面复杂度。
建议一次采集 30-60 分钟一个 session，避免单文件过大，便于标记失败和重新采集。

首版目标数据量：

- 1-2 小时：验证采集链路、时间同步和训练管线。
- 3-5 小时：训练第一个可实车测试的低速端到端模型。
- 10 小时以上：覆盖更多场景后，才谈稳定泛化。

## 7. 采集路线和动作设计

不要只在一个空旷直道上反复前进。建议每个环境至少包含以下片段：

1. 静止 3-5 秒：IMU 零偏、相机曝光、静止标签。
2. 空旷直道：不同速度、不同初始横向偏移。
3. 宽走廊居中：同一路段分别沿中线、偏左、偏右各跑一次，再做回中。
4. 窄走廊：左右墙都进入画面，记录靠近墙时的修正。
5. 单障碍：障碍物居中、偏左、偏右，分别从两侧绕行。
6. 连续障碍：纸箱、椅子腿、桌角、门框。
7. 接近与停车：低速靠近障碍，停车，再恢复前进。
8. 人工错误恢复：驶偏后回正、贴墙后脱离、转向过度后修正。
9. 光照变化：顺光、逆光、阴影、低照度。
10. 地面变化：地砖、水泥、木地板、反光地面、轻微坡道。

每个动作要平滑、可重复，避免频繁来回猛打方向。但“偏离后恢复”必须刻意采集，否则模型只会
学直线，遇到偏差不会纠正。

建议每个路线做：

- 中线通过 3 次。
- 左偏/右偏各 2 次。
- 人工制造小偏差后恢复 2 次。
- 不同速度各 1-2 次。
- 反向通过 1-2 次，若模型允许倒车则单独标记方向。

## 8. 标定

在正式采集前完成并固定：

- 相机内参：棋盘格标定，每个分辨率和镜头单独保存。
- 相机外参：离地高度、俯仰、横滚、相对车体前轴的位置。
- 车辆参数：轴距、轮距、轮胎半径。
- 转向标定：舵机中心、左右极限、真实前轮角度映射。
- 油门标定：不同转向负载下的起步死区、速度响应、电池电压影响。
- IMU 安装方向：与车体坐标系和相机坐标系对齐。

采集期间不得改变手机支架位置。若必须移动，结束当前 session，重新标定并开始新 session。

## 9. 数据质量控制

每个 session 自动生成质量报告：

- 图像帧数、实际 FPS、最大时间间隔、丢帧率。
- JPEG 解码失败数、黑屏/过曝/欠曝比例。
- 模糊度指标，例如 Laplacian 方差。
- IMU 饱和、断流、时间戳倒退。
- GPS 精度和年龄。
- 控制指令范围、长时间油门但无位移、急停次数。
- 最高速度、最大横摆角速度、碰撞/接近事件。

坏帧不要直接删除；保留索引和质量标记，训练时通过 mask 过滤。这样以后可以分析失败原因。

## 10. 训练/验证/测试切分

必须按 session、路线、日期或环境切分，不能随机按帧切分。否则相邻帧几乎相同，会产生严重数据
泄漏，离线指标会虚高。

建议：

```text
train: 70%
validation: 15%，同环境不同路线
test: 15%，完全未见过的新路线或新光照
```

另外保留一个“安全回归集”，只包含：

- 障碍物居中/偏左/偏右。
- 窄走廊贴墙。
- 逆光、低照度、反光地面。
- 人工接管和急停片段。

模型上线前必须做闭环实车测试；仅靠离线动作误差不能判断端到端驾驶是否安全。

## 11. 当前采集实现

独立采集 App 位于 `android/data-collector`，包名为 `com.ttcar.fsd.collector`，平板端口为 `8766`。
当前已经实现：

1. Camera2 图像序列和相机传感器时间戳、曝光、ISO、对焦参数。
2. accel / gyro / magnetometer / rotation vector 原始事件落盘。
3. 人工控制、模式切换、App 实际发送命令和 ESP32 5 Hz 回传。
4. GPS 原始回调、session 配置、标定字段和事件。
5. 平板和手机的开始/结束采集、自动停车、自动 ZIP 打包。
6. HTTP 下载和 ADB 批量拉取。

采集 App 不运行 Depth Anything、局部规划器和自动模式，避免 CPU 竞争、模型误判和自动油门
干扰人工驾驶标签。深度可以在训练前从 RGB 离线生成；旧规划器如需作为教师信号，可在后续
加入“影子模式”，但不参与车辆控制。

仍需补充的硬件能力：后轮编码器、真实舵机角度、电机电流和碰撞开关。

