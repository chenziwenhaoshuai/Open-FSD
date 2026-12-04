from __future__ import annotations

import math
from pathlib import Path

import numpy as np
import trimesh
from PIL import Image, ImageDraw, ImageFont

from render_v2 import COLORS, make_scene, render_scene


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_coupler_fix_v3"
PREVIEW = OUT / "preview"
BG = (246, 246, 243)
INK = (30, 38, 46)
MUTED = (91, 102, 112)
TEAL = (0, 116, 118)
ORANGE = (222, 126, 38)
BORE = (255, 255, 255)
SHAFT = (194, 200, 205)


def content_bbox(image):
    array = np.asarray(image.convert("RGB")).astype(np.int16)
    delta = np.max(np.abs(array - np.asarray(BG, dtype=np.int16)), axis=2)
    ys, xs = np.where(delta > 8)
    return (
        max(0, int(xs.min()) - 20),
        max(0, int(ys.min()) - 20),
        min(image.width, int(xs.max()) + 21),
        min(image.height, int(ys.max()) + 21),
    )


def double_d_points(radius, flat_half, segments=160):
    angle = math.asin(flat_half / radius)
    x_flat = math.sqrt(radius * radius - flat_half * flat_half)
    points = []
    for index in range(segments + 1):
        theta = angle - 2.0 * angle * index / segments
        points.append((radius * math.cos(theta), radius * math.sin(theta)))
    points.append((-x_flat, -flat_half))
    for index in range(segments + 1):
        theta = math.pi + angle - 2.0 * angle * index / segments
        points.append((radius * math.cos(theta), radius * math.sin(theta)))
    points.append((x_flat, flat_half))
    return points


def scaled_points(points, center, scale):
    cx, cy = center
    return [(cx + x * scale, cy - y * scale) for x, y in points]


def draw_dashed_lines(draw, points, fill, width=3, dash=13, gap=8):
    for start, end in zip(points[:-1], points[1:]):
        length = math.hypot(end[0] - start[0], end[1] - start[1])
        if length <= 1e-6:
            continue
        dx = (end[0] - start[0]) / length
        dy = (end[1] - start[1]) / length
        cursor = 0.0
        while cursor < length:
            dash_end = min(length, cursor + dash)
            draw.line(
                (
                    start[0] + dx * cursor,
                    start[1] + dy * cursor,
                    start[0] + dx * dash_end,
                    start[1] + dy * dash_end,
                ),
                fill=fill,
                width=width,
            )
            cursor += dash + gap


def make_cutaway():
    mesh = trimesh.load_mesh(
        OUT / "stl" / "12_motor_coupler.stl",
        process=True,
        force="mesh",
    )
    cutter = trimesh.creation.box(extents=(16.0, 22.0, 20.0))
    cutter.apply_translation([17.5, -45.0, 28.0])
    cutaway = trimesh.boolean.difference([mesh, cutter], engine="manifold")
    if cutaway is None:
        raise RuntimeError("Unable to create coupler cutaway")
    cutaway.visual.face_colors = COLORS["hub"]
    scene = make_scene(
        {"coupler_cutaway": cutaway},
        eye=(48.0, -74.0, 52.0),
        target=(18.0, -34.0, 28.0),
        up=(0, 0, 1),
    )
    return render_scene(
        scene,
        PREVIEW / "coupler_cutaway_raw.png",
        resolution=(1500, 1100),
    )


def main():
    PREVIEW.mkdir(parents=True, exist_ok=True)
    cutaway_path = make_cutaway()
    canvas = Image.new("RGB", (2000, 1200), BG)
    draw = ImageDraw.Draw(canvas)
    title_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 52)
    subtitle_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 26)
    panel_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 31)
    label_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 27)
    small_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 23)
    dim_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 22)

    draw.text((44, 24), "TT 联轴器双扁孔修正", font=title_font, fill=INK)
    draw.text(
        (46, 88),
        "电机端：Ø5.6 双扁孔，两扁间距 3.7 mm；对应 Ø5.4 双扁电机轴，单边留 0.1 mm",
        font=subtitle_font,
        fill=MUTED,
    )
    draw.rounded_rectangle(
        (36, 140, 975, 1165),
        radius=22,
        fill=(255, 255, 255),
        outline=(217, 221, 224),
        width=2,
    )
    draw.rounded_rectangle(
        (1025, 140, 1964, 1165),
        radius=22,
        fill=(255, 255, 255),
        outline=(217, 221, 224),
        width=2,
    )
    draw.text((70, 166), "联轴器剖切", font=panel_font, fill=INK)
    draw.text((1059, 166), "电机端孔截面", font=panel_font, fill=INK)

    cutaway = Image.open(cutaway_path).convert("RGB")
    bbox = content_bbox(cutaway)
    crop = cutaway.crop(bbox)
    scale = min(805 / crop.width, 830 / crop.height)
    crop = crop.resize(
        (round(crop.width * scale), round(crop.height * scale)),
        Image.Resampling.LANCZOS,
    )
    canvas.paste(
        crop,
        (36 + (939 - crop.width) // 2, 235 + (820 - crop.height) // 2),
    )
    draw.text(
        (82, 1070),
        "剖开电机端近侧，可见双扁孔从插口一直延伸到六角轴过渡段。",
        font=small_font,
        fill=MUTED,
    )

    center = (1488, 610)
    scale = 58.0
    bore_points = double_d_points(2.8, 1.85)
    shaft_points = double_d_points(2.7, 1.75)
    draw.ellipse(
        (
            center[0] - 5.7 * scale,
            center[1] - 5.7 * scale,
            center[0] + 5.7 * scale,
            center[1] + 5.7 * scale,
        ),
        fill=(226, 232, 230),
        outline=(188, 197, 194),
        width=3,
    )
    draw.polygon(scaled_points(bore_points, center, scale), fill=BORE, outline=TEAL)
    draw.polygon(scaled_points(shaft_points, center, scale), fill=SHAFT)
    draw_dashed_lines(
        draw,
        scaled_points(shaft_points, center, scale) + [scaled_points(shaft_points, center, scale)[0]],
        fill=(78, 87, 95),
        width=3,
    )
    x_left = center[0] - 4.2 * scale
    x_right = center[0] + 4.2 * scale
    draw.line((x_left, center[1], x_right, center[1]), fill=(120, 130, 138), width=1)
    draw.line((center[0], center[1] - 4.2 * scale, center[0], center[1] + 4.2 * scale), fill=(120, 130, 138), width=1)

    draw.text((1160, 915), "白色：联轴器双扁孔 Ø5.6 / 3.7", font=label_font, fill=TEAL)
    draw.text((1160, 958), "灰色：TT 电机轴 Ø5.4 / 3.5", font=label_font, fill=(78, 87, 95))
    draw.text((1160, 1001), "虚线：轴装入后的名义轮廓", font=small_font, fill=MUTED)

    draw.line(
        (
            center[0] + 2.8 * scale + 14,
            center[1] - 1.5 * scale,
            center[0] + 6.8 * scale,
            center[1] - 3.5 * scale,
        ),
        fill=TEAL,
        width=3,
    )
    draw.text((center[0] + 5.1 * scale, center[1] - 4.4 * scale), "孔 Ø5.6", font=dim_font, fill=TEAL)

    flat_top = center[1] - 1.85 * scale
    flat_bottom = center[1] + 1.85 * scale
    dim_x = center[0] - 5.0 * scale
    draw.line((dim_x, flat_top, dim_x, flat_bottom), fill=ORANGE, width=3)
    draw.line((dim_x - 8, flat_top, dim_x + 8, flat_top), fill=ORANGE, width=3)
    draw.line((dim_x - 8, flat_bottom, dim_x + 8, flat_bottom), fill=ORANGE, width=3)
    draw.text((dim_x - 80, (flat_top + flat_bottom) / 2 - 16), "3.7", font=dim_font, fill=ORANGE)

    draw.text(
        (1110, 1100),
        "两只扁面各自留约 0.1 mm 间隙，插入时应对准双扁方向直推。",
        font=small_font,
        fill=MUTED,
    )

    output = OUT / "coupler_double_d_fit.png"
    canvas.save(output)
    print(output)


if __name__ == "__main__":
    main()
