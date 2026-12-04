from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np
import trimesh

from camera_car_v2 import (
    AXLE_Z,
    FRONT_Y,
    KINGPIN_X,
    KINGPIN_Y,
    REAR_Y,
    STEER_ARM_LEN,
    TRACK_HALF,
)
from render_v2 import build_assembly


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "motion_report.json"
SUMMARY = ROOT / "outputs_v2" / "motion_summary.txt"


def rotation_z(center, angle_deg):
    angle = math.radians(angle_deg)
    matrix = trimesh.transformations.rotation_matrix(angle, [0, 0, 1])
    translate = np.eye(4)
    translate[:3, 3] = [-center[0], -center[1], -center[2]]
    return (
        trimesh.transformations.translation_matrix(center)
        @ matrix
        @ translate
    )


def translation(x, y, z):
    matrix = np.eye(4)
    matrix[:3, 3] = [x, y, z]
    return matrix


def overlap_volume(first, second):
    if not np.all(first.bounds[0] <= second.bounds[1]) or not np.all(
        second.bounds[0] <= first.bounds[1]
    ):
        return 0.0
    try:
        overlap = trimesh.boolean.intersection([first, second], engine="manifold")
        if overlap is None:
            return 0.0
        return float(abs(overlap.volume))
    except Exception as exc:
        return f"error:{exc}"


def build_steered_scene(base, angle_deg):
    pieces = {name: mesh.copy() for name, mesh in base.items()}
    angle = math.radians(angle_deg)
    for side, names in (
        (
            "R",
            (
                "knuckle_R",
                "wheel_hub_front_R",
                "rim_front_R",
                "tire_front_R",
                "wheel_lock_front_R",
                "steering_lock_pin_R",
            ),
        ),
        (
            "L",
            (
                "knuckle_L",
                "wheel_hub_front_L",
                "rim_front_L",
                "tire_front_L",
                "wheel_lock_front_L",
                "steering_lock_pin_L",
            ),
        ),
    ):
        kingpin_x = KINGPIN_X if side == "R" else -KINGPIN_X
        rotation = rotation_z((kingpin_x, KINGPIN_Y, 0.0), angle_deg)
        for name in names:
            pieces[name].apply_transform(rotation)
    pieces["servo_horn"].apply_transform(rotation_z((0.0, KINGPIN_Y, 0.0), angle_deg))
    pieces["steering_lock_pin_M"].apply_transform(
        rotation_z((0.0, KINGPIN_Y, 0.0), angle_deg)
    )
    dx = STEER_ARM_LEN * math.sin(angle)
    dy = STEER_ARM_LEN * (1.0 - math.cos(angle))
    pieces["steering_tiebar"].apply_transform(translation(dx, dy, 0.0))
    return pieces


def main():
    base = build_assembly()
    wheel_alignment = []
    for axle, axle_y in (("front", FRONT_Y), ("rear", REAR_Y)):
        for side, side_name in ((-1, "L"), (1, "R")):
            suffix = f"{axle}_{side_name}"
            expected = np.array([side * TRACK_HALF, axle_y, AXLE_Z])
            tire_center = base[f"tire_{suffix}"].bounds.mean(axis=0)
            rim_center = base[f"rim_{suffix}"].bounds.mean(axis=0)
            hub_center = base[f"wheel_hub_{suffix}"].bounds.mean(axis=0)
            lock_center = base[f"wheel_lock_{suffix}"].bounds.mean(axis=0)
            tread_low_z = float(base[f"tire_{suffix}"].bounds[0, 2])
            planar_centers = np.vstack(
                (tire_center[:2], rim_center[:2], hub_center[:2])
            )
            planar_error = float(
                np.max(np.linalg.norm(planar_centers - expected[:2], axis=1))
            )
            lock_axial_error = float(
                math.hypot(lock_center[1] - expected[1], lock_center[2] - expected[2])
            )
            wheel_alignment.append(
                {
                    "wheel": suffix,
                    "expected_axis_center_mm": [round(float(v), 3) for v in expected],
                    "max_planar_center_error_mm": round(planar_error, 4),
                    "wheel_lock_axis_error_mm": round(lock_axial_error, 4),
                    "tread_low_z_mm": round(tread_low_z, 4),
                    "pass": bool(
                        planar_error <= 0.05
                        and lock_axial_error <= 0.05
                        and abs(tread_low_z) <= 0.05
                    ),
                }
            )
    if not all(item["pass"] for item in wheel_alignment):
        raise SystemExit("Wheel alignment check failed")
    moving_wheels = {
        "tire_front_R",
        "tire_front_L",
        "rim_front_R",
        "rim_front_L",
        "wheel_hub_front_R",
        "wheel_hub_front_L",
        "wheel_lock_front_R",
        "wheel_lock_front_L",
    }
    moving_steering = {
        "knuckle_R",
        "knuckle_L",
        "steering_tiebar",
        "servo_horn",
        "steering_lock_pin_R",
        "steering_lock_pin_L",
        "steering_lock_pin_M",
    }
    highest_moving_z = max(
        float(base[name].bounds[1, 2])
        for name in moving_wheels | moving_steering
    )
    checks = []
    for angle_deg in range(-35, 36, 1):
        pieces = build_steered_scene(base, angle_deg)
        angle_results = {
            "angle_deg": angle_deg,
            "collisions": [],
            "intentional_contacts": [],
        }
        pairs = []
        for wheel in sorted(moving_wheels):
            for static_name in ("top_deck", "front_module"):
                pairs.append((wheel, static_name, "wheel_vs_chassis"))
        for steering in sorted(moving_steering):
            for static_name in (
                "top_deck",
                "front_module",
                "servo_pin_FL",
                "servo_pin_FR",
                "servo_pin_RL",
                "servo_pin_RR",
            ):
                pairs.append((steering, static_name, "steering_vs_chassis"))
        for wheel in sorted(moving_wheels):
            for steering in ("knuckle_R", "knuckle_L", "steering_tiebar"):
                pairs.append((wheel, steering, "wheel_vs_steering"))
        for lock_pin in (
            "steering_lock_pin_R",
            "steering_lock_pin_L",
            "steering_lock_pin_M",
        ):
            pairs.append((lock_pin, "steering_tiebar", "steering_lock"))
        for left_name, right_name in (
            ("tire_front_L", "tire_front_R"),
            ("rim_front_L", "rim_front_R"),
            ("wheel_hub_front_L", "wheel_hub_front_R"),
        ):
            pairs.append((left_name, right_name, "left_vs_right_wheel"))
        pairs.append(("servo_horn", "servo_retainer", "steering_stop"))
        for first, second, category in pairs:
            volume = overlap_volume(pieces[first], pieces[second])
            threshold = 0.01 if category == "steering_stop" else 0.5
            if isinstance(volume, str) or volume > threshold:
                record = (
                    {
                        "category": category,
                        "a": first,
                        "b": second,
                        "intersection_mm3": round(volume, 4)
                        if isinstance(volume, (int, float))
                        else volume,
                    }
                )
                if (
                    category == "steering_stop"
                    and abs(angle_deg) >= 34
                    and isinstance(volume, (int, float))
                    and volume < 5.0
                ):
                    angle_results["intentional_contacts"].append(record)
                else:
                    angle_results["collisions"].append(record)
        checks.append(angle_results)
    summary = {
        "range_deg": [-35, 35],
        "clear": all(not item["collisions"] for item in checks),
        "angles_checked": len(checks),
        "unintended_collisions": sum(len(item["collisions"]) for item in checks),
        "phone_mount_vertical_clearance_mm": {
            "highest_moving_part_z": round(highest_moving_z, 3),
            "to_phone_holder_bottom": round(
                float(base["phone_holder"].bounds[0, 2]) - highest_moving_z,
                3,
            ),
        },
        "wheel_alignment": wheel_alignment,
        "checks": checks,
    }
    OUT.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    summary_payload = {
        "range_deg": summary["range_deg"],
        "angles_checked": summary["angles_checked"],
        "clear": summary["clear"],
        "unintended_collisions": summary["unintended_collisions"],
        "phone_mount_vertical_clearance_mm": summary[
            "phone_mount_vertical_clearance_mm"
        ],
        "wheel_alignment": summary["wheel_alignment"],
        "intentional_contact_mm3": checks[0]["intentional_contacts"],
    }
    summary_text = json.dumps(summary_payload, indent=2, ensure_ascii=False)
    SUMMARY.write_text(summary_text, encoding="utf-8")
    print(summary_text)


if __name__ == "__main__":
    main()
