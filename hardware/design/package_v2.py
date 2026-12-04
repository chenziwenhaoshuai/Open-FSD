from __future__ import annotations

import json
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2"
RELEASES = ROOT / "releases" / "mechanical"

MODULE_FOLDERS = {
    "front_axle": "01_front_axle",
    "rear_axle": "02_rear_axle",
    "other": "03_other",
}
MODULE_PACKAGES = {
    "front_axle": RELEASES / "TT-Car_V2_print_front_axle.zip",
    "rear_axle": RELEASES / "TT-Car_V2_print_rear_axle.zip",
    "other": RELEASES / "TT-Car_V2_print_other.zip",
}
PRINT_BUNDLE = RELEASES / "TT-Car_V2_print_bundle.zip"
FULL_PACKAGE = RELEASES / "TT-Car_V2_full_project.zip"


def included(path):
    return (
        path.is_file()
        and "__pycache__" not in path.parts
        and not path.name.startswith(".")
        and path.suffix.lower() not in {".tmp"}
    )


def add_tree(archive, source, destination):
    for path in sorted(source.rglob("*")):
        if included(path):
            archive.write(path, (destination / path.relative_to(source)).as_posix())


def add_file(archive, source, destination=None):
    archive.write(source, (destination or Path(source.name)).as_posix())


def verify_print_manifest():
    manifest = json.loads(
        (OUT / "print_modules" / "module_manifest.json").read_text(encoding="utf-8")
    )
    expected = {"front_axle": 25, "rear_axle": 26, "other": 7}
    actual = {
        item["module"]: item["file_count"] for item in manifest["modules"]
    }
    if manifest["total_files"] != 58 or actual != expected:
        raise RuntimeError(
            f"Unexpected print manifest: total={manifest['total_files']} modules={actual}"
        )
    for module_key, folder in MODULE_FOLDERS.items():
        stl_count = len(list((OUT / "print_modules" / folder).glob("*.stl")))
        if stl_count != expected[module_key]:
            raise RuntimeError(
                f"{folder} contains {stl_count} STLs, expected {expected[module_key]}"
            )


def build_module_packages():
    for module_key, folder in MODULE_FOLDERS.items():
        with zipfile.ZipFile(
            MODULE_PACKAGES[module_key],
            "w",
            compression=zipfile.ZIP_DEFLATED,
            compresslevel=6,
        ) as archive:
            add_tree(
                archive,
                OUT / "print_modules" / folder,
                Path(folder),
            )


def build_print_bundle():
    with zipfile.ZipFile(
        PRINT_BUNDLE,
        "w",
        compression=zipfile.ZIP_DEFLATED,
        compresslevel=6,
    ) as archive:
        add_tree(archive, OUT / "print_modules", Path("print_modules"))
        for name in (
            "BOM.md",
            "PRINT_README.md",
            "VERIFICATION.md",
            "printability_report.json",
            "printability_summary.txt",
            "watertight_report.txt",
            "servo_horn_layer_report.json",
            "servo_horn_layer_summary.txt",
        ):
            add_file(archive, OUT / name)
        for name in (
            "01_hero_v2.png",
            "02_top_v2.png",
            "03_side_v2.png",
            "05_clearance_map.png",
            "07_gearbox_v2.png",
            "08_phone_holder_v2.png",
            "09_phone_holder_exploded_v2.png",
            "10_simplified_wheel_v2.png",
            "11_motor_coupler_v2.png",
            "12_gearbox_cover_v2.png",
            "13_t_pins_v2.png",
            "14_servo_horn_v2.png",
            "gear_mesh_15deg.png",
            "steering_sweep_plus35deg.png",
        ):
            add_file(archive, OUT / "preview" / name, Path("preview") / name)


def build_full_package():
    with zipfile.ZipFile(
        FULL_PACKAGE,
        "w",
        compression=zipfile.ZIP_DEFLATED,
        compresslevel=6,
    ) as archive:
        add_file(archive, ROOT / "docs" / "mechanical.md", Path("README.md"))
        add_tree(archive, ROOT / "design", Path("design"))
        add_tree(archive, ROOT / "references", Path("references"))
        add_tree(archive, OUT, Path("outputs_v2"))


def main():
    RELEASES.mkdir(parents=True, exist_ok=True)
    verify_print_manifest()
    build_module_packages()
    build_print_bundle()
    build_full_package()
    for path in (
        MODULE_PACKAGES["front_axle"],
        MODULE_PACKAGES["rear_axle"],
        MODULE_PACKAGES["other"],
        PRINT_BUNDLE,
        FULL_PACKAGE,
    ):
        with zipfile.ZipFile(path) as archive:
            bad = archive.testzip()
            if bad is not None:
                raise RuntimeError(f"{path.name}: corrupt entry {bad}")
        print(f"{path.name}: {path.stat().st_size / 1024 / 1024:.2f} MiB")


if __name__ == "__main__":
    main()
