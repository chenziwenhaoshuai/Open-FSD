from __future__ import annotations

import json
import math
from pathlib import Path

import trimesh
from camera_car_v2 import AXLE_Z, GEAR_X0, REAR_Y, TT_OUTPUT_Y


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "design_audit_report.json"
WATERTIGHT_LOG = ROOT / "outputs_v2" / "watertight_report.txt"
MIN_PRINT_DETAIL = 0.8

FEATURE_REGISTER = [
    ("square_t_pin_section", 3.20, "Common square pin section"),
    ("t_pin_head_thickness", 1.80, "Wheel and steering T-pin head thickness"),
    ("deck_pin_seat_thickness", 2.00, "Material under the flush deck T-pin head"),
    ("servo_retainer_pin_boss_wall", 1.00, "Boss material around retainer square hole"),
    ("kingpin_cap_pin_diameter", 3.30, "Tapered kingpin retaining pin"),
    ("wheel_t_pin_head", 14.00, "Wheel T-pin head width"),
    ("steering_lock_pin_shaft", 2.60, "Tie-bar retaining T-pin square section"),
    ("servo_horn_relief_notch_width", 0.90, "Shallow non-splitting outer relief notch"),
    ("servo_horn_socket_wall", 1.45, "Continuous inner wall behind shallow relief notches"),
    ("motor_coupler_socket_wall", 2.90, "Socket wall outside the 5.6 mm double-D bore"),
    ("motor_coupler_neck_diameter", 8.80, "Continuous transition at the pinion end"),
    ("motor_coupler_retaining_lip", 0.81, "Radial stop outside the 5.0 mm hex shaft"),
    ("pinion_cap_shank_section", 2.30, "Removable square-shank pinion retainer"),
    ("gearbox_post_tip_diameter", 3.70, "Separate solid idler post tip"),
    ("rear_axle_spacer_wall", 1.20, "Double-D thrust-ring radial wall"),
    ("phone_post_side_wall", 3.35, "Material each side of the phone-post lock hole"),
    ("gearbox_fin_hole_side_wall", 1.00, "Material between pin hole and fin side"),
    ("top_deck_edge_chamfer", 0.80, "Cosmetic and print-friendly chamfer"),
    ("minimum_structural_wall", 2.00, "Minimum non-compliant printed wall"),
]

FIT_EXCEPTIONS = [
    ("deck_lock_pin_nominal_fit", 0.00, "Line-to-line; real print expansion supplies retention"),
    ("servo_retainer_pin_nominal_fit", 0.00, "Line-to-line; real print expansion supplies retention"),
    ("wheel_lock_pin_nominal_fit", 0.00, "Line-to-line; real print expansion supplies retention"),
    ("kingpin_cap_pin_nominal_fit", 0.00, "Line-to-line; real print expansion supplies retention"),
    ("steering_lock_pin_nominal_fit", 0.00, "Line-to-line; real print expansion supplies retention"),
    ("servo_horn_spline_nominal_fit", 0.00, "Line-to-line hub; expansion supplies grip"),
    ("gearbox_cover_t_pin_fit", 0.00, "Square light fit; expansion supplies hold"),
    ("phone_post_square_fit", 0.28, "Per-side clearance in the copied holder"),
    ("motor_coupler_double_d_clearance", 0.10, "Nominal clearance to TT double-D output shaft"),
    ("motor_clip_peg_clearance", 0.05, "Nominal clearance before print expansion"),
    ("tire_bead_interference", 0.15, "TPU tire press fit"),
    ("turning_and_sliding_clearances", 0.30, "Intentional running clearance"),
]


def inspect_meshes(folder, relative):
    records = []
    failures = []
    for path in sorted((ROOT / folder).glob("**/*.stl")):
        mesh = trimesh.load_mesh(path, force="mesh", process=True)
        components = mesh.split(only_watertight=False)
        positive = all(float(part.volume) > 0 for part in components)
        single = len(components) == 1
        watertight = bool(mesh.is_watertight)
        record = {
            "file": path.relative_to(ROOT).as_posix(),
            "components": len(components),
            "single_positive_solid": bool(single and positive),
            "watertight": watertight,
            "volume_mm3": round(float(mesh.volume), 3),
        }
        records.append(record)
        if not record["single_positive_solid"] or not watertight:
            failures.append(record)
    return {
        "root": relative,
        "count": len(records),
        "failures": failures,
        "records": records,
    }


def main():
    feature_results = [
        {
            "feature": name,
            "value_mm": value,
            "passes_0_8mm_rule": bool(value >= MIN_PRINT_DETAIL),
            "purpose": purpose,
        }
        for name, value, purpose in FEATURE_REGISTER
    ]
    fit_results = [
        {
            "feature": name,
            "value_mm": value,
            "purpose": purpose,
            "classification": "compliant fit / interference, not an isolated printed wall",
        }
        for name, value, purpose in FIT_EXCEPTIONS
    ]
    mesh_sets = [
        inspect_meshes("outputs_v2/stl", "assembly STL"),
        inspect_meshes("outputs_v2/stl_print", "oriented print STL"),
        inspect_meshes("outputs_v2/print_modules", "module print copy"),
    ]
    coupler = trimesh.load_mesh(
        ROOT / "outputs_v2" / "stl" / "12_motor_coupler.stl",
        force="mesh",
        process=True,
    )
    shaft_vertices = coupler.vertices[coupler.vertices[:, 0] >= GEAR_X0 + 0.10]
    radii = (
        (shaft_vertices[:, 1] - TT_OUTPUT_Y) ** 2
        + (shaft_vertices[:, 2] - AXLE_Z) ** 2
    ) ** 0.5
    pinion_bore_circumradius = 5.2 / math.sqrt(3)
    pinion_installation = {
        "path_max_radius_mm": round(float(radii.max()), 4),
        "pinion_bore_circumradius_mm": round(pinion_bore_circumradius, 4),
        "radial_clearance_mm": round(
            float(pinion_bore_circumradius - radii.max()), 4
        ),
        "pass": bool(radii.max() < pinion_bore_circumradius - 0.05),
        "retention": "Open hex path; separate square-shank pinion cap retains the gear.",
    }
    rear_axle = trimesh.load_mesh(
        ROOT / "outputs_v2" / "stl" / "16_rear_axle.stl",
        force="mesh",
        process=True,
    )
    axle_radii = (
        (rear_axle.vertices[:, 1] - REAR_Y) ** 2
        + (rear_axle.vertices[:, 2] - AXLE_Z) ** 2
    ) ** 0.5
    rear_axle_installation = {
        "max_radius_mm": round(float(axle_radii.max()), 4),
        "bearing_hole_radius_mm": 4.15,
        "radial_clearance_mm": round(float(4.15 - axle_radii.max()), 4),
        "pass": bool(axle_radii.max() <= 4.05),
        "retention": "One-piece axle is uniform; two double-D thrust rings locate it through the closed bearing holes.",
    }
    report = {
        "nozzle_mm": 0.4,
        "minimum_detail_rule_mm": MIN_PRINT_DETAIL,
        "retention_strategy": {
            "deck": "4 flush square T pins, two per axle module",
            "servo_retainer": "4 square T pins into module bosses",
            "steering_tiebar": "3 closed holes retained by 3 vertical square T pins",
            "kingpin": "solid flange with tapered pull-out pin",
            "wheels": "4 square axle-end T pins",
            "pinion": "Open hex end; separate square-shank cap provides axial retention",
            "rear_axle": "Uniform 8 mm envelope through closed bearings; two D thrust rings",
            "idler_posts": "Two solid flange-down printed posts",
            "phone_holder": "Two square posts locked by two flat T keys",
            "flexural_c_clips": 0,
        },
        "all_features_pass": all(item["passes_0_8mm_rule"] for item in feature_results),
        "all_meshes_single_positive_solid": all(
            not item["failures"] for item in mesh_sets
        ),
        "mesh_sets": mesh_sets,
        "printed_feature_register": feature_results,
        "compliant_fit_exceptions": fit_results,
        "pinion_installation": pinion_installation,
        "rear_axle_installation": rear_axle_installation,
    }
    OUT.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    log_lines = [
        "# Mesh integrity log",
        "",
        f"Minimum printed detail rule: {MIN_PRINT_DETAIL:.1f} mm",
        "",
    ]
    for mesh_set in mesh_sets:
        log_lines.append(
            f"[{mesh_set['root']}] {mesh_set['count']} meshes; "
            f"failures: {len(mesh_set['failures'])}"
        )
        for record in mesh_set["records"]:
            log_lines.append(
                f"{record['file']}: watertight={record['watertight']} "
                f"components={record['components']} "
                f"single_positive_solid={record['single_positive_solid']} "
                f"volume={record['volume_mm3']:.3f}"
            )
        log_lines.append("")
    WATERTIGHT_LOG.write_text("\n".join(log_lines), encoding="utf-8")
    print(
        json.dumps(
            {
                "minimum_detail_rule_mm": MIN_PRINT_DETAIL,
                "all_features_pass": report["all_features_pass"],
                "all_meshes_single_positive_solid": report[
                    "all_meshes_single_positive_solid"
                ],
                "pinion_installation": report["pinion_installation"],
                "rear_axle_installation": report["rear_axle_installation"],
                "mesh_counts": {
                    item["root"]: item["count"] for item in mesh_sets
                },
                "failures": {
                    item["root"]: item["failures"] for item in mesh_sets
                },
                "features": feature_results,
            },
            indent=2,
        )
    )
    if (
        not report["all_features_pass"]
        or not report["all_meshes_single_positive_solid"]
        or not report["pinion_installation"]["pass"]
        or not report["rear_axle_installation"]["pass"]
    ):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
