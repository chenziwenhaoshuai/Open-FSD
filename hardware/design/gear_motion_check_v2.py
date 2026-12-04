from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import trimesh

from camera_car_v2 import STL_DIR
from render_v2 import build_assembly, gear_transform


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "gear_motion_report.json"
SUMMARY = ROOT / "outputs_v2" / "gear_motion_summary.txt"


def load_local(name):
    return trimesh.load_mesh(STL_DIR / f"{name}.stl", process=True, force="mesh")


def overlap(first, second):
    if not np.all(first.bounds[0] <= second.bounds[1]) or not np.all(
        second.bounds[0] <= first.bounds[1]
    ):
        return 0.0
    try:
        mesh = trimesh.boolean.intersection([first, second], engine="manifold")
        if mesh is None:
            return 0.0
        return float(abs(mesh.volume))
    except Exception as exc:
        return f"error:{exc}"


def main():
    static = build_assembly()
    local = {
        "pinion": load_local("13_pinion_12t"),
        "idler_1": load_local("14_idler_24t"),
        "idler_2": load_local("14_idler_24t"),
        "axle_gear": load_local("15_axle_gear_24t"),
    }
    moving_pairs = [
        ("pinion", "idler_1"),
        ("idler_1", "idler_2"),
        ("idler_2", "axle_gear"),
    ]
    housing = (
        "rear_module",
        "gearbox_cover",
        "reference_tt",
        "motor_clip_front",
        "motor_clip_rear",
        "top_deck",
    )
    results = []
    for pinion_angle in np.arange(0.0, 30.1, 5.0):
        phases = {
            "pinion": -90.0 + pinion_angle,
            "idler_1": 97.5 - 0.5 * pinion_angle,
            "idler_2": 90.0 + 0.5 * pinion_angle,
            "axle_gear": 97.5 - 0.5 * pinion_angle,
        }
        centers = {
            "pinion": -34.0,
            "idler_1": -52.0,
            "idler_2": -76.0,
            "axle_gear": -100.0,
        }
        gears = {}
        for name, mesh in local.items():
            placed = mesh.copy()
            placed.apply_transform(gear_transform(centers[name], phases[name]))
            gears[name] = placed
        entry = {"pinion_angle_deg": float(pinion_angle), "checks": []}
        for first, second in moving_pairs:
            volume = overlap(gears[first], gears[second])
            entry["checks"].append(
                {
                    "category": "gear_mesh",
                    "a": first,
                    "b": second,
                    "intersection_mm3": round(volume, 5)
                    if isinstance(volume, (int, float))
                    else volume,
                }
            )
        for gear_name, gear_mesh in gears.items():
            for housing_name in housing:
                volume = overlap(gear_mesh, static[housing_name])
                entry["checks"].append(
                    {
                        "category": "gear_to_housing",
                        "a": gear_name,
                        "b": housing_name,
                        "intersection_mm3": round(volume, 5)
                        if isinstance(volume, (int, float))
                        else volume,
                    }
                )
        results.append(entry)
    summary = {
        "pinion_cycle_deg": 30.0,
        "ratio": 2.0,
        "clear": all(
            check["intersection_mm3"] == 0.0
            for entry in results
            for check in entry["checks"]
        ),
        "checks": results,
    }
    OUT.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    summary_payload = {
        "pinion_cycle_deg": summary["pinion_cycle_deg"],
        "ratio": summary["ratio"],
        "clear": summary["clear"],
        "non_zero": [
            {
                "pinion_angle_deg": entry["pinion_angle_deg"],
                **check,
            }
            for entry in results
            for check in entry["checks"]
            if check["intersection_mm3"] != 0.0
        ],
    }
    summary_text = json.dumps(summary_payload, indent=2)
    SUMMARY.write_text(summary_text, encoding="utf-8")
    print(summary_text)


if __name__ == "__main__":
    main()
