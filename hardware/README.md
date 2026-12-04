# Hardware

TT-SG90 无螺丝模块化相机车底盘，面向 Bambu Lab 单轴 TT 减速电机、SG90 舵机和手机支架。

## 主要文件

| 路径 | 内容 |
| --- | --- |
| `models/TT-Car.3mf` | Bambu Studio 整机工程 |
| `models/TT-Car-assembly.glb` | 带颜色的整机 3D 预览 |
| `outputs_v2/print_modules/` | 58 个已摆正的打印 STL，按前轴、后轴、其他分组 |
| `outputs_v2/step/` | 参数化零件 STEP |
| `outputs_v2/stl/` | 装配坐标 STL，用于检查和二次编辑 |
| `outputs_v2/preview/` | 渲染图、转向和齿轮运动 GIF |
| `outputs_v2/` | BOM、打印说明、装配验证和校核报告 |
| `design/` | build123d/trimesh 参数化 CAD、导出和校核脚本 |
| `outputs_pin_fix_v3/` | V3 方形销钉替换件 |
| `outputs_coupler_fix_v3/` | TT 电机双扁孔联轴器修正件 |
| `outputs_v3_rear_guide/` | 后驱总成装配图 |

## 推荐打印顺序

1. 打印 `outputs_v2/print_modules/03_other/22_fit_gauge_print.stl` 检查孔径和材料收缩。
2. 打印前轴模块并干装转向节、舵机压框和车轮。
3. 打印后轴模块并干装齿轮组、后轴和 TT 电机。
4. 打印顶板、手机支架、安装柱和锁销。
5. 按 `outputs_v2/print_modules/MODULE_GUIDE.md` 装配。

## 材料

- 结构件：PETG 或 PLA Tough，4 圈壁，25%-35% 填充。
- 齿轮：PETG，100% 填充。
- 轮胎：TPU 95A。
- 锁销：PETG，100% 填充，大面贴床平放。

## 文档

- [`../docs/mechanical.md`](../docs/mechanical.md)：尺寸、结构、公差、打印与装配
- [`outputs_v2/PRINT_README.md`](outputs_v2/PRINT_README.md)：打印方向和支撑策略
- [`outputs_v2/BOM.md`](outputs_v2/BOM.md)：零件数量和材料
- [`outputs_v2/VERIFICATION.md`](outputs_v2/VERIFICATION.md)：干涉、投影、水密和可打印性校核

第三方尺寸参考和未再分发的参考几何见 [`../references/SOURCES.md`](../references/SOURCES.md)。
