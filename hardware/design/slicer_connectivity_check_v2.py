from __future__ import annotations

import json
from pathlib import Path

import trimesh
from shapely.geometry import LineString
from shapely.ops import polygonize, unary_union


ROOT = Path(__file__).resolve().parents[1]
STL = ROOT / "outputs_v2" / "stl_print" / "03_servo_horn_print.stl"
OUT = ROOT / "outputs_v2" / "servo_horn_layer_report.json"
SUMMARY = ROOT / "outputs_v2" / "servo_horn_layer_summary.txt"
LAYER_STEP = 0.20


def layer_components(mesh, z):
    sections = trimesh.intersections.mesh_plane(
        mesh,
        plane_normal=[0.0, 0.0, 1.0],
        plane_origin=[0.0, 0.0, z],
    )
    lines = []
    for start, end in sections:
        first = (round(float(start[0]), 5), round(float(start[1]), 5))
        second = (round(float(end[0]), 5), round(float(end[1]), 5))
        if first != second:
            lines.append(LineString([first, second]))
    polygons = list(polygonize(unary_union(lines))) if lines else []
    merged = unary_union(polygons)
    parts = (
        list(merged.geoms)
        if hasattr(merged, "geoms")
        else ([merged] if not merged.is_empty else [])
    )
    return [part for part in parts if part.area > 0.01]


def main():
    mesh = trimesh.load_mesh(STL, process=True, force="mesh")
    z_min, z_max = (float(value) for value in mesh.bounds[:, 2])
    layers = []
    z = z_min + 0.05
    while z < z_max:
        components = layer_components(mesh, z)
        layers.append(
            {
                "z_mm": round(z, 3),
                "components": len(components),
                "areas_mm2": sorted(
                    round(float(part.area), 3) for part in components
                ),
            }
        )
        z += LAYER_STEP

    disconnected = [item for item in layers if item["components"] != 1]
    report = {
        "file": STL.relative_to(ROOT).as_posix(),
        "layer_step_mm": LAYER_STEP,
        "layers_checked": len(layers),
        "max_components": max(item["components"] for item in layers),
        "minimum_component_area_mm2": round(
            min(area for item in layers for area in item["areas_mm2"]), 3
        ),
        "disconnected_layers": disconnected,
        "pass": not disconnected,
        "layers": layers,
    }
    text = json.dumps(report, indent=2, ensure_ascii=False)
    OUT.write_text(text, encoding="utf-8")
    SUMMARY.write_text(text, encoding="utf-8")
    print(text)
    if not report["pass"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
