from __future__ import annotations

import json
import math
import shutil
from pathlib import Path

import numpy as np
import trimesh
from build123d import export_step, export_stl

from camera_car_v2 import TT_SHAFT_FLAT_HALF, make_motor_coupler, make_tt_reference


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_coupler_fix_v3"
STL_DIR = OUT / "stl"
PRINT_DIR = OUT / "print"
STEP_DIR = OUT / "step"


def orient_for_print(mesh):
    matrix = trimesh.transformations.euler_matrix(
        0.0, math.radians(-90.0), 0.0, "sxyz"
    )
    mesh.apply_transform(matrix)
    mesh.apply_translation(
        [
            -float(mesh.bounds[:, 0].mean()),
            -float(mesh.bounds[:, 1].mean()),
            -float(mesh.bounds[0, 2]),
        ]
    )
    return mesh


def main():
    if OUT.exists():
        shutil.rmtree(OUT)
    for directory in (STL_DIR, PRINT_DIR, STEP_DIR):
        directory.mkdir(parents=True, exist_ok=True)

    solid = make_motor_coupler()
    if not solid.is_valid:
        raise RuntimeError("Motor coupler is not a valid solid")
    export_step(solid, STEP_DIR / "12_motor_coupler.step")
    export_stl(
        solid,
        STL_DIR / "12_motor_coupler.stl",
        tolerance=0.05,
        angular_tolerance=0.12,
    )

    coupler = trimesh.load_mesh(
        STL_DIR / "12_motor_coupler.stl",
        process=True,
        force="mesh",
    )
    components = coupler.split(only_watertight=False)
    if (
        len(components) != 1
        or not coupler.is_watertight
        or float(coupler.volume) <= 0
    ):
        raise RuntimeError("Motor coupler failed solid/watertight validation")

    oriented = orient_for_print(coupler.copy())
    oriented.export(PRINT_DIR / "12_motor_coupler_print.stl", file_type="stl")
    print_mesh = trimesh.load_mesh(
        PRINT_DIR / "12_motor_coupler_print.stl",
        process=True,
        force="mesh",
    )
    print_components = print_mesh.split(only_watertight=False)

    tt_solid = make_tt_reference()
    export_stl(
        tt_solid,
        OUT / "90_reference_bambu_tt_double_d.stl",
        tolerance=0.05,
        angular_tolerance=0.12,
    )
    tt_mesh = trimesh.load_mesh(
        OUT / "90_reference_bambu_tt_double_d.stl",
        process=True,
        force="mesh",
    )
    intersection = trimesh.boolean.intersection(
        [coupler, tt_mesh], engine="manifold"
    )
    overlap_volume = 0.0 if intersection is None else float(abs(intersection.volume))
    if overlap_volume > 0.005:
        raise RuntimeError(f"Coupler overlaps TT shaft by {overlap_volume:.5f} mm3")

    section = coupler.section(
        plane_origin=[15.0, -34.0, 28.0],
        plane_normal=[1.0, 0.0, 0.0],
    )
    section_vertices = np.asarray(section.vertices)
    bore_vertices = section_vertices[
        (np.abs(section_vertices[:, 1] + 34.0) < 4.0)
        & (np.abs(section_vertices[:, 2] - 28.0) < 4.0)
    ]
    bore_z = bore_vertices[:, 2] - 28.0
    flat_vertices = bore_vertices[
        np.abs(np.abs(bore_z) - (TT_SHAFT_FLAT_HALF + 0.10)) < 0.03
    ]
    if len(flat_vertices) < 4:
        raise RuntimeError("Double-D flats were not found in the bore section")

    report = {
        "part": "12_motor_coupler",
        "motor_end_bore": "double-D, 5.6 mm round with 3.7 mm across flats",
        "shaft_reference": "Bambu TT 5.4 mm shaft with two flats at +/-1.75 mm",
        "nominal_radial_clearance_mm": 0.10,
        "nominal_flat_clearance_mm": 0.10,
        "tt_shaft_overlap_mm3": round(overlap_volume, 6),
        "section_flat_half_distance_mm": round(TT_SHAFT_FLAT_HALF + 0.10, 3),
        "section_flat_vertices": int(len(flat_vertices)),
        "single_component": len(components) == 1,
        "watertight": bool(coupler.is_watertight),
        "print_single_component": len(print_components) == 1,
        "print_watertight": bool(print_mesh.is_watertight),
        "print_bed_min_z_mm": round(float(print_mesh.bounds[0, 2]), 5),
        "volume_mm3": round(float(coupler.volume), 3),
        "pass": bool(
            overlap_volume <= 0.005
            and len(components) == 1
            and coupler.is_watertight
            and len(print_components) == 1
            and print_mesh.is_watertight
            and abs(float(print_mesh.bounds[0, 2])) <= 0.001
        ),
    }
    (OUT / "coupler_fit_report.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False),
        encoding="utf-8",
    )
    (OUT / "README.md").write_text(
        """# TT 联轴器双扁孔修正版

电机端孔由原来的单扁孔改为上下对称双扁孔：

- 轴径：`Ø5.6 mm`
- 两扁间距：`3.7 mm`
- 对应 TT 轴：`Ø5.4 mm`，双扁位于中心两侧各 `1.75 mm`
- 名义径向间隙：`0.10 mm`
- 名义扁面间隙：`0.10 mm`

打印：

- 文件：`print/12_motor_coupler_print.stl`
- 12T 齿轮端朝上，电机插座端贴床
- PETG，4 圈壁，建议 3 mm brim
- 不需要支撑

装配：

1. 将联轴器双扁孔对准 TT 电机轴的双扁。
2. 直线压入到底，不要旋转找角度硬拧。
3. 12T 小齿轮从另一端开口套入，再压入方轴端盖。
""",
        encoding="utf-8",
    )
    print(json.dumps(report, indent=2, ensure_ascii=False))
    if not report["pass"]:
        raise SystemExit("Coupler validation failed")


if __name__ == "__main__":
    main()
