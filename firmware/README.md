# ESP32-S3 车体控制器

固件版本：`0.4.0`

ESP32-S3 连接与手机、平板相同的 2.4 GHz WPA2 局域网，负责：

- SG90 转向 PWM；
- TT 电机驱动 PWM；
- 500 ms 指令超时自动停车；
- DHCP 地址获取；
- UDP `3333` 自动发现；
- HTTP 状态页和 WebSocket 控制接口。

## 硬件接线

| SG90 | ESP32-S3 |
| --- | --- |
| 橙 / 黄（信号） | `GPIO1` |
| 红（电源） | 独立 5 V，建议与 ESP32 共地 |
| 棕 / 黑（地） | `GND` |

| TT 驱动板 | ESP32-S3 |
| --- | --- |
| `VCC` | 电机电池正极 |
| `GND` | `GND`，必须共地 |
| `INA` | `GPIO4` |
| `INB` | `GPIO5` |

电机两根线接驱动板输出。不要把电机电源接到 3.3 V。

## 配置 Wi-Fi

凭据不再写在源码里，使用 ESP-IDF `menuconfig` 或构建参数设置。

### 首次构建：命令行参数

先在当前终端激活 ESP-IDF 环境（ESP-IDF PowerShell 快捷方式或官方 `export.ps1`）：

```powershell
cd firmware
.\build.ps1 -Ssid "YOUR_2_4GHZ_SSID" -Password "YOUR_WIFI_PASSWORD"
```

也可以使用环境变量，避免密码进入命令历史：

```powershell
$env:TTCAR_WIFI_SSID = "YOUR_2_4GHZ_SSID"
$env:TTCAR_WIFI_PASSWORD = "YOUR_WIFI_PASSWORD"
.\build.ps1
```

生成的 `sdkconfig` 含真实凭据，已在 `.gitignore` 中排除。

### 使用 menuconfig

```powershell
idf.py -C esp32s3_servo menuconfig
```

进入 `Open-FSD vehicle configuration`，设置：

- `Wi-Fi SSID`
- `Wi-Fi password`
- `Motor start PWM percent`（默认 `60`）

## 编译与烧录

只编译：

```powershell
.\build.ps1
```

如果本机 `ccache` 与 ESP-IDF 工具链不兼容，可关闭 ccache：

```powershell
.\build.ps1 -NoCcache
```

指定串口烧录：

```powershell
.\flash.ps1 -Port COM5
```

不指定 `-Port` 时由 ESP-IDF 自动检测串口：

```powershell
.\flash.ps1
```

## 局域网接口

ESP32 每 1 秒在 UDP `3333` 广播身份，并响应 `TTCAR_DISCOVER`：

```json
{"service":"ttcar","version":1,"name":"TT-Car","firmware":"0.4.0","port":80,"ws":"/ws","ip":"192.168.1.107"}
```

| 接口 | 说明 |
| --- | --- |
| `GET /` | 内置手动控制网页 |
| `GET /api/status` | 舵机、油门和指令年龄 |
| `GET /api/identity` | 固件和设备身份 |
| `WS /ws` | 接收控制指令 |

WebSocket 指令：

```text
A90,T30     舵机 90°，前进油门 30%
A70,T-20    舵机 70°，后退油门 20%
STOP        立即停车，保留当前转向
A90,T0      回正并停车
```

超过 500 ms 没有新指令，固件自动把目标油门清零。

## 查找车体

```powershell
.\find_car.ps1 -NoBrowser
```

不接参数会打开 ESP32 内置控制页。电脑必须与 ESP32 在同一局域网，并且路由器未开启客户端隔离。

## 方向与 PWM

| 指令 | 含义 |
| --- | --- |
| `A70` | 最右 |
| `A90` | 居中 |
| `A110` | 最左 |
| `T > 0` | 前进 |
| `T < 0` | 后退 |

电机 PWM 为 20 kHz。默认把摇杆 `1-100%` 映射到 `60-100%` 占空比，以跨过 TT 电机死区。不同电池、地面和负载需要重新测 `Motor start PWM percent`。

## 安全边界

- 这是受监督原型，不是量产控制器。
- 局域网 HTTP/WebSocket 没有鉴权，只能在可信网络使用。
- 软件超时停车不能替代物理急停或断电开关。
- 首次测试应架空车轮，确认前进、后退和左右方向。
