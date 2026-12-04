from __future__ import annotations

import json
import math
import shutil
from pathlib import Path

import trimesh


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "outputs_v2" / "stl"
DEST = ROOT / "outputs_v2" / "stl_print"
MODULE_ROOT = ROOT / "outputs_v2" / "print_modules"
MANIFEST_SUMMARY = ROOT / "outputs_v2" / "print_manifest_summary.txt"


PRINT_ORIENTATION = {
    "01_front_steer_module": ("base_down", 0, 0, 0, "Flat base on bed; no support."),
    "02_servo_retainer": ("top_down", 180, 0, 0, "Flat frame on bed; continuous side rails rise."),
    "03_servo_horn": ("flat", 0, 0, 0, "Flat horn socket and arm; no supports."),
    "04_steering_tiebar": ("flat", 0, 0, 0, "Flat tie bar; no supports."),
    "05_knuckle_R": ("upright", 0, 0, 0, "Kingpin barrel vertical; continuous wheel spindle; local support under axle if needed."),
    "06_knuckle_L": ("upright", 0, 0, 0, "Kingpin barrel vertical; continuous wheel spindle; local support under axle if needed."),
    "07_kingpin_cap": ("pin_up", 180, 0, 0, "Flange on bed; tapered retaining pin rises; no support."),
    "08_rear_drive_module": ("base_down", 0, 0, 0, "Base on bed; gearbox and pylons rise."),
    "09_motor_clip_front": ("top_down", 180, 0, 0, "Clamp bar on bed; legs rise."),
    "10_motor_clip_rear": ("top_down", 180, 0, 0, "Clamp bar on bed; legs rise."),
    "11_gearbox_cover": ("side_flat", 0, 90, 0, "Lay the cover plate flat; no integral shafts."),
    "12_motor_coupler": ("socket_down", 0, -90, 0, "Socket face on bed; part rises vertically; 3 mm brim."),
    "13_pinion_12t": ("flat", 0, 0, 0, "Gear axis vertical; print teeth flat."),
    "14_idler_24t": ("flat", 0, 0, 0, "Gear axis vertical; print one at a time or allow spacing."),
    "15_axle_gear_24t": ("flat", 0, 0, 0, "Gear axis vertical; print teeth flat."),
    "16_rear_axle": ("side", 0, 0, 0, "Axis horizontal; continuous shaft with wheel-end pin bores; add brim."),
    "17_wheel_hub": ("flat", 0, 0, 0, "Hub axis vertical; closed body; no supports."),
    "18_wheel_rim": ("flat", 180, 0, 0, "Closed outer face on bed; three vertical through-holes; no support."),
    "19_tire_tpu": ("flat", 0, 0, 0, "Simple solid ring; no overhangs or supports."),
    "20_top_deck": ("top_down", 180, 0, 0, "Plain top face on bed; no underside pockets; no support."),
    "21_gearbox_pin": ("flat", 90, 0, 0, "T-pin lying flat; no support."),
    "22_fit_gauge": ("flat", 0, 0, 0, "Test coupon for print calibration."),
    "23_phone_holder": ("base_down", 0, 0, 0, "Exact PhoneCar v2 holder; base on bed; no supports."),
    "24_phone_post": ("flat", 90, 0, 0, "Square post and T-head lie flat; no supports."),
    "25_lock_pin": ("flat", 90, 0, 0, "Square T-pin lying flat; no support."),
    "26_wheel_lock_pin": ("flat", 90, 0, 0, "Square wheel T-pin lying flat; no support."),
    "27_steering_lock_pin": ("flat", 90, 0, 0, "Square steering T-pin lying flat; no support."),
    "28_phone_lock_pin": ("flat", 0, 0, 0, "Square T-key lying flat; no support."),
    "29_gear_post": ("head_down", 0, 0, 0, "Flange on bed; solid idler shaft rises vertically."),
    "30_pinion_cap": ("head_down", 0, 0, 0, "Round head on bed; square shank rises vertically."),
    "31_rear_axle_spacer": ("flat", 0, 0, 0, "Double-D thrust ring; no support."),
}

PRINT_COUNTS = {
    "07_kingpin_cap": 2,
    "14_idler_24t": 2,
    "17_wheel_hub": 4,
    "18_wheel_rim": 4,
    "19_tire_tpu": 4,
    "21_gearbox_pin": 1,
    "25_lock_pin": 8,
    "26_wheel_lock_pin": 4,
    "27_steering_lock_pin": 3,
    "24_phone_post": 2,
    "28_phone_lock_pin": 2,
    "29_gear_post": 2,
    "30_pinion_cap": 1,
    "31_rear_axle_spacer": 2,
}

MODULE_SPECS = {
    "front_axle": (
        "01_front_axle",
        "前轴模块",
        "前转向模块、舵机固定件、横拉杆、左右转向节和两个前轮。",
    ),
    "rear_axle": (
        "02_rear_axle",
        "后轴模块",
        "TT 电机固定件、后驱齿轮组、贯通后轴、独立齿轮柱和两个后轮。",
    ),
    "other": (
        "03_other",
        "其他",
        "顶板、适配片、原 PhoneCar v2 手机支架及刚性安装件。",
    ),
}

FRONT_PARTS = {
    "01_front_steer_module",
    "02_servo_retainer",
    "03_servo_horn",
    "04_steering_tiebar",
    "05_knuckle_R",
    "06_knuckle_L",
    "07_kingpin_cap",
}
REAR_PARTS = {
    "08_rear_drive_module",
    "09_motor_clip_front",
    "10_motor_clip_rear",
    "11_gearbox_cover",
    "12_motor_coupler",
    "13_pinion_12t",
    "14_idler_24t",
    "15_axle_gear_24t",
    "16_rear_axle",
    "21_gearbox_pin",
    "29_gear_post",
    "30_pinion_cap",
    "31_rear_axle_spacer",
}
OTHER_PARTS = {
    "20_top_deck",
    "22_fit_gauge",
    "23_phone_holder",
    "24_phone_post",
    "28_phone_lock_pin",
}
WHEEL_PARTS = {"17_wheel_hub", "18_wheel_rim", "19_tire_tpu"}
LOCK_PIN_PARTS = {
    "25_lock_pin",
    "26_wheel_lock_pin",
    "27_steering_lock_pin",
    "28_phone_lock_pin",
}


def orient(mesh, rx, ry, rz):
    matrix = trimesh.transformations.euler_matrix(
        math.radians(rx), math.radians(ry), math.radians(rz), "sxyz"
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


def module_for(entry):
    part = entry["part"]
    if part in FRONT_PARTS:
        return "front_axle"
    if part in REAR_PARTS:
        return "rear_axle"
    if part in OTHER_PARTS:
        return "other"
    if part in WHEEL_PARTS:
        return "front_axle" if entry["copy"] <= 2 else "rear_axle"
    if part == "25_lock_pin":
        return "front_axle" if entry["copy"] <= 6 else "rear_axle"
    if part == "26_wheel_lock_pin":
        return "front_axle" if entry["copy"] <= 2 else "rear_axle"
    if part == "27_steering_lock_pin":
        return "front_axle"
    if part == "28_phone_lock_pin":
        return "other"
    raise ValueError(f"Unassigned print part: {part}")


def module_filename(entry, module_key):
    if entry["part"] not in WHEEL_PARTS | LOCK_PIN_PARTS:
        return entry["file"]
    if entry["part"] == "25_lock_pin":
        split_copy = 6
    elif entry["part"] == "27_steering_lock_pin":
        split_copy = 0
    elif entry["part"] == "28_phone_lock_pin":
        return entry["file"]
    else:
        split_copy = 2
    suffix_index = entry["copy"] if module_key == "front_axle" else entry["copy"] - split_copy
    axle = "front" if module_key == "front_axle" else "rear"
    return f"{entry['part']}_{axle}_x{suffix_index}_print.stl"


def organise_modules(manifest):
    module_entries = {key: [] for key in MODULE_SPECS}
    for entry in manifest:
        module_key = module_for(entry)
        folder_name, label, description = MODULE_SPECS[module_key]
        folder = MODULE_ROOT / folder_name
        folder.mkdir(parents=True, exist_ok=True)
        destination_name = module_filename(entry, module_key)
        shutil.copy2(DEST / entry["file"], folder / destination_name)
        module_entries[module_key].append(
            {
                "module": folder_name,
                "module_label": label,
                "module_description": description,
                "file": destination_name,
                "source_file": entry["file"],
                "part": entry["part"],
                "copy": entry["copy"],
                "orientation": entry["orientation"],
                "print_note": entry["print_note"],
                "bbox_mm": entry["bbox_mm"],
                "volume_mm3": entry["volume_mm3"],
            }
        )

    total_files = sum(len(entries) for entries in module_entries.values())
    if total_files != len(manifest):
        raise RuntimeError(
            f"Module split lost files: {total_files} assigned, {len(manifest)} exported"
        )

    module_summary = []
    for module_key, entries in module_entries.items():
        folder_name, label, description = MODULE_SPECS[module_key]
        folder = MODULE_ROOT / folder_name
        (folder / "module_manifest.json").write_text(
            json.dumps(entries, indent=2, ensure_ascii=False),
            encoding="utf-8",
        )
        file_lines = "\n".join(f"- `{entry['file']}`" for entry in entries)
        if module_key == "front_axle":
            notes = (
                "- 结构件：PETG / PLA Tough，4 圈壁。\n"
                "- 轮胎：TPU 95A，2-3 圈壁。\n"
                "- 舵机压框用 4 根方身扁 T 销固定；主销盖是实心锥形插销。\n"
                "- 前轴模块和轮辋均贴床打印，不需要支撑；左右转向节仅在轮轴下方按需加局部支撑。\n"
                "- 本目录含 3 根转向 T 销、4 根舵机压框 T 销、2 根前部顶板 T 销和 2 根前轮轴端 T 销。\n"
                "- 装配前先打印 `03_other/22_fit_gauge_print.stl`。"
            )
        elif module_key == "rear_axle":
            notes = (
                "- 结构件：PETG，4 圈壁。\n"
                "- 齿轮：PETG，100% 填充；后轴 6 圈壁、100% 填充。\n"
                "- 轮胎：TPU 95A，2-3 圈壁。\n"
                "- 后轴轮端为连续轴身，仅保留方形轴端 T 销孔，没有旧版卡环槽。\n"
                "- 两根惰轮柱为独立实心件，柱头朝下竖打；装配后由盖定位，柱端插入齿轮背板。\n"
                "- 轮辋封闭外侧朝下，减重孔为垂直贯穿孔；轮辋和轮胎不需要支撑。"
                "\n- 本目录另含 2 根后部顶板 T 销、2 根后轮轴端 T 销、1 根齿轮箱盖 T 销、2 根齿轮柱、1 个齿轮端盖和 2 个轴端止推环。"
            )
        else:
            notes = (
                "- 顶板：PLA Matte / PLA Basic，顶面朝下打印。\n"
                "- 手机支架：直接使用 PhoneCar v2 原始 STL，PETG / PLA Tough。\n"
                "- 手机安装柱和扁 T 销均为 PETG / PLA Tough，平躺打印。\n"
                "- 顶板底面已去除浅槽和密集筋网，不需要支撑。\n"
                "- `22_fit_gauge_print.stl` 建议最先打印。"
            )
        readme = (
            f"# {label}\n\n"
            f"{description}\n\n"
            f"文件数：**{len(entries)}**\n\n"
            f"## 材料与注意\n\n{notes}\n\n"
            f"## 文件清单\n\n{file_lines}\n\n"
            "所有 STL 已按建议方向摆正，导入切片软件后直接按热床摆放即可。\n"
        )
        (folder / "README.md").write_text(readme, encoding="utf-8")
        module_summary.append(
            {
                "module": module_key,
                "folder": folder_name,
                "label": label,
                "description": description,
                "file_count": len(entries),
            }
        )

    guide_lines = [
        "# TT-SG90 V2 分模块打印目录",
        "",
        "每个子文件夹对应一个装配模块，里面的 STL 已经按建议方向摆正。",
        "",
        "## 文件夹",
        "",
    ]
    for item in module_summary:
        guide_lines.append(
            f"- `{item['folder']}` — {item['label']}：{item['file_count']} 个文件"
        )
    guide_lines.extend(
        [
            "",
            "## 推荐顺序",
            "",
            "1. 先打印 `03_other/22_fit_gauge_print.stl` 检查孔径和配合。",
            "2. 打印前轴模块，干装配转向节、左右轮和舵机固定件。",
            "3. 打印后轴模块，先干装配齿轮组、后轴和 TT 电机。",
            "4. 最后打印顶板、原版手机支架、手机安装柱和手机 T 销。",
            "5. 顶板放置到八个立柱上，再插入 4 根扁平顶板 T 销。",
            "6. 舵机压框放入后，插入 4 根压框 T 销；车轮装好后从轴端插入 4 根车轮 T 销。",
            "7. 横拉杆套到三根转向销上后，从上方插入 3 根转向 T 销。",
            "8. 手机支架安装柱穿过支架和顶板，再从底面推入 2 根手机 T 销。",
            "",
            "优先关闭整盘自动/树状支撑。只有左右转向节的轮轴下方，",
            "以及桥接能力较弱时的舵机压框底面，才考虑少量局部支撑。",
            "",
            f"总计 {total_files} 个打印文件，与原始打印清单一一对应、没有遗漏。",
            "完整明细见 `module_manifest.json`。",
            "",
        ]
    )
    (MODULE_ROOT / "MODULE_GUIDE.md").write_text(
        "\n".join(guide_lines), encoding="utf-8"
    )
    (MODULE_ROOT / "module_manifest.json").write_text(
        json.dumps(
            {
                "total_files": total_files,
                "modules": module_summary,
                "files": [
                    item
                    for module_key in MODULE_SPECS
                    for item in module_entries[module_key]
                ],
            },
            indent=2,
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )
    return module_summary


def main():
    for directory in (DEST, MODULE_ROOT):
        if directory.exists():
            for child in directory.iterdir():
                if child.is_dir():
                    shutil.rmtree(child)
                else:
                    child.unlink()
        directory.mkdir(exist_ok=True)

    manifest = []
    for source in sorted(SOURCE.glob("*.stl")):
        stem = source.stem
        if stem not in PRINT_ORIENTATION:
            continue
        orientation, rx, ry, rz, note = PRINT_ORIENTATION[stem]
        mesh = trimesh.load_mesh(source, process=True, force="mesh")
        mesh = orient(mesh, rx, ry, rz)
        count = PRINT_COUNTS.get(stem, 1)
        for index in range(count):
            suffix = f"_x{index + 1}" if count > 1 else ""
            destination = DEST / f"{stem}{suffix}_print.stl"
            mesh.export(destination)
            size = mesh.extents
            manifest.append(
                {
                    "part": stem,
                    "copy": index + 1,
                    "copies": count,
                    "file": destination.name,
                    "orientation": orientation,
                    "print_note": note,
                    "bbox_mm": [round(float(value), 2) for value in size],
                    "volume_mm3": round(float(mesh.volume), 2),
                }
            )
    (DEST / "print_manifest.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    module_summary = organise_modules(manifest)
    summary_payload = {
        "total_print_files": sum(item["file_count"] for item in module_summary),
        "modules": [
            {
                "folder": item["folder"],
                "file_count": item["file_count"],
            }
            for item in module_summary
        ],
    }
    manifest_text = json.dumps(manifest, indent=2, ensure_ascii=False)
    MANIFEST_SUMMARY.write_text(manifest_text, encoding="utf-8")
    print(json.dumps(summary_payload, indent=2))
    print(manifest_text)


if __name__ == "__main__":
    main()
