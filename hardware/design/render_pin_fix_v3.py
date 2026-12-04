from __future__ import annotations

from pathlib import Path

import trimesh

from render_v2 import COLORS, add_caption, make_scene, render_scene
from verify_pin_fix_v3 import PRINT_DIR, ROOT, add_new_pins
from render_v2 import build_assembly


OUT = ROOT / "outputs_pin_fix_v3" / "preview"


def pin_layout():
    files = (
        "07_kingpin_cap_x1_print.stl",
        "21_gearbox_pin_x1_print.stl",
        "25_lock_pin_x1_print.stl",
        "26_wheel_lock_pin_x1_print.stl",
        "27_steering_lock_pin_x1_print.stl",
        "28_phone_lock_pin_x1_print.stl",
    )
    pieces = {}
    cursor = 0.0
    for filename in files:
        mesh = trimesh.load_mesh(PRINT_DIR / filename, process=True, force="mesh")
        mesh.apply_translation(
            [
                cursor - float(mesh.bounds[:, 0].mean()),
                -float(mesh.bounds[:, 1].mean()),
                0.0,
            ]
        )
        mesh.visual.face_colors = COLORS["lock_pin"]
        pieces[filename.removesuffix("_print.stl")] = mesh
        cursor += float(mesh.extents[0]) + 12.0
    scene = make_scene(
        pieces,
        eye=(cursor * 0.50, -cursor * 0.95, cursor * 0.62),
        target=(cursor * 0.43, 0.0, 1.8),
        up=(0, 0, 1),
    )
    raw = render_scene(scene, OUT / "pin_layout_raw.png", resolution=(1500, 900))
    add_caption(
        raw,
        OUT / "pin_layout.png",
        "Pin Fix V3 Print Set",
        "2.55 mm general pins  |  2.00 mm steering pins  |  flat on bed, no supports",
    )


def wheel_assembly():
    pieces = add_new_pins(build_assembly())
    for name in pieces:
        if "pin" in name or "lock_" in name or "cap_" in name:
            pieces[name].visual.face_colors = COLORS["lock_pin"]
    pieces.pop("phone", None)
    scene = make_scene(
        pieces,
        eye=(150, 180, 100),
        target=(55.0, 60.0, 28.0),
        up=(0, 0, 1),
    )
    raw = render_scene(scene, OUT / "wheel_pin_raw.png", resolution=(1300, 950))
    add_caption(
        raw,
        OUT / "wheel_pin_installed.png",
        "Wheel Pin Fit Check",
        "24 mm T-head  |  full insertion to 0.1 mm above the existing bore floor",
    )


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    pin_layout()
    wheel_assembly()
    print(OUT)


if __name__ == "__main__":
    main()
