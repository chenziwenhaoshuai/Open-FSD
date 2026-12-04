# CAD Source

参数化底盘使用 `build123d` 建模，导出和校核使用 `trimesh`、`manifold3d`、
`shapely`、`numpy` 和 `Pillow`。

```powershell
python -m pip install -r requirements.txt
python camera_car_v2.py
python export_print_v2.py
python export_assembly_v2.py
```

常用入口：

- `camera_car_v2.py`：参数化零件和 STEP/STL 导出。
- `export_print_v2.py`：按打印方向摆放并生成分模块打印目录。
- `motion_check_v2.py`、`gear_motion_check_v2.py`：转向与齿轮运动干涉检查。
- `static_check_v2.py`、`projection_check_v2.py`：静态配合和顶板投影校核。
- `printability_check_v2.py`、`design_audit_v2.py`、`slicer_connectivity_check_v2.py`：打印与实体检查。
- `export_pin_fix_v3.py`、`export_coupler_fix_v3.py`：V3 销钉和联轴器修正件。

脚本默认以 `hardware/` 为输出根目录，生成 `outputs_v2/`、`outputs_pin_fix_v3/` 等目录。
部分渲染脚本使用 Windows 字体；在 Linux/macOS 上请按需替换字体路径。
