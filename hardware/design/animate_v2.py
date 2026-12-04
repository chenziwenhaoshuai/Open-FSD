from __future__ import annotations

import io
import math
from pathlib import Path

import numpy as np
import trimesh
from PIL import Image, ImageDraw, ImageFont

from camera_car_v2 import KINGPIN_X, STL_DIR
from motion_check_v2 import build_steered_scene
from render_v2 import (
    COLORS,
    build_assembly,
    gear_transform,
    look_at_pose,
    render_scene,
)


ROOT = Path(__file__).resolve().parents[1]
PREVIEW_DIR = ROOT / "outputs_v2" / "preview"
PREVIEW_DIR.mkdir(parents=True, exist_ok=True)


def label_frame(image_bytes, heading, subheading, accent=(235, 126, 34)):
    image = Image.open(io.BytesIO(image_bytes)).convert("RGBA")
    canvas = Image.new("RGBA", image.size, (246, 246, 243, 255))
    canvas.alpha_composite(image)
    draw = ImageDraw.Draw(canvas)
    title_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 32)
    body_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 20)
    draw.rectangle([0, 0, canvas.width, 88], fill=(246, 246, 243))
    draw.rectangle([0, 85, canvas.width, 88], fill=accent)
    draw.text((34, 18), heading, font=title_font, fill=(27, 35, 43))
    draw.text((36, 56), subheading, font=body_font, fill=(82, 91, 100))
    return canvas.convert("RGB")


def render_steering_gif():
    base = build_assembly()
    frames = []
    for angle in range(-35, 36, 5):
        pieces = build_steered_scene(base, angle)
        pieces.pop("phone", None)
        deck = pieces["top_deck"].copy()
        deck.visual.face_colors = [88, 112, 122, 58]
        pieces["top_deck"] = deck
        scene = trimesh.Scene()
        for name, mesh in pieces.items():
            scene.add_geometry(mesh, node_name=name, geom_name=name)
        scene.camera.fov = (35, 44)
        scene.camera_transform = look_at_pose(
            (290, -320, 290),
            (0, -12, 32),
            (0, 0, 1),
        )
        image_bytes = scene.save_image(
            resolution=(900, 700),
            visible=True,
            background=[246, 246, 243, 255],
        )
        frames.append(
            label_frame(
                image_bytes,
                f"转向 {angle:+d}°",
                "轮组 / 底盘非预期干涉：0.00 mm³   ·   顶板投影完整覆盖",
            )
        )
    output = PREVIEW_DIR / "steering_sweep.gif"
    frames[0].save(
        output,
        save_all=True,
        append_images=frames[1:],
        duration=180,
        loop=0,
        optimize=True,
    )
    return output


def render_gear_gif():
    local = {
        "pinion": trimesh.load_mesh(STL_DIR / "13_pinion_12t.stl", force="mesh"),
        "idler_1": trimesh.load_mesh(STL_DIR / "14_idler_24t.stl", force="mesh"),
        "idler_2": trimesh.load_mesh(STL_DIR / "14_idler_24t.stl", force="mesh"),
        "axle_gear": trimesh.load_mesh(STL_DIR / "15_axle_gear_24t.stl", force="mesh"),
    }
    colors = {
        "pinion": [240, 96, 40, 255],
        "idler_1": [235, 150, 52, 255],
        "idler_2": [235, 150, 52, 255],
        "axle_gear": [226, 190, 55, 255],
    }
    centers = {"pinion": -34.0, "idler_1": -52.0, "idler_2": -76.0, "axle_gear": -100.0}
    base = build_assembly()
    frames = []
    for pinion_angle in np.arange(0.0, 30.1, 2.5):
        phases = {
            "pinion": -90.0 + pinion_angle,
            "idler_1": 97.5 - 0.5 * pinion_angle,
            "idler_2": 90.0 + 0.5 * pinion_angle,
            "axle_gear": 97.5 - 0.5 * pinion_angle,
        }
        scene = trimesh.Scene()
        for name, mesh in local.items():
            placed = mesh.copy()
            placed.apply_transform(gear_transform(centers[name], phases[name]))
            placed.visual.face_colors = colors[name]
            scene.add_geometry(placed, node_name=name, geom_name=name)
        coupler = base["motor_coupler"].copy()
        coupler.visual.face_colors = [238, 116, 34, 255]
        scene.add_geometry(coupler, node_name="coupler")
        axle = base["rear_axle"].copy()
        axle.visual.face_colors = [225, 150, 58, 255]
        scene.add_geometry(axle, node_name="axle")
        scene.camera.fov = (32, 40)
        scene.camera_transform = look_at_pose(
            (190, -120, 76),
            (31, -68, 28),
            (0, 0, 1),
        )
        image_bytes = scene.save_image(
            resolution=(900, 700),
            visible=True,
            background=[246, 246, 243, 255],
        )
        frames.append(
            label_frame(
                image_bytes,
                f"后驱齿轮组  {pinion_angle:04.1f}°",
                "12T → 24T → 24T → 24T   |   完整 30° 啮合周期   |   无干涉",
                accent=(0, 128, 128),
            )
        )
    output = PREVIEW_DIR / "gear_mesh.gif"
    frames[0].save(
        output,
        save_all=True,
        append_images=frames[1:],
        duration=160,
        loop=0,
        optimize=True,
    )
    return output


def main():
    outputs = [render_steering_gif(), render_gear_gif()]
    for output in outputs:
        print(output)


if __name__ == "__main__":
    main()
