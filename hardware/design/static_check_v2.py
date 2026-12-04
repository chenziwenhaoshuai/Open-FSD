from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import trimesh

from camera_car_v2 import (
    PHONE_BARE_THICKNESS,
    PHONE_DOCK_BASE_TOP,
    PHONE_DOCK_YC,
    PHONE_HEIGHT,
    PHONE_SLOT_THICKNESS,
    PHONE_WIDTH,
)
from render_v2 import build_assembly


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "static_report.json"
OUT_TEXT = ROOT / "outputs_v2" / "static_report.txt"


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
    pieces = build_assembly()
    def phone_block(thickness, bottom_z):
        phone = trimesh.creation.box(
            extents=(PHONE_WIDTH, thickness, PHONE_HEIGHT)
        )
        phone.apply_translation(
            [0.0, PHONE_DOCK_YC, bottom_z + PHONE_HEIGHT / 2]
        )
        return phone

    pieces["phone_bare_static"] = phone_block(
        PHONE_BARE_THICKNESS, PHONE_DOCK_BASE_TOP + 0.20
    )
    pieces["phone_max_static"] = phone_block(
        PHONE_SLOT_THICKNESS - 0.60, PHONE_DOCK_BASE_TOP + 0.20
    )
    checks = [
        ("pinion", "idler_1", "gear_mesh"),
        ("idler_1", "idler_2", "gear_mesh"),
        ("idler_2", "axle_gear", "gear_mesh"),
        ("pinion", "rear_module", "gear_to_housing"),
        ("idler_1", "rear_module", "gear_to_housing"),
        ("idler_2", "rear_module", "gear_to_housing"),
        ("axle_gear", "rear_module", "gear_to_housing"),
        ("pinion", "gearbox_cover", "gear_to_housing"),
        ("idler_1", "gearbox_cover", "gear_to_housing"),
        ("idler_2", "gearbox_cover", "gear_to_housing"),
        ("axle_gear", "gearbox_cover", "gear_to_housing"),
        ("pinion", "reference_tt", "gear_to_motor"),
        ("idler_1", "reference_tt", "gear_to_motor"),
        ("idler_2", "reference_tt", "gear_to_motor"),
        ("axle_gear", "reference_tt", "gear_to_motor"),
        ("motor_coupler", "reference_tt", "motor_interface"),
        ("motor_coupler", "pinion", "motor_interface"),
        ("pinion_cap", "motor_coupler", "motor_interface"),
        ("pinion_cap", "pinion", "motor_interface"),
        ("motor_coupler", "gearbox_cover", "motor_interface"),
        ("motor_coupler", "rear_module", "motor_interface"),
        ("rear_axle", "axle_gear", "axle_interface"),
        ("rear_axle", "rear_module", "axle_interface"),
        ("rear_axle", "gearbox_cover", "axle_interface"),
        ("rear_module", "gearbox_cover", "housing_interface"),
        ("gearbox_pin_rear", "rear_module", "cover_pin_interface"),
        ("gearbox_pin_rear", "gearbox_cover", "cover_pin_interface"),
        ("gear_post_1", "gearbox_cover", "gear_post_interface"),
        ("gear_post_1", "rear_module", "gear_post_interface"),
        ("gear_post_1", "idler_1", "gear_post_interface"),
        ("gear_post_2", "gearbox_cover", "gear_post_interface"),
        ("gear_post_2", "rear_module", "gear_post_interface"),
        ("gear_post_2", "idler_2", "gear_post_interface"),
        ("motor_clip_front", "rear_module", "motor_clip_interface"),
        ("motor_clip_rear", "rear_module", "motor_clip_interface"),
        ("motor_clip_front", "reference_tt", "motor_clip_interface"),
        ("motor_clip_rear", "reference_tt", "motor_clip_interface"),
        ("servo_retainer", "front_module", "servo_interface"),
        ("top_deck", "rear_module", "deck_interface"),
        ("top_deck", "front_module", "deck_interface"),
        ("top_deck", "reference_tt", "deck_clearance"),
        ("top_deck", "reference_sg90", "deck_clearance"),
        ("top_deck", "servo_horn", "deck_clearance"),
        ("top_deck", "tire_rear_L", "rear_wheel_clearance"),
        ("top_deck", "tire_rear_R", "rear_wheel_clearance"),
        ("top_deck", "tire_front_L", "front_wheel_clearance"),
        ("top_deck", "tire_front_R", "front_wheel_clearance"),
        ("rear_module", "tire_rear_L", "rear_wheel_clearance"),
        ("rear_module", "tire_rear_R", "rear_wheel_clearance"),
        ("front_module", "reference_sg90", "servo_interface"),
        ("servo_retainer", "reference_sg90", "servo_interface"),
        ("servo_horn", "reference_sg90", "servo_interface"),
        ("kingpin_cap_R", "knuckle_R", "kingpin_cap_clearance"),
        ("kingpin_cap_L", "knuckle_L", "kingpin_cap_clearance"),
        ("kingpin_cap_R", "front_module", "kingpin_cap_clearance"),
        ("kingpin_cap_L", "front_module", "kingpin_cap_clearance"),
        ("steering_tiebar", "servo_horn", "steering_interface"),
        ("steering_tiebar", "knuckle_R", "steering_interface"),
        ("steering_tiebar", "knuckle_L", "steering_interface"),
        ("steering_lock_pin_R", "steering_tiebar", "steering_lock_interface"),
        ("steering_lock_pin_L", "steering_tiebar", "steering_lock_interface"),
        ("steering_lock_pin_M", "steering_tiebar", "steering_lock_interface"),
        ("steering_lock_pin_R", "knuckle_R", "steering_lock_interface"),
        ("steering_lock_pin_L", "knuckle_L", "steering_lock_interface"),
        ("steering_lock_pin_M", "servo_horn", "steering_lock_interface"),
        ("knuckle_R", "front_module", "steering_interface"),
        ("knuckle_L", "front_module", "steering_interface"),
        ("wheel_hub_front_R", "knuckle_R", "wheel_interface"),
        ("wheel_hub_front_L", "knuckle_L", "wheel_interface"),
        ("wheel_hub_rear_R", "rear_axle", "wheel_interface"),
        ("wheel_hub_rear_L", "rear_axle", "wheel_interface"),
        ("axle_spacer_R", "rear_module", "axle_spacer_interface"),
        ("axle_spacer_R", "rear_axle", "axle_spacer_interface"),
        ("axle_spacer_R", "wheel_hub_rear_R", "axle_spacer_interface"),
        ("axle_spacer_R", "rim_rear_R", "axle_spacer_interface"),
        ("axle_spacer_L", "rear_module", "axle_spacer_interface"),
        ("axle_spacer_L", "rear_axle", "axle_spacer_interface"),
        ("axle_spacer_L", "wheel_hub_rear_L", "axle_spacer_interface"),
        ("axle_spacer_L", "rim_rear_L", "axle_spacer_interface"),
        ("tire_rear_R", "rim_rear_R", "tire_interface"),
        ("rim_rear_R", "wheel_hub_rear_R", "hub_interface"),
        ("deck_lock_pin_FL", "top_deck", "deck_pin_interface"),
        ("deck_lock_pin_FL", "front_module", "deck_pin_interface"),
        ("deck_lock_pin_RL", "top_deck", "deck_pin_interface"),
        ("deck_lock_pin_RL", "rear_module", "deck_pin_interface"),
        ("servo_pin_FL", "servo_retainer", "servo_pin_interface"),
        ("servo_pin_FL", "front_module", "servo_pin_interface"),
        ("servo_pin_RL", "servo_retainer", "servo_pin_interface"),
        ("servo_pin_RL", "front_module", "servo_pin_interface"),
        ("wheel_lock_front_R", "wheel_hub_front_R", "wheel_pin_interface"),
        ("wheel_lock_front_R", "rim_front_R", "wheel_pin_interface"),
        ("wheel_lock_front_R", "knuckle_R", "wheel_pin_interface"),
        ("wheel_lock_rear_R", "wheel_hub_rear_R", "wheel_pin_interface"),
        ("wheel_lock_rear_R", "rim_rear_R", "wheel_pin_interface"),
        ("wheel_lock_rear_R", "rear_axle", "wheel_pin_interface"),
        ("phone_holder", "top_deck", "phone_interface"),
        ("phone_holder", "phone_post_front", "phone_post_interface"),
        ("phone_holder", "phone_post_rear", "phone_post_interface"),
        ("phone_post_front", "top_deck", "phone_post_interface"),
        ("phone_post_rear", "top_deck", "phone_post_interface"),
        ("phone_lock_front", "phone_post_front", "phone_lock_interface"),
        ("phone_lock_rear", "phone_post_rear", "phone_lock_interface"),
        ("phone_lock_front", "top_deck", "phone_lock_interface"),
        ("phone_lock_rear", "top_deck", "phone_lock_interface"),
        ("phone_holder", "servo_horn", "phone_clearance"),
        ("phone_holder", "steering_tiebar", "phone_clearance"),
        ("phone_holder", "phone_bare_static", "phone_slot_clearance"),
        ("phone_holder", "phone_max_static", "phone_slot_clearance"),
        ("phone_post_front", "phone_bare_static", "phone_slot_clearance"),
        ("phone_post_rear", "phone_bare_static", "phone_slot_clearance"),
    ]
    results = []
    for first, second, category in checks:
        volume = overlap(pieces[first], pieces[second])
        results.append(
            {
                "category": category,
                "a": first,
                "b": second,
                "intersection_mm3": round(volume, 5)
                if isinstance(volume, (int, float))
                else volume,
            }
        )
    OUT.write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")
    lines = []
    for result in results:
        lines.append(
            f"{result['category']:24s} {result['a']:22s} {result['b']:22s} "
            f"{result['intersection_mm3']}"
        )
    output_text = "\n".join(lines)
    OUT_TEXT.write_text(output_text, encoding="utf-8")
    print(output_text)


if __name__ == "__main__":
    main()
