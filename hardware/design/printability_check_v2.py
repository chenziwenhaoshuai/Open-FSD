from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import trimesh


ROOT = Path(__file__).resolve().parents[1]
PRINT_DIR = ROOT / "outputs_v2" / "stl_print"
OUT = ROOT / "outputs_v2" / "printability_report.json"
SUMMARY = ROOT / "outputs_v2" / "printability_summary.txt"


def main():
    records = []
    for source in sorted(PRINT_DIR.glob("*.stl")):
        mesh = trimesh.load_mesh(source, force="mesh", process=True)
        normals = mesh.face_normals
        centers = mesh.triangles_center
        areas = mesh.area_faces
        overhang = (normals[:, 2] < -0.70) & (centers[:, 2] > 0.6)
        overhang_area = float(areas[overhang].sum())
        records.append(
            {
                "file": source.name,
                "part": source.stem.removesuffix("_print"),
                "bbox_z_mm": [
                    round(float(mesh.bounds[0, 2]), 3),
                    round(float(mesh.bounds[1, 2]), 3),
                ],
                "overhang_area_mm2": round(overhang_area, 2),
                "overhang_free": bool(overhang_area < 1.0),
            }
        )

    report = {
        "method": (
            "Geometric proxy only: downward faces steeper than 45 degrees "
            "and more than 0.6 mm above the print bed. Actual slicer support "
            "depends on printer, material, bridging and support settings."
        ),
        "total_print_files": len(records),
        "overhang_free_files": sum(item["overhang_free"] for item in records),
        "records": sorted(
            records, key=lambda item: item["overhang_area_mm2"], reverse=True
        ),
    }
    OUT.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    summary_payload = {
        "total_print_files": report["total_print_files"],
        "overhang_free_files": report["overhang_free_files"],
        "largest": report["records"][:12],
    }
    summary_text = json.dumps(summary_payload, indent=2)
    SUMMARY.write_text(summary_text, encoding="utf-8")
    print(summary_text)


if __name__ == "__main__":
    main()
