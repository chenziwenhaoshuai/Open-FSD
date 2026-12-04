from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from camera_car_v2 import (
    DECK_BOTTOM,
    DECK_HALF_X,
    DECK_Y0,
    DECK_Y1,
    WHEEL_R,
)
from motion_check_v2 import build_steered_scene
from render_v2 import build_assembly


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "projection_report.json"
SUMMARY = ROOT / "outputs_v2" / "projection_summary.txt"


def main():
    base = build_assembly()
    top_side_names = {
        "top_deck",
        "phone",
        "phone_holder",
        "phone_post_front",
        "phone_post_rear",
        "phone_lock_front",
        "phone_lock_rear",
    }
    lower_names = [name for name in base if name not in top_side_names]
    phone_mount_names = {"phone_holder"}
    phone_bounds = np.vstack(
        [base[name].bounds for name in base if name in phone_mount_names]
    )
    phone_min = phone_bounds.min(axis=0)
    phone_max = phone_bounds.max(axis=0)
    phone_on_deck = (
        phone_min[0] >= -DECK_HALF_X
        and phone_max[0] <= DECK_HALF_X
        and phone_min[1] >= DECK_Y0
        and phone_max[1] <= DECK_Y1
    )
    records = []
    for angle in range(-90, 91, 5):
        pieces = build_steered_scene(base, angle)
        bounds = np.vstack([pieces[name].bounds for name in lower_names])
        lower_min = bounds.min(axis=0)
        lower_max = bounds.max(axis=0)
        inside = (
            lower_min[0] >= -DECK_HALF_X
            and lower_max[0] <= DECK_HALF_X
            and lower_min[1] >= DECK_Y0
            and lower_max[1] <= DECK_Y1
        )
        records.append(
            {
                "steer_deg": angle,
                "lower_min_xy": lower_min[:2].round(3).tolist(),
                "lower_max_xy": lower_max[:2].round(3).tolist(),
                "fully_covered": bool(inside),
                "margins_mm": {
                    "left": round(lower_min[0] + DECK_HALF_X, 3),
                    "right": round(DECK_HALF_X - lower_max[0], 3),
                    "rear": round(lower_min[1] - DECK_Y0, 3),
                    "front": round(DECK_Y1 - lower_max[1], 3),
                },
            }
        )
    report = {
        "deck_footprint_mm": {
            "width": DECK_HALF_X * 2,
            "length": DECK_Y1 - DECK_Y0,
            "x": [-DECK_HALF_X, DECK_HALF_X],
            "y": [DECK_Y0, DECK_Y1],
        },
        "deck_bottom_z": DECK_BOTTOM,
        "wheel_radius": WHEEL_R,
        "nominal_vertical_clearance_mm": round(DECK_BOTTOM - WHEEL_R * 2, 3),
        "all_states_covered": all(record["fully_covered"] for record in records),
        "phone_mount": {
            "footprint_mm": {
                "width": round(float(phone_max[0] - phone_min[0]), 3),
                "depth": round(float(phone_max[1] - phone_min[1]), 3),
            },
            "fully_on_deck": bool(phone_on_deck),
            "margins_mm": {
                "left": round(float(phone_min[0] + DECK_HALF_X), 3),
                "right": round(float(DECK_HALF_X - phone_max[0]), 3),
                "rear": round(float(phone_min[1] - DECK_Y0), 3),
                "front": round(float(DECK_Y1 - phone_max[1]), 3),
            },
        },
        "worst_case_margins_mm": {
            key: min(record["margins_mm"][key] for record in records)
            for key in ("left", "right", "rear", "front")
        },
        "records": records,
    }
    OUT.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    summary_payload = {key: value for key, value in report.items() if key != "records"}
    SUMMARY.write_text(
        json.dumps(summary_payload, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    print(json.dumps(report, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
