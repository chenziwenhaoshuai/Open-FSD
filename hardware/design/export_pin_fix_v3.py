from __future__ import annotations

import json
import math
import shutil
from pathlib import Path

import trimesh
from build123d import export_step, export_stl

from camera_car_v2 import PARTS


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_pin_fix_v3"
STL_DIR = OUT / "stl"
STEP_DIR = OUT / "step"
PRINT_DIR = OUT / "print"
MODULE_DIR = OUT / "print_modules"

PIN_SPECS = {
    "07_kingpin_cap": {
        "label": "主销盖",
        "copies": 2,
        "module": "01_front_axle",
        "orientation": (180, 0, 0),
        "nominal_hole_mm": 3.30,
        "fit_note": "锥销最大直径 2.86 mm；名义单边间隙 0.22 mm。",
    },
    "21_gearbox_pin": {
        "label": "齿轮箱盖销",
        "copies": 1,
        "module": "02_rear_axle",
        "orientation": (90, 0, 0),
        "nominal_hole_mm": 3.20,
        "fit_note": "2.55 mm 方轴；名义总间隙 0.65 mm。",
    },
    "25_lock_pin": {
        "label": "通用锁销",
        "copies": 8,
        "module": "mixed",
        "orientation": (90, 0, 0),
        "nominal_hole_mm": 3.20,
        "fit_note": "2.55 mm 方轴；名义总间隙 0.65 mm。",
    },
    "26_wheel_lock_pin": {
        "label": "轮轴端销",
        "copies": 4,
        "module": "mixed",
        "orientation": (90, 0, 0),
        "nominal_hole_mm": 3.20,
        "fit_note": "2.55 mm 方轴；T 头加宽至 24 mm，轴端伸入至距孔底约 0.1 mm。",
    },
    "27_steering_lock_pin": {
        "label": "转向锁销",
        "copies": 3,
        "module": "01_front_axle",
        "orientation": (90, 0, 0),
        "nominal_hole_mm": 2.60,
        "fit_note": "2.00 mm 方轴；名义总间隙 0.60 mm。",
    },
    "28_phone_lock_pin": {
        "label": "手机支架锁销",
        "copies": 2,
        "module": "03_other",
        "orientation": (0, 0, 0),
        "nominal_hole_mm": 3.35,
        "fit_note": "2.55 mm 方轴；名义总间隙 0.80 mm。",
    },
}

MODULES = {
    "01_front_axle": "前轴模块",
    "02_rear_axle": "后轴模块",
    "03_other": "其他",
}


def copy_module(part, index):
    if part == "25_lock_pin":
        return "01_front_axle" if index <= 6 else "02_rear_axle"
    if part == "26_wheel_lock_pin":
        return "01_front_axle" if index <= 2 else "02_rear_axle"
    return PIN_SPECS[part]["module"]


def oriented_mesh(path, rotation):
    mesh = trimesh.load_mesh(path, process=True, force="mesh")
    matrix = trimesh.transformations.euler_matrix(
        math.radians(rotation[0]),
        math.radians(rotation[1]),
        math.radians(rotation[2]),
        "sxyz",
    )
    mesh.apply_transform(matrix)
    bounds = mesh.bounds
    mesh.apply_translation(
        [
            -(bounds[0, 0] + bounds[1, 0]) / 2,
            -(bounds[0, 1] + bounds[1, 1]) / 2,
            -mesh.bounds[0, 2],
        ]
    )
    return mesh


def main():
    if OUT.exists():
        shutil.rmtree(OUT)
    for directory in (STL_DIR, STEP_DIR, PRINT_DIR, MODULE_DIR):
        directory.mkdir(parents=True, exist_ok=True)

    report = []
    module_manifests = {name: [] for name in MODULES}
    for part, spec in PIN_SPECS.items():
        solid = PARTS[part]()
        if not solid.is_valid:
            raise RuntimeError(f"{part} is not a valid solid")
        export_step(solid, STEP_DIR / f"{part}.step")
        export_stl(solid, STL_DIR / f"{part}.stl", tolerance=0.05, angular_tolerance=0.12)
        mesh = trimesh.load_mesh(STL_DIR / f"{part}.stl", process=True, force="mesh")
        components = mesh.split(only_watertight=False)
        if len(components) != 1 or not mesh.is_watertight or float(mesh.volume) <= 0:
            raise RuntimeError(f"{part} failed solid/watertight validation")

        bounds = mesh.bounds
        report.append(
            {
                "part": part,
                "label": spec["label"],
                "copies": spec["copies"],
                "nominal_hole_mm": spec["nominal_hole_mm"],
                "fit_note": spec["fit_note"],
                "bbox_mm": [
                    round(float(bounds[1, index] - bounds[0, index]), 3)
                    for index in range(3)
                ],
                "volume_mm3": round(float(mesh.volume), 3),
                "watertight": bool(mesh.is_watertight),
                "single_component": len(components) == 1,
            }
        )

        oriented = oriented_mesh(
            STL_DIR / f"{part}.stl", spec["orientation"]
        )
        for index in range(1, spec["copies"] + 1):
            module = copy_module(part, index)
            module_path = MODULE_DIR / module
            module_path.mkdir(parents=True, exist_ok=True)
            filename = f"{part}_x{index}_print.stl"
            oriented.export(PRINT_DIR / filename, file_type="stl")
            oriented.export(module_path / filename, file_type="stl")
            module_manifests[module].append(
                {
                    "file": filename,
                    "part": part,
                    "copy": index,
                    "label": spec["label"],
                    "orientation": "flat_on_bed",
                    "fit_note": spec["fit_note"],
                }
            )

    for module, entries in module_manifests.items():
        (MODULE_DIR / module / "manifest.json").write_text(
            json.dumps(entries, indent=2, ensure_ascii=False),
            encoding="utf-8",
        )

    report_path = OUT / "pin_fit_report.json"
    report_path.write_text(
        json.dumps(report, indent=2, ensure_ascii=False),
        encoding="utf-8",
    )

    readme = """# 销钉替换包 V3

本包只包含重新设计的打印销钉，不包含也不修改车架、转向节、轮毂、轮辋、齿轮箱、顶板或手机支架。

## 改动

- 通用锁销、齿轮箱销、轮轴端销、手机锁销改为 `2.55 x 2.55 mm` 方轴。
- 转向锁销改为 `2.00 x 2.00 mm` 方轴。
- 所有方轴插入端增加 45 度导入倒角，降低第一层边缘挤料造成的卡滞。
- 轮轴端销 T 头由 20 mm 加宽到 24 mm，轴端伸入至距方孔底部约 0.1 mm。
- 主销盖锥销最大直径由 3.10 mm 缩至 2.86 mm。
- 所有销钉仍为大面贴床平放打印，不需要支撑。

## 打印

- 材料：PETG；100% 填充；0.4 mm 喷嘴。
- 层高建议 `0.16-0.20 mm`。
- 前轴模块使用 `print_modules/01_front_axle/`。
- 后轴模块使用 `print_modules/02_rear_axle/`。
- 手机支架使用 `print_modules/03_other/`。

## 点胶

- 先干装确认销子能进入，再在方轴中段和 T 头内侧面少量点胶。
- 不要让胶流到轮毂外圆、转向节主销或任何需要转动的圆柱面。
- 轮销点胶后，轮子应与销子、轮毂一起转动，不能与转向节轴发生相对轴向滑移。

原零件孔位没有改动，直接使用本包中的新销子替换旧销子即可。
"""
    (OUT / "README.md").write_text(readme, encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False))
    print(f"\nPIN_FIX_BUNDLE: {OUT}")


if __name__ == "__main__":
    main()
