# TT-SG90 V2 打印包

## 分模块目录

打印 STL 已按装配模块分成三个文件夹：

| 文件夹 | 内容 | 文件数 |
| --- | --- | ---: |
| `print_modules/01_front_axle/` | 前转向、舵机固定件、两个前轮、3 根转向 T 销、4 根压框 T 销、2 根顶板 T 销、2 根车轮 T 销 | 25 |
| `print_modules/02_rear_axle/` | TT 电机固定件、后驱齿轮组、两个后轮、1 根齿轮箱 T 销、2 根齿轮柱、1 个齿轮端盖、2 个后轴止推环 | 26 |
| `print_modules/03_other/` | 顶板、适配片、原版手机支架、2 根安装柱、2 根手机 T 销 | 7 |

合计 58 个打印文件。每个文件夹内都有 `README.md` 和对应的 `module_manifest.json`，总说明见 `print_modules/MODULE_GUIDE.md`。

## 先打印这个

打印 `print_modules/03_other/22_fit_gauge_print.stl`，测试孔径：

- 8.0 / 8.2 / 8.4 / 8.6 mm
- 6.0 / 6.2 / 6.4 / 6.6 mm
- 4.0 / 4.2 / 4.4 / 4.6 mm
- 方形 3.0 / 3.1 / 3.2 / 3.3 mm

如果全部偏紧，优先调整切片软件中的孔洞补偿，而不是缩放整个零件。

## 方形 T 销装配

- `21_gearbox_pin` 共 1 根：锁住齿轮箱盖尾端，盖前端由底部纵向榫舌定位。
- `25_lock_pin` 共 8 根：4 根锁顶板，4 根锁舵机压框。
- `26_wheel_lock_pin` 共 4 根：每个车轮从外侧中心插入一根。
- `27_steering_lock_pin` 共 3 根：横拉杆套到三根转向柱后，从上方插入。
- `28_phone_lock_pin` 共 2 根：从顶板底面横推入手机安装柱。
- `29_gear_post` 共 2 根：独立实心惰轮柱，柱头朝下竖打。
- `30_pinion_cap` 共 1 个：12T 齿轮套入后，从联轴器开放端压入。
- `31_rear_axle_spacer` 共 2 个：后轴双扁止推环，装在后轮与轴承柱之间。
- `07_kingpin_cap` 是带实心锥形销的主销盖，不再使用 C 形开口。

全部 T 销都大面贴床平放打印，不需要支撑。方孔只比销体大 `0.05-0.15 mm`，打印膨胀会形成轻摩擦；若孔径偏小，先按方形适配孔调整孔洞补偿。不要用钳子强行压入。

## 推荐参数

- 0.4 mm 喷嘴，0.20 mm 层高。
- 结构件 PETG / PLA Tough，4 圈壁，25%-35% 填充。
- 齿轮 PETG，100% 填充，0.16-0.20 mm 层高。
- 轮胎 TPU 95A，2-3 圈壁。
- 原版手机支架和安装柱 PETG / PLA Tough，4 圈壁，25%-35% 填充。
- 全部 T 销 PETG，100% 填充，平躺打印。
- `03_other/20_top_deck_print.stl` 已翻面：平整手机面在热床，底面只有 3 根纵筋和 3 根横筋，无需支撑。
- `03_other/23_phone_holder_print.stl` 是 PhoneCar v2 原版支架，底座朝下，候选悬垂面为 0。
- `03_other/24_phone_post_x*_print.stl` 已平放，槽口和头部在同一平面，无需支撑。
- `01_front_axle/18_wheel_rim_front_x1_print.stl` 等轮辋已把封闭外侧翻到热床，3 个减重孔均为垂直贯穿孔，无需支撑。
- `01_front_axle/01_front_steer_module_print.stl` 底板直接贴床，无需支撑。
- `02_rear_axle/16_rear_axle_print.stl` 横向打印，建议加 5 mm brim。
- `02_rear_axle/11_gearbox_cover_print.stl` 侧躺平打，不含一体柱。
- `02_rear_axle/29_gear_post_x*_print.stl` 柱头朝下竖打，柱身自然向上生长，无需支撑。
- `02_rear_axle/30_pinion_cap_print.stl` 圆头朝下，方轴向上。
- `02_rear_axle/31_rear_axle_spacer_x*_print.stl` 平放，双扁孔垂直贯穿。
- `02_rear_axle/12_motor_coupler_print.stl` 插座朝下竖打，建议 3 mm brim。
- `21_gearbox_pin_*`、`25_lock_pin_*`、`26_wheel_lock_pin_*`、`27_steering_lock_pin_*`、`28_phone_lock_pin_*` 全部平躺，不需要支撑。
- `01_front_axle/07_kingpin_cap_x1_print.stl` 以法兰朝下打印，锥形销朝上。

## 支撑策略

这次模型已经去掉大面积悬浮结构：前轴没有离床悬空底板，齿轮箱盖的两根柱子改为打印时竖直，所有小销平躺，原版手机支架平底打印。

- 建议关闭整盘“树状/自动支撑”。
- 只有左右转向节的轮轴下方，如果实机出现下垂，可手动添加局部支撑。
- 舵机压框的限位柱会先于压框接触热床；若打印机桥接较差，可只给该小件底面加少量局部支撑。
- 齿轮箱盖、齿轮柱、齿轮端盖、止推环、手机支架、手机安装柱和全部 T 销不需要支撑；联轴器只有约 20 mm² 的小候选悬垂面。
- 轮胎、轮辋和顶板不需要支撑；前轴和后轴模块只保留小桥接。

## 主要结构

- 顶板 168 x 240 mm，顶面平整，底部为简化裙边、3 根纵筋和 3 根横筋。
- 顶板完全覆盖下层结构；轮顶至顶板底面 4.0 mm。
- 四个轮组的轮胎、轮辋和轮毂同心，轮轴中心在 Z = 28 mm，轮胎最低点在 Z = 0；前后轴轮端没有旧版卡环槽。
- 转向：平行四边形四连杆，两侧轮平行转向。
- 后驱：12T → 24T → 24T → 24T，2:1，贯通后轴。
- 联轴器：连续 11.4 mm 插座、2.9 mm 最小壁厚、粗锥形过渡；不再使用薄开口细颈。
- 齿轮盖：平打盖板，底部榫舌进入后模块槽；两根独立实心齿轮柱竖打后穿入盖和齿轮背板。
- 后轴：全轴不超过 Ø8.0，可从闭合轴承孔穿入；轴齿轮双扁孔传动，两端止推环限位。
- 轮辋：外侧封闭盘面 + 3 个垂直贯穿减重孔，前后各 2 只。
- 手机支架：直接复用 PhoneCar v2 原版 `phone_holder.stl`，76.8 x 9.6 x 32 mm 手机槽。
- 装配：全部锁点使用方孔与扁平 T 销；无螺丝、无金属件。

![Hero](preview/01_hero_v2.png)

![Phone holder](preview/08_phone_holder_v2.png)

![Simplified wheel](preview/10_simplified_wheel_v2.png)

![Motor coupler](preview/11_motor_coupler_v2.png)

![Gearbox cover](preview/12_gearbox_cover_v2.png)

![Flat T pins](preview/13_t_pins_v2.png)

![Servo horn](preview/14_servo_horn_v2.png)

## 运动校核

- 转向：-35° 到 +35°，每 1° 一次，71 个姿态，非预期干涉 0。
- 齿轮：完整 30° 啮合周期，零干涉。
- 顶板：全转向范围投影覆盖。
- 舵机压框含 ±35° 机械限位。

![Clearance](preview/05_clearance_map.png)

## 顺序

1. 去毛刺并检查适配片。
2. 用前轴模块装配 SG90 和舵机压框，插入 4 根压框 T 销。
3. 装左右转向节、前轮和横拉杆；插入 3 根转向 T 销和 2 根前轮 T 销，并把主销盖锥形销压入主销顶部。
4. 把加强联轴器装到 TT 轴，12T 齿轮从开放六角端套入，再压入 `30_pinion_cap`。
5. 放入两个惰轮和轴齿轮，落下齿轮箱盖，插入 1 根齿轮箱 T 销和两根独立齿轮柱。
6. 从一侧穿入双扁后轴，安装两个止推环、两个后轮和车轮 T 销。
7. 把顶板放到八个支撑柱上，插入 4 根顶板 T 销；T 头与顶面平齐。
8. 将原版手机支架放在顶板中央，两根安装柱穿过支架和顶板，从底面推入 2 根手机 T 销。

手机槽净宽 76.8 mm、净厚 9.6 mm、插深 32 mm。拆卸时先抽出两根手机 T 销，再向上提起支架和安装柱。

详细设计说明见完整项目包；公差和限制见包内的 `VERIFICATION.md`。
