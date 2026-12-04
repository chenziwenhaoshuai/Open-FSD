# Android Apps

| 目录 | 应用 | 用途 |
| --- | --- | --- |
| `fsd-app` | TT-Car 智能驾驶 | 深度估计、障碍栅格、路径规划、自动控制、平板监控 |
| `data-collector` | TT-Car 数据采集 | 人工遥控示教、RGB/IMU/GPS/控制/车体状态记录、ZIP 导出 |

两个 App 共用 ESP32 的 WebSocket 协议，但使用不同 applicationId 和控制端口，可以同时安装。
同一颗相机不能同时被两个 App 打开。

## 共同构建要求

- JDK 17
- Android SDK Platform 35
- Android Build Tools 35
- `adb`

两个工程都包含 Gradle Wrapper：

```powershell
cd android\fsd-app
.\build.ps1

cd ..\data-collector
.\build.ps1
```

APK 输出到 `android/dist/`。

详细说明：

- [`fsd-app/README.md`](fsd-app/README.md)
- [`data-collector/README.md`](data-collector/README.md)
