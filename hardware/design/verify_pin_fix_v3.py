from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np
import trimesh

from camera_car_v2 import (
    AXLE_Z,
    FRONT_Y,
    PHONE_POST_D,
    PHONE_POST_LOCK_Z,
    PHONE_POST_Y,
    REAR_Y,
    TRACK_HALF,
)
from motion_check_v2 import build_steered_scene
from render_v2 import build_assembly


ROOT = Path(__file__).resolve().parents[1]
PIN_DIR = ROOT / "outputs_pin_fix_v3" / "stl"
PRINT_DIR = ROOT / "outputs_pin_fix_v3" / "print"
OUT = ROOT / "outputs_pin_fix_v3" / "assembly_check.json"


def transform(x=0.0, y=0.0, z=0.0, rx=0.0, ry=0.0, rz=0.0):
    matrix = trimesh.transformations.euler_matrix(
        math.radians(rx), math.radians(ry), math.radians(rz), "sxyz"
    )
    matrix[:3, 3] = [x, y, z]
    return matrix


def load_pin(name, matrix=None):
    mesh = trimesh.load_mesh(PIN_DIR / f"{name}.stl", process=True, force="mesh")
    if matrix is not None:
        mesh.apply_transform(matrix)
    return mesh


def overlap(first, second):
    if not np.all(first.bounds[0] <= second.bounds[1]) or not np.all(
        second.bounds[0] <= first.bounds[1]
    ):
        return 0.0
    result = trimesh.boolean.intersection([first, second], engine="manifold")
    if result is None:
        return 0.0
    return float(abs(result.volume))


def add_new_pins(pieces):
    for name in (
        "kingpin_cap_R",
        "kingpin_cap_L",
        "gearbox_pin_rear",
        "deck_lock_pin_FL",
        "deck_lock_pin_FR",
        "deck_lock_pin_RL",
        "deck_lock_pin_RR",
        "servo_pin_FL",
        "servo_pin_FR",
        "servo_pin_RL",
        "servo_pin_RR",
        "steering_lock_pin_R",
        "steering_lock_pin_L",
        "steering_lock_pin_M",
        "wheel_lock_front_L",
        "wheel_lock_front_R",
        "wheel_lock_rear_L",
        "wheel_lock_rear_R",
        "phone_lock_front",
        "phone_lock_rear",
    ):
        pieces.pop(name)

    pieces["kingpin_cap_R"] = load_pin(
        "07_kingpin_cap", transform(40, 60, 40.0)
    )
    pieces["kingpin_cap_L"] = load_pin(
        "07_kingpin_cap", transform(-40, 60, 40.0)
    )
    pieces["gearbox_pin_rear"] = load_pin(
        "21_gearbox_pin", transform(38.3, -127.5, 32.0)
    )
    for x, y, name in (
        (-24, 78, "deck_lock_pin_FL"),
        (24, 78, "deck_lock_pin_FR"),
        (-24, -121, "deck_lock_pin_RL"),
        (24, -121, "deck_lock_pin_RR"),
    ):
        pieces[name] = load_pin("25_lock_pin", transform(x, y, 64, rx=180))
    for x, y, name in (
        (-8.6, 41, "servo_pin_FL"),
        (8.6, 41, "servo_pin_FR"),
        (-8.6, 69.25, "servo_pin_RL"),
        (8.6, 69.25, "servo_pin_RR"),
    ):
        pieces[name] = load_pin("25_lock_pin", transform(x, y, 35, rx=180))
    for x, name in (
        (40, "steering_lock_pin_R"),
        (-40, "steering_lock_pin_L"),
        (0, "steering_lock_pin_M"),
    ):
        pieces[name] = load_pin(
            "27_steering_lock_pin", transform(x, 44, 45, rx=180)
        )
    for axle_y, axle, origin in (
        (FRONT_Y, "front", TRACK_HALF + 10.2),
        (REAR_Y, "rear", TRACK_HALF + 10.2),
    ):
        for side, side_name in ((-1, "L"), (1, "R")):
            angle = 90 if side < 0 else -90
            pieces[f"wheel_lock_{axle}_{side_name}"] = load_pin(
                "26_wheel_lock_pin",
                transform(side * origin, axle_y, AXLE_Z, ry=angle),
            )
    pieces["phone_lock_front"] = load_pin(
        "28_phone_lock_pin",
        transform(
            0,
            PHONE_POST_Y[1] - PHONE_POST_D / 2 - 0.2,
            PHONE_POST_LOCK_Z,
        ),
    )
    pieces["phone_lock_rear"] = load_pin(
        "28_phone_lock_pin",
        transform(
            0,
            PHONE_POST_Y[0] + PHONE_POST_D / 2 + 0.2,
            PHONE_POST_LOCK_Z,
            rz=180,
        ),
    )
    return pieces


def main():
    base = add_new_pins(build_assembly())
    pieces = {name: mesh.copy() for name, mesh in base.items()}
    pin_names = sorted(
        name
        for name in pieces
        if "pin" in name or "cap_" in name or "lock_" in name
    )
    static_names = sorted(name for name in pieces if name not in pin_names)
    collisions = []
    for pin in pin_names:
        for other in static_names:
            volume = overlap(pieces[pin], pieces[other])
            if volume > 0.005:
                collisions.append(
                    {
                        "pin": pin,
                        "other": other,
                        "intersection_mm3": round(volume, 5),
                    }
                )

    motion_collisions = []
    for angle_deg in range(-35, 36):
        steered = build_steered_scene(base, angle_deg)
        for pin in (
            "wheel_lock_front_L",
            "wheel_lock_front_R",
            "steering_lock_pin_R",
            "steering_lock_pin_L",
            "steering_lock_pin_M",
        ):
            for other in (
                "top_deck",
                "front_module",
                "servo_pin_FL",
                "servo_pin_FR",
                "servo_pin_RL",
                "servo_pin_RR",
            ):
                volume = overlap(steered[pin], steered[other])
                if volume > 0.005:
                    motion_collisions.append(
                        {
                            "angle_deg": angle_deg,
                            "pin": pin,
                            "other": other,
                            "intersection_mm3": round(volume, 5),
                        }
                    )

    print_checks = []
    for path in sorted(PRINT_DIR.glob("*.stl")):
        mesh = trimesh.load_mesh(path, process=True, force="mesh")
        components = mesh.split(only_watertight=False)
        print_checks.append(
            {
                "file": path.name,
                "single_component": len(components) == 1,
                "watertight": bool(mesh.is_watertight),
                "bed_min_z_mm": round(float(mesh.bounds[0, 2]), 4),
                "bbox_mm": [
                    round(float(mesh.extents[index]), 3) for index in range(3)
                ],
            }
        )

    failures = [
        item
        for item in print_checks
        if not item["single_component"]
        or not item["watertight"]
        or abs(item["bed_min_z_mm"]) > 0.001
    ]
    summary = {
        "new_pin_instances": len(pin_names),
        "pin_to_static_collisions": collisions,
        "steering_angles_checked": 71,
        "steering_motion_collisions": motion_collisions,
        "print_files": len(print_checks),
        "print_failures": failures,
        "pass": not collisions and not motion_collisions and not failures,
    }
    OUT.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    if not summary["pass"]:
        raise SystemExit("Pin replacement validation failed")


if __name__ == "__main__":
    main()
