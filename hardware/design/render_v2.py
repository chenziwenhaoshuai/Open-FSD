from __future__ import annotations

import math
import os
from pathlib import Path

import numpy as np
import trimesh
from PIL import Image, ImageDraw, ImageFont

from camera_car_v2 import (
    AXLE_Z,
    AXLE_GEAR_PHASE,
    DECK_TOP,
    FRONT_Y,
    PHONE_BARE_THICKNESS,
    PHONE_DOCK_BASE_TOP,
    PHONE_DOCK_YC,
    PHONE_HEIGHT,
    PHONE_POST_BOTTOM_Z,
    PHONE_POST_D,
    PHONE_POST_LOCK_Z,
    PHONE_POST_Y,
    PHONE_WIDTH,
    REAR_Y,
    TRACK_HALF,
    TT_OUTPUT_Y,
)


ROOT = Path(__file__).resolve().parents[1]
STL_DIR = ROOT / "outputs_v2" / "stl"
PREVIEW_DIR = ROOT / "outputs_v2" / "preview"
PRINT_STL_DIR = ROOT / "outputs_v2" / "stl_print"

COLORS = {
    "deck": [224, 220, 209, 255],
    "front": [0, 128, 128, 255],
    "rear": [0, 116, 118, 255],
    "steer": [235, 126, 34, 255],
    "retainer": [239, 177, 66, 255],
    "gear": [235, 92, 42, 255],
    "hub": [238, 113, 64, 255],
    "rim": [193, 201, 208, 255],
    "tire": [25, 27, 30, 255],
    "motor": [225, 177, 24, 255],
    "servo": [46, 111, 223, 255],
    "phone": [50, 54, 61, 255],
    "phone_dock": [0, 114, 116, 255],
    "phone_pad": [47, 50, 54, 255],
    "lock_pin": [238, 158, 48, 255],
}


def transform_matrix(x=0.0, y=0.0, z=0.0, rx=0.0, ry=0.0, rz=0.0):
    matrix = trimesh.transformations.euler_matrix(
        math.radians(rx), math.radians(ry), math.radians(rz), "sxyz"
    )
    matrix[:3, 3] = [x, y, z]
    return matrix


def load_part(name, transform=None, color=None):
    mesh = trimesh.load_mesh(STL_DIR / f"{name}.stl", process=True, force="mesh")
    if transform is not None:
        mesh.apply_transform(transform)
    if color is not None:
        mesh.visual.face_colors = color
    return mesh


def gear_transform(y, phase_deg):
    translate = np.eye(4)
    translate[:3, 3] = [29.2, y, 28.0]
    rotate_y = trimesh.transformations.rotation_matrix(math.radians(90), [0, 1, 0])
    rotate_z = trimesh.transformations.rotation_matrix(math.radians(phase_deg), [0, 0, 1])
    return translate @ rotate_y @ rotate_z


def validate_wheel_placement(pieces):
    for axle_y in (FRONT_Y, REAR_Y):
        axle = "front" if axle_y > 0 else "rear"
        for side, side_name in ((-1, "L"), (1, "R")):
            expected = np.array([side * TRACK_HALF, axle_y, AXLE_Z])
            for part in ("tire", "rim"):
                center = pieces[f"{part}_{axle}_{side_name}"].bounds.mean(axis=0)
                if not np.allclose(center, expected, atol=0.05):
                    raise RuntimeError(
                        f"{part}_{axle}_{side_name} center {center.tolist()} "
                        f"does not match wheel axis {expected.tolist()}"
                    )
            hub_center = pieces[f"wheel_hub_{axle}_{side_name}"].bounds.mean(axis=0)
            if not np.allclose(hub_center[:2], expected[:2], atol=0.05):
                raise RuntimeError(
                    f"wheel_hub_{axle}_{side_name} is off the wheel axis: "
                    f"{hub_center.tolist()} vs {expected.tolist()}"
                )


def build_assembly():
    pieces = {
        "top_deck": load_part("20_top_deck", color=COLORS["deck"]),
        "front_module": load_part("01_front_steer_module", color=COLORS["front"]),
        "servo_retainer": load_part("02_servo_retainer", color=COLORS["retainer"]),
        "servo_horn": load_part("03_servo_horn", color=COLORS["steer"]),
        "steering_tiebar": load_part("04_steering_tiebar", color=COLORS["retainer"]),
        "knuckle_R": load_part("05_knuckle_R", color=COLORS["steer"]),
        "knuckle_L": load_part("06_knuckle_L", color=COLORS["steer"]),
        "kingpin_cap_R": load_part(
            "07_kingpin_cap", transform_matrix(40, 60, 40.0), COLORS["retainer"]
        ),
        "kingpin_cap_L": load_part(
            "07_kingpin_cap", transform_matrix(-40, 60, 40.0), COLORS["retainer"]
        ),
        "rear_module": load_part("08_rear_drive_module", color=COLORS["rear"]),
        "motor_clip_front": load_part("09_motor_clip_front", color=COLORS["retainer"]),
        "motor_clip_rear": load_part("10_motor_clip_rear", color=COLORS["retainer"]),
        "gearbox_cover": load_part("11_gearbox_cover", color=COLORS["retainer"]),
        "gearbox_pin_rear": load_part(
            "21_gearbox_pin",
            transform_matrix(38.3, -127.5, 32.0),
            COLORS["retainer"],
        ),
        "gear_post_1": load_part(
            "29_gear_post",
            transform_matrix(41.8, -52.0, AXLE_Z, ry=-90),
            COLORS["rear"],
        ),
        "gear_post_2": load_part(
            "29_gear_post",
            transform_matrix(41.8, -76.0, AXLE_Z, ry=-90),
            COLORS["rear"],
        ),
        "motor_coupler": load_part("12_motor_coupler", color=COLORS["steer"]),
        "pinion_cap": load_part(
            "30_pinion_cap",
            transform_matrix(39.2, TT_OUTPUT_Y, AXLE_Z, ry=-90),
            COLORS["steer"],
        ),
        "pinion": load_part("13_pinion_12t", gear_transform(-34.0, -90.0), COLORS["gear"]),
        "idler_1": load_part(
            "14_idler_24t", gear_transform(-52.0, 97.5), COLORS["gear"]
        ),
        "idler_2": load_part(
            "14_idler_24t", gear_transform(-76.0, 90.0), COLORS["gear"]
        ),
        "axle_gear": load_part(
            "15_axle_gear_24t",
            gear_transform(-100.0, AXLE_GEAR_PHASE),
            COLORS["gear"],
        ),
        "rear_axle": load_part("16_rear_axle", color=COLORS["hub"]),
        "axle_spacer_R": load_part(
            "31_rear_axle_spacer",
            transform_matrix(50.9, REAR_Y, AXLE_Z, ry=-90),
            COLORS["hub"],
        ),
        "axle_spacer_L": load_part(
            "31_rear_axle_spacer",
            transform_matrix(-50.9, REAR_Y, AXLE_Z, ry=90),
            COLORS["hub"],
        ),
        "reference_tt": load_part("90_reference_bambu_tt", color=COLORS["motor"]),
        "reference_sg90": load_part("91_reference_sg90", color=COLORS["servo"]),
        "phone_holder": load_part(
            "23_phone_holder",
            transform_matrix(0, PHONE_DOCK_YC, DECK_TOP),
            COLORS["phone_dock"],
        ),
        "phone_post_front": load_part(
            "24_phone_post",
            transform_matrix(0, PHONE_POST_Y[1], PHONE_POST_BOTTOM_Z),
            COLORS["retainer"],
        ),
        "phone_post_rear": load_part(
            "24_phone_post",
            transform_matrix(0, PHONE_POST_Y[0], PHONE_POST_BOTTOM_Z),
            COLORS["retainer"],
        ),
        "phone_lock_front": load_part(
            "28_phone_lock_pin",
            transform_matrix(
                0,
                PHONE_POST_Y[1] - PHONE_POST_D / 2 - 0.2,
                PHONE_POST_LOCK_Z,
            ),
            COLORS["lock_pin"],
        ),
        "phone_lock_rear": load_part(
            "28_phone_lock_pin",
            transform_matrix(
                0,
                PHONE_POST_Y[0] + PHONE_POST_D / 2 + 0.2,
                PHONE_POST_LOCK_Z,
                rz=180,
            ),
            COLORS["lock_pin"],
        ),
        "deck_lock_pin_FL": load_part(
            "25_lock_pin", transform_matrix(-24, 78, 64, rx=180), COLORS["lock_pin"]
        ),
        "deck_lock_pin_FR": load_part(
            "25_lock_pin", transform_matrix(24, 78, 64, rx=180), COLORS["lock_pin"]
        ),
        "deck_lock_pin_RL": load_part(
            "25_lock_pin", transform_matrix(-24, -121, 64, rx=180), COLORS["lock_pin"]
        ),
        "deck_lock_pin_RR": load_part(
            "25_lock_pin", transform_matrix(24, -121, 64, rx=180), COLORS["lock_pin"]
        ),
        "servo_pin_FL": load_part(
            "25_lock_pin", transform_matrix(-8.6, 41, 35.0, rx=180), COLORS["lock_pin"]
        ),
        "servo_pin_FR": load_part(
            "25_lock_pin", transform_matrix(8.6, 41, 35.0, rx=180), COLORS["lock_pin"]
        ),
        "servo_pin_RL": load_part(
            "25_lock_pin", transform_matrix(-8.6, 69.25, 35.0, rx=180), COLORS["lock_pin"]
        ),
        "servo_pin_RR": load_part(
            "25_lock_pin", transform_matrix(8.6, 69.25, 35.0, rx=180), COLORS["lock_pin"]
        ),
        "steering_lock_pin_R": load_part(
            "27_steering_lock_pin",
            transform_matrix(40, 44, 45.0, rx=180),
            COLORS["lock_pin"],
        ),
        "steering_lock_pin_L": load_part(
            "27_steering_lock_pin",
            transform_matrix(-40, 44, 45.0, rx=180),
            COLORS["lock_pin"],
        ),
        "steering_lock_pin_M": load_part(
            "27_steering_lock_pin",
            transform_matrix(0, 44, 45.0, rx=180),
            COLORS["lock_pin"],
        ),
        "phone": trimesh.creation.box(
            extents=(PHONE_WIDTH, PHONE_BARE_THICKNESS, PHONE_HEIGHT)
        ),
    }
    pieces["phone"].apply_transform(
        transform_matrix(
            0,
            PHONE_DOCK_YC,
            PHONE_DOCK_BASE_TOP + 0.2 + PHONE_HEIGHT / 2,
        )
    )
    pieces["phone"].visual.face_colors = COLORS["phone"]

    for y in (FRONT_Y, REAR_Y):
        suffix_axle = "front" if y > 0 else "rear"
        for side, angle in ((-1, -90), (1, 90)):
            side_name = "L" if side < 0 else "R"
            suffix = f"{suffix_axle}_{side_name}"
            hub_origin = side * (TRACK_HALF - 5.0)
            rim_origin = side * (TRACK_HALF - 8.0)
            tire_origin = side * (TRACK_HALF - 9.0)
            pieces[f"wheel_hub_{suffix}"] = load_part(
                "17_wheel_hub",
                transform_matrix(hub_origin, y, AXLE_Z, ry=angle),
                COLORS["hub"],
            )
            pieces[f"rim_{suffix}"] = load_part(
                "18_wheel_rim",
                transform_matrix(rim_origin, y, AXLE_Z, ry=angle),
                COLORS["rim"],
            )
            pieces[f"tire_{suffix}"] = load_part(
                "19_tire_tpu",
                transform_matrix(tire_origin, y, AXLE_Z, ry=angle),
                COLORS["tire"],
            )
            lock_origin = side * (TRACK_HALF + 10.2)
            lock_angle = 90 if side < 0 else -90
            pieces[f"wheel_lock_{suffix}"] = load_part(
                "26_wheel_lock_pin",
                transform_matrix(lock_origin, y, AXLE_Z, ry=lock_angle),
                COLORS["lock_pin"],
            )

    validate_wheel_placement(pieces)
    return pieces


def look_at_pose(eye, target, up=(0, 0, 1)):
    eye = np.asarray(eye, dtype=float)
    target = np.asarray(target, dtype=float)
    up = np.asarray(up, dtype=float)
    z_axis = eye - target
    z_axis /= np.linalg.norm(z_axis)
    x_axis = np.cross(up, z_axis)
    if np.linalg.norm(x_axis) < 1e-8:
        x_axis = np.array([1.0, 0.0, 0.0])
    x_axis /= np.linalg.norm(x_axis)
    y_axis = np.cross(z_axis, x_axis)
    pose = np.eye(4)
    pose[:3, 0] = x_axis
    pose[:3, 1] = y_axis
    pose[:3, 2] = z_axis
    pose[:3, 3] = eye
    return pose


def make_scene(pieces, eye=(300, -320, 220), target=(0, -20, 27), up=(0, 0, 1)):
    scene = trimesh.Scene()
    for name, piece in pieces.items():
        scene.add_geometry(piece, node_name=name, geom_name=name)
    scene.camera.fov = (33, 40)
    scene.camera_transform = look_at_pose(eye, target, up)
    return scene


def render_scene(scene, output, resolution=(1600, 1100), background=(246, 246, 243, 255)):
    image_bytes = scene.save_image(
        resolution=resolution,
        visible=True,
        background=list(background),
    )
    image = Image.open(__import__("io").BytesIO(image_bytes)).convert("RGBA")
    canvas = Image.new("RGBA", image.size, background)
    canvas.alpha_composite(image)
    output.parent.mkdir(parents=True, exist_ok=True)
    save_png(canvas.convert("RGB"), output)
    return output


def save_png(image, output):
    temporary = output.with_name(f".{output.stem}.tmp{output.suffix}")
    image.save(temporary, format="PNG")
    os.replace(temporary, output)


def add_caption(input_path, output_path, title, subtitle):
    with Image.open(input_path) as source:
        image = source.convert("RGB")
    draw = ImageDraw.Draw(image)
    title_font = ImageFont.truetype(r"C:\Windows\Fonts\segoeuib.ttf", 44)
    subtitle_font = ImageFont.truetype(r"C:\Windows\Fonts\segoeui.ttf", 24)
    draw.rectangle([0, 0, image.width, 122], fill=(246, 246, 243))
    draw.text((48, 24), title, font=title_font, fill=(27, 35, 43))
    draw.text((50, 79), subtitle, font=subtitle_font, fill=(86, 96, 105))
    save_png(image, output_path)


def render_all():
    for stale_name in (
        "08_phone_dock_v2.png",
        "09_phone_dock_exploded_v2.png",
        "phone_dock_raw_v2.png",
        "phone_dock_exploded_raw_v2.png",
        "coupler_axis.png",
        "coupler_section.png",
        "coupler_section_lines.png",
        "phonecar_phone_holder.png",
        "phonecar_holder_stud.png",
        "phonecar_cross_key.png",
        "phonecar_servo_pin.png",
        "tt_dimensions_crop.png",
    ):
        (PREVIEW_DIR / stale_name).unlink(missing_ok=True)

    pieces = build_assembly()
    car_only = {name: mesh for name, mesh in pieces.items() if name != "phone"}
    hero = make_scene(car_only, eye=(315, -335, 165), target=(0, -20, 34))
    hero_raw = render_scene(hero, PREVIEW_DIR / "hero_raw_v2.png")
    add_caption(
        hero_raw,
        PREVIEW_DIR / "01_hero_v2.png",
        "TT-SG90 Camera Flatbed",
        "168 x 240 mm flat deck  |  twin rear-wheel drive  |  tool-free phone holder",
    )

    top = make_scene(car_only, eye=(0, -20, 540), target=(0, -20, 30), up=(0, 1, 0))
    top_raw = render_scene(top, PREVIEW_DIR / "top_raw_v2.png")
    add_caption(
        top_raw,
        PREVIEW_DIR / "02_top_v2.png",
        "Flat Phone Deck",
        "168 x 240 mm flat deck  |  PhoneCar v2 holder  |  no screws",
    )

    side = make_scene(car_only, eye=(440, -20, 48), target=(0, -20, 34), up=(0, 0, 1))
    side_raw = render_scene(side, PREVIEW_DIR / "side_raw_v2.png")
    add_caption(
        side_raw,
        PREVIEW_DIR / "03_side_v2.png",
        "Side Elevation",
        "Parallel four-bar steering  |  live rear axle  |  12T-24T-24T-24T, 2:1 gear train",
    )

    front = make_scene(car_only, eye=(185, 270, 175), target=(0, 35, 32))
    front_raw = render_scene(front, PREVIEW_DIR / "front_raw_v2.png")
    add_caption(
        front_raw,
        PREVIEW_DIR / "04_front_v2.png",
        "Parallel Steering",
        "Equal-length parallel cranks  |  collision-free from -35 to +35 degrees at 1-degree steps",
    )

    mechanical = {
        name: mesh.copy()
        for name, mesh in pieces.items()
        if not name.startswith("tire_")
        and not name.startswith("deck_lock_pin")
        and not name.startswith("phone_")
        and name not in {"top_deck", "phone"}
    }
    underside = make_scene(
        mechanical,
        eye=(270, -330, -105),
        target=(5, -30, 28),
        up=(0, 0, 1),
    )
    underside_raw = render_scene(underside, PREVIEW_DIR / "underside_raw_v2.png")
    add_caption(
        underside_raw,
        PREVIEW_DIR / "05_underside_v2.png",
        "Drive And Steering",
        "12T pinion -> two 24T idlers -> 24T live-axle gear; SG90 drives a parallel four-bar",
    )

    front_close = {
        name: mesh.copy()
        for name, mesh in pieces.items()
        if name.startswith("knuckle")
        or name in {
            "front_module",
            "steering_tiebar",
            "servo_horn",
            "reference_sg90",
            "wheel_hub_front_L",
            "wheel_hub_front_R",
            "rim_front_L",
            "rim_front_R",
            "tire_front_L",
            "tire_front_R",
            "servo_retainer",
            "servo_pin_FL",
            "servo_pin_FR",
            "servo_pin_RL",
            "servo_pin_RR",
            "wheel_lock_front_L",
            "wheel_lock_front_R",
            "steering_lock_pin_R",
            "steering_lock_pin_L",
            "steering_lock_pin_M",
        }
    }
    steering_view = make_scene(
        front_close,
        eye=(138, 132, 145),
        target=(0, 56, 30),
        up=(0, 0, 1),
    )
    steering_raw = render_scene(steering_view, PREVIEW_DIR / "steering_raw_v2.png")
    add_caption(
        steering_raw,
        PREVIEW_DIR / "06_steering_v2.png",
        "Pin-Locked Steering Linkage",
        "Closed tie-bar holes drop over three posts and are secured by three square T-pins",
    )

    drive_close = {
        name: mesh.copy()
        for name, mesh in pieces.items()
        if name
        in {
            "rear_module",
            "motor_coupler",
            "pinion",
            "idler_1",
            "idler_2",
            "axle_gear",
            "rear_axle",
            "axle_spacer_L",
            "axle_spacer_R",
            "gear_post_1",
            "gear_post_2",
            "pinion_cap",
            "reference_tt",
            "gearbox_cover",
            "rim_rear_L",
            "rim_rear_R",
            "tire_rear_L",
            "tire_rear_R",
            "wheel_hub_rear_L",
            "wheel_hub_rear_R",
            "wheel_lock_rear_L",
            "wheel_lock_rear_R",
        }
    }
    gear_view = make_scene(
        drive_close,
        eye=(150, -235, -85),
        target=(8, -63, 27),
        up=(0, 0, 1),
    )
    gear_raw = render_scene(gear_view, PREVIEW_DIR / "gearbox_raw_v2.png")
    add_caption(
        gear_raw,
        PREVIEW_DIR / "07_gearbox_v2.png",
        "Twin-Wheel Rear Drive",
        "The final gear uses a double-D key on one live axle; both hubs use an 8 mm D drive",
    )

    phone_pieces = {
        name: pieces[name].copy()
        for name in (
            "top_deck",
            "phone_holder",
            "phone_post_front",
            "phone_post_rear",
            "phone_lock_front",
            "phone_lock_rear",
            "phone",
        )
    }
    phone_view = make_scene(
        phone_pieces,
        eye=(300, -330, 190),
        target=(0, -5, 105),
        up=(0, 0, 1),
    )
    phone_raw = render_scene(
        phone_view,
        PREVIEW_DIR / "phone_holder_raw_v2.png",
        resolution=(1500, 1200),
    )
    add_caption(
        phone_raw,
        PREVIEW_DIR / "08_phone_holder_v2.png",
        "PhoneCar v2 Phone Holder",
        "PhoneCar v2 holder  |  76.8 x 9.6 x 32 mm slot  |  rigid T-pin mounting",
    )

    exploded = {
        "top_deck": pieces["top_deck"].copy(),
        "phone_holder": pieces["phone_holder"].copy(),
        "phone_post_front": pieces["phone_post_front"].copy(),
        "phone_post_rear": pieces["phone_post_rear"].copy(),
        "phone_lock_front": pieces["phone_lock_front"].copy(),
        "phone_lock_rear": pieces["phone_lock_rear"].copy(),
    }
    exploded["phone_holder"].apply_translation([0, 0, 22])
    exploded["phone_post_front"].apply_translation([0, 0, 8])
    exploded["phone_post_rear"].apply_translation([0, 0, 8])
    exploded["phone_lock_front"].apply_translation([18, 0, 6])
    exploded["phone_lock_rear"].apply_translation([-18, 0, 6])
    exploded_view = make_scene(
        exploded,
        eye=(235, -235, 180),
        target=(0, -6, 88),
        up=(0, 0, 1),
    )
    exploded_raw = render_scene(
        exploded_view,
        PREVIEW_DIR / "phone_holder_exploded_raw_v2.png",
    )
    add_caption(
        exploded_raw,
        PREVIEW_DIR / "09_phone_holder_exploded_v2.png",
        "Original PhoneCar Holder, New Rigid Mount",
        "Two keyed posts and two flat T-pins; lift out after removing the pins",
    )

    wheel_pieces = {
        name: pieces[name].copy()
        for name in (
            "tire_front_R",
            "rim_front_R",
            "wheel_hub_front_R",
            "wheel_lock_front_R",
            "knuckle_R",
        )
    }
    wheel_view = make_scene(
        wheel_pieces,
        eye=(155, 80, 72),
        target=(55, 60, 28),
        up=(0, 0, 1),
    )
    wheel_raw = render_scene(
        wheel_view,
        PREVIEW_DIR / "simplified_wheel_raw_v2.png",
        resolution=(1300, 1000),
    )
    add_caption(
        wheel_raw,
        PREVIEW_DIR / "10_simplified_wheel_v2.png",
        "Support-Friendly Wheel",
        "Closed-face rim  |  solid TPU ring  |  axle-end lock pin  |  no supports",
    )

    coupler_piece = load_part("12_motor_coupler", color=COLORS["hub"])
    coupler_pinion = load_part(
        "13_pinion_12t",
        gear_transform(TT_OUTPUT_Y, -90.0),
        COLORS["gear"],
    )
    coupler_cap = load_part(
        "30_pinion_cap",
        transform_matrix(39.2, TT_OUTPUT_Y, AXLE_Z, ry=-90),
        COLORS["steer"],
    )
    coupler_scene = make_scene(
        {
            "motor_coupler": coupler_piece,
            "pinion": coupler_pinion,
            "pinion_cap": coupler_cap,
        },
        eye=(62, -62, 50),
        target=(24, -34, 28),
        up=(0, 0, 1),
    )
    coupler_raw = render_scene(
        coupler_scene,
        PREVIEW_DIR / "motor_coupler_raw_v2.png",
        resolution=(1200, 900),
    )
    add_caption(
        coupler_raw,
        PREVIEW_DIR / "11_motor_coupler_v2.png",
        "Reinforced TT Coupler",
        "Open hex end lets the pinion slide on; a square-shank cap retains it",
    )

    cover_piece = trimesh.load_mesh(
        PRINT_STL_DIR / "11_gearbox_cover_print.stl",
        process=True,
        force="mesh",
    )
    cover_piece.visual.face_colors = COLORS["rear"]
    cover_preview = {"gearbox_cover": cover_piece}
    cover_bounds = cover_piece.bounds
    cursor_x = float(cover_bounds[1, 0] + 14.0)
    for index, filename in enumerate(
        ("29_gear_post_x1_print.stl", "29_gear_post_x2_print.stl")
    ):
        post_piece = trimesh.load_mesh(
            PRINT_STL_DIR / filename,
            process=True,
            force="mesh",
        )
        post_piece.apply_translation(
            [
                cursor_x - float(post_piece.bounds[0, 0]),
                float(cover_bounds[:, 1].mean() - post_piece.bounds[:, 1].mean()),
                -float(post_piece.bounds[0, 2]),
            ]
        )
        post_piece.visual.face_colors = COLORS["hub"]
        cover_preview[f"gear_post_{index + 1}"] = post_piece
        cursor_x += float(post_piece.extents[0] + 8.0)
    cover_scene = make_scene(
        cover_preview,
        eye=(120, -175, 110),
        target=(40.0, float(cover_bounds[:, 1].mean()), 6.0),
        up=(0, 0, 1),
    )
    cover_raw = render_scene(
        cover_scene,
        PREVIEW_DIR / "gearbox_cover_raw_v2.png",
        resolution=(1200, 900),
    )
    add_caption(
        cover_raw,
        PREVIEW_DIR / "12_gearbox_cover_v2.png",
        "Gearbox Cover And Separate Posts",
        "Cover prints flat; each solid post prints flange-down and rises vertically",
    )

    pin_files = (
        "21_gearbox_pin_print.stl",
        "25_lock_pin_x1_print.stl",
        "26_wheel_lock_pin_x1_print.stl",
        "27_steering_lock_pin_x1_print.stl",
        "28_phone_lock_pin_x1_print.stl",
    )
    pin_meshes = {}
    cursor = 0.0
    for filename in pin_files:
        mesh = trimesh.load_mesh(
            PRINT_STL_DIR / filename,
            process=True,
            force="mesh",
        )
        mesh.apply_translation(
            [
                cursor - float(mesh.bounds[:, 0].mean()),
                -float(mesh.bounds[:, 1].mean()),
                0.0,
            ]
        )
        mesh.visual.face_colors = COLORS["lock_pin"]
        pin_meshes[filename.removesuffix("_print.stl")] = mesh
        cursor += float(mesh.extents[0]) + 10.0
    pins_scene = make_scene(
        pin_meshes,
        eye=(cursor * 0.55, -cursor * 0.9, cursor * 0.65),
        target=(cursor * 0.45, 0.0, 1.5),
        up=(0, 0, 1),
    )
    pins_raw = render_scene(
        pins_scene,
        PREVIEW_DIR / "t_pins_raw_v2.png",
        resolution=(1400, 900),
    )
    add_caption(
        pins_raw,
        PREVIEW_DIR / "13_t_pins_v2.png",
        "Flat Square T-Pins",
        "Printed lying on their wide face; no round pins standing upright",
    )

    horn_piece = trimesh.load_mesh(
        PRINT_STL_DIR / "03_servo_horn_print.stl",
        process=True,
        force="mesh",
    )
    horn_piece.visual.face_colors = COLORS["steer"]
    horn_scene = make_scene(
        {"servo_horn": horn_piece},
        eye=(55, -90, 90),
        target=tuple(horn_piece.bounds.mean(axis=0)),
        up=(0, 0, 1),
    )
    horn_raw = render_scene(
        horn_scene,
        PREVIEW_DIR / "servo_horn_raw_v2.png",
        resolution=(1200, 900),
    )
    add_caption(
        horn_raw,
        PREVIEW_DIR / "14_servo_horn_v2.png",
        "Servo Horn With Continuous Hub",
        "Shallow outer relief notches only; 1.45 mm continuous socket wall",
    )
    return [
        hero_raw,
        top_raw,
        side_raw,
        front_raw,
        underside_raw,
        steering_raw,
        gear_raw,
        phone_raw,
        exploded_raw,
        wheel_raw,
        coupler_raw,
        cover_raw,
        pins_raw,
        horn_raw,
    ]


if __name__ == "__main__":
    print("\n".join(str(path) for path in render_all()))
