from __future__ import annotations

from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

from render_v2 import COLORS, build_assembly, make_scene, render_scene


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v3_rear_guide"
PREVIEW = OUT / "preview"
BACKGROUND = (246, 246, 243)
INK = (30, 38, 46)
MUTED = (91, 102, 112)
ACCENT = (222, 126, 38)
PANEL = (255, 255, 255)

REAR_NAMES = {
    "rear_module",
    "motor_clip_front",
    "motor_clip_rear",
    "gearbox_cover",
    "gearbox_pin_rear",
    "gear_post_1",
    "gear_post_2",
    "motor_coupler",
    "pinion_cap",
    "pinion",
    "idler_1",
    "idler_2",
    "axle_gear",
    "rear_axle",
    "axle_spacer_L",
    "axle_spacer_R",
    "reference_tt",
    "wheel_hub_rear_L",
    "wheel_hub_rear_R",
    "rim_rear_L",
    "rim_rear_R",
    "tire_rear_L",
    "tire_rear_R",
    "wheel_lock_rear_L",
    "wheel_lock_rear_R",
}


def content_bbox(image):
    array = np.asarray(image.convert("RGB")).astype(np.int16)
    delta = np.max(
        np.abs(array - np.asarray(BACKGROUND, dtype=np.int16)), axis=2
    )
    ys, xs = np.where(delta > 8)
    if len(xs) == 0:
        return (0, 0, image.width, image.height)
    return (
        max(0, int(xs.min()) - 20),
        max(0, int(ys.min()) - 20),
        min(image.width, int(xs.max()) + 21),
        min(image.height, int(ys.max()) + 21),
    )


def place_crop(canvas, draw, path, box, title):
    image = Image.open(path).convert("RGB")
    bbox = content_bbox(image)
    crop = image.crop(bbox)
    left, top, right, bottom = box
    panel_w = right - left
    panel_h = bottom - top
    draw.rounded_rectangle(box, radius=24, fill=PANEL, outline=(218, 222, 224), width=2)
    draw.text(
        (left + 34, top + 24),
        title,
        font=ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 34),
        fill=INK,
    )
    available_w = panel_w - 70
    available_h = panel_h - 120
    scale = min(available_w / crop.width, available_h / crop.height)
    resized = crop.resize(
        (round(crop.width * scale), round(crop.height * scale)),
        Image.Resampling.LANCZOS,
    )
    offset_x = left + (panel_w - resized.width) // 2
    offset_y = top + 86 + (available_h - resized.height) // 2
    canvas.paste(resized, (offset_x, offset_y))
    return {
        "raw_bbox": bbox,
        "scale": scale,
        "offset": (offset_x, offset_y),
    }


def world_to_canvas(world, bounds, crop_transform):
    x, y = world
    xmin, xmax, ymin, ymax = bounds
    left, top, right, bottom = crop_transform["raw_bbox"]
    raw_x = left + (x - xmin) / (xmax - xmin) * (right - left)
    raw_y = top + (ymax - y) / (ymax - ymin) * (bottom - top)
    scale = crop_transform["scale"]
    offset_x, offset_y = crop_transform["offset"]
    return (
        round(offset_x + (raw_x - left) * scale),
        round(offset_y + (raw_y - top) * scale),
    )


def side_to_canvas(world, bounds, crop_transform):
    y, z = world
    ymin, ymax, zmin, zmax = bounds
    left, top, right, bottom = crop_transform["raw_bbox"]
    raw_x = left + (y - ymin) / (ymax - ymin) * (right - left)
    raw_y = top + (zmax - z) / (zmax - zmin) * (bottom - top)
    scale = crop_transform["scale"]
    offset_x, offset_y = crop_transform["offset"]
    return (
        round(offset_x + (raw_x - left) * scale),
        round(offset_y + (raw_y - top) * scale),
    )


def draw_badge(draw, point, label, radius=23):
    x, y = point
    draw.ellipse(
        (x - radius, y - radius, x + radius, y + radius),
        fill=INK,
        outline=(255, 255, 255),
        width=3,
    )
    font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", radius + 3)
    text_box = draw.textbbox((0, 0), label, font=font)
    text_w = text_box[2] - text_box[0]
    text_h = text_box[3] - text_box[1]
    draw.text(
        (x - text_w / 2, y - text_h / 2 - 3),
        label,
        font=font,
        fill=(255, 255, 255),
    )


def draw_arrow(draw, start, end, color=ACCENT, width=5):
    draw.line((start, end), fill=color, width=width)
    angle = np.arctan2(end[1] - start[1], end[0] - start[0])
    length = 18
    spread = 0.55
    points = [
        end,
        (
            end[0] - length * np.cos(angle - spread),
            end[1] - length * np.sin(angle - spread),
        ),
        (
            end[0] - length * np.cos(angle + spread),
            end[1] - length * np.sin(angle + spread),
        ),
    ]
    draw.polygon(points, fill=color)


def main():
    PREVIEW.mkdir(parents=True, exist_ok=True)
    pieces = build_assembly()
    rear = {name: pieces[name].copy() for name in REAR_NAMES}
    top_bounds = (
        float(min(mesh.bounds[0, 0] for mesh in rear.values())),
        float(max(mesh.bounds[1, 0] for mesh in rear.values())),
        float(min(mesh.bounds[0, 1] for mesh in rear.values())),
        float(max(mesh.bounds[1, 1] for mesh in rear.values())),
    )

    top = make_scene(
        rear,
        eye=(0.0, -76.0, 280.0),
        target=(0.0, -76.0, 25.0),
        up=(0, 1, 0),
    )
    top_path = render_scene(
        top,
        PREVIEW / "rear_drive_top_raw.png",
        resolution=(2200, 1900),
    )

    drive = {
        name: mesh.copy()
        for name, mesh in rear.items()
        if name
        not in {
            "gearbox_cover",
            "gearbox_pin_rear",
            "rear_module",
            "motor_clip_front",
            "motor_clip_rear",
            "rear_axle",
            "axle_spacer_L",
            "axle_spacer_R",
            "wheel_hub_rear_L",
            "wheel_hub_rear_R",
            "rim_rear_L",
            "rim_rear_R",
            "tire_rear_L",
            "tire_rear_R",
            "wheel_lock_rear_L",
            "wheel_lock_rear_R",
        }
    }
    side = make_scene(
        drive,
        eye=(150.0, -78.0, 31.0),
        target=(30.0, -78.0, 31.0),
        up=(0, 0, 1),
    )
    drive_bounds = (
        float(min(mesh.bounds[0, 1] for mesh in drive.values())),
        float(max(mesh.bounds[1, 1] for mesh in drive.values())),
        float(min(mesh.bounds[0, 2] for mesh in drive.values())),
        float(max(mesh.bounds[1, 2] for mesh in drive.values())),
    )
    side_path = render_scene(
        side,
        PREVIEW / "rear_drive_geartrain_raw.png",
        resolution=(2200, 1500),
    )

    canvas = Image.new("RGB", (2400, 1870), BACKGROUND)
    draw = ImageDraw.Draw(canvas)
    title_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 58)
    subtitle_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 28)
    body_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 27)
    small_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 23)
    legend_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 25)

    draw.text((58, 28), "后驱总成俯视与装配关系", font=title_font, fill=INK)
    draw.text(
        (60, 96),
        "TT 单轴减速电机 → 联轴器 → 12T → 两个 24T 惰轮 → 24T 后轴齿轮 → 贯通后轴双轮驱动",
        font=subtitle_font,
        fill=MUTED,
    )

    top_box = (50, 150, 1180, 1110)
    side_box = (1220, 150, 2350, 1110)
    top_transform = place_crop(canvas, draw, top_path, top_box, "① 车身俯视（顶板未显示）")
    side_transform = place_crop(
        canvas, draw, side_path, side_box, "② 齿轮组侧视（去壳、去车轮）"
    )

    top_markers = (
        ("1", (0.0, -78.0)),
        ("2", (0.0, -25.0)),
        ("3", (34.0, -34.0)),
        ("4", (34.0, -65.0)),
        ("5", (38.5, -97.0)),
        ("6", (38.3, -125.0)),
        ("7", (41.8, -76.0)),
        ("8", (0.0, -100.0)),
        ("9", (66.2, -100.0)),
    )
    for label, point in top_markers:
        draw_badge(
            draw,
            world_to_canvas(point, top_bounds, top_transform),
            label,
        )

    gear_points = (
        ("A", (-34.0, 28.0)),
        ("B", (-52.0, 28.0)),
        ("C", (-76.0, 28.0)),
        ("D", (-100.0, 28.0)),
    )
    for label, point in gear_points:
        draw_badge(
            draw,
            side_to_canvas(point, drive_bounds, side_transform),
            label,
            radius=25,
        )
    post_badge = side_to_canvas((-64.0, 50.0), drive_bounds, side_transform)
    post_left = side_to_canvas((-52.0, 28.0), drive_bounds, side_transform)
    post_right = side_to_canvas((-76.0, 28.0), drive_bounds, side_transform)
    draw.line((post_badge, post_left), fill=(120, 128, 136), width=2)
    draw.line((post_badge, post_right), fill=(120, 128, 136), width=2)
    draw_badge(draw, post_badge, "E", radius=25)
    y_arrow = side_to_canvas((-92.0, 51.0), drive_bounds, side_transform)[1]
    arrow_start = side_to_canvas((-37.0, 51.0), drive_bounds, side_transform)
    arrow_end = side_to_canvas((-99.0, 51.0), drive_bounds, side_transform)
    draw_arrow(draw, arrow_start, arrow_end)
    arrow_mid_x = (arrow_start[0] + arrow_end[0]) // 2
    draw.text(
        (arrow_mid_x - 54, y_arrow - 38),
        "动力传递",
        font=small_font,
        fill=ACCENT,
    )
    draw.text(
        (1248, 1046),
        "注：齿轮组安装在竖直平面内，所以俯视只看到齿条边缘；右侧才是完整啮合面。",
        font=small_font,
        fill=MUTED,
    )

    legend_top = 1145
    draw.rounded_rectangle(
        (50, legend_top, 2350, 1380),
        radius=22,
        fill=PANEL,
        outline=(218, 222, 224),
        width=2,
    )
    draw.text(
        (78, legend_top + 20),
        "俯视图编号",
        font=ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 30),
        fill=INK,
    )
    left_legend = (
        "① TT 减速电机",
        "② 前/后电机压夹",
        "③ 联轴器 + 12T 小齿轮",
        "④ 两个 24T 惰轮",
        "⑤ 24T 后轴齿轮",
    )
    right_legend = (
        "⑥ 齿轮箱侧盖",
        "⑦ 齿轮箱尾端锁销",
        "⑧ 两根独立齿轮柱",
        "⑨ 贯通后轴 + 后轮 + 轮轴端销",
    )
    for index, text in enumerate(left_legend):
        draw.text((82, legend_top + 70 + index * 32), text, font=legend_font, fill=INK)
    for index, text in enumerate(right_legend):
        draw.text((760, legend_top + 70 + index * 32), text, font=legend_font, fill=INK)

    draw.text(
        (1425, legend_top + 20),
        "齿轮组字母",
        font=ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 30),
        fill=INK,
    )
    side_legend = (
        "A 12T 电机齿轮",
        "B 24T 惰轮 1",
        "C 24T 惰轮 2",
        "D 24T 轴齿轮",
        "E 齿轮柱（从侧盖外侧穿入）",
    )
    for index, text in enumerate(side_legend):
        draw.text(
            (1450, legend_top + 70 + index * 32),
            text,
            font=small_font,
            fill=INK,
        )

    steps_top = 1412
    draw.rounded_rectangle(
        (50, steps_top, 2350, 1826),
        radius=22,
        fill=INK,
    )
    draw.text(
        (82, steps_top + 20),
        "建议装配顺序",
        font=ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 34),
        fill=(255, 255, 255),
    )
    steps_left = (
        "1. 将 TT 电机落进后模块电机槽，前后压夹垂直压入座孔。",
        "2. 联轴器压上 TT 输出轴；12T 从开口端套入，再压入方轴端盖。",
        "3. 按 A→D 顺序放入两个 24T 惰轮和 24T 后轴齿轮。",
        "4. 侧盖底部榫舌先插进底槽，再把侧盖压到位。",
    )
    steps_right = (
        "5. 从侧盖外侧插入两根齿轮柱，穿过惰轮，再锁尾端 T 销。",
        "6. 后轴从任意一侧穿入，经过轴承塔和 24T 轴齿轮。",
        "7. 两侧装止推环、轮毂、轮辋/TPU 胎，最后插轮销并点胶。",
        "注意：齿轮箱盖是右侧竖板，不是水平顶盖。",
    )
    for index, text in enumerate(steps_left):
        draw.text((84, steps_top + 76 + index * 66), text, font=body_font, fill=(255, 255, 255))
    for index, text in enumerate(steps_right):
        draw.text((1228, steps_top + 76 + index * 66), text, font=body_font, fill=(255, 255, 255))

    output = OUT / "rear_drive_assembly_top_guide.png"
    canvas.save(output, format="PNG")
    clean = Image.open(top_path).convert("RGB")
    clean.crop(content_bbox(clean)).resize((1200, 1100), Image.Resampling.LANCZOS).save(
        OUT / "rear_drive_top_view.png"
    )
    print(output)


if __name__ == "__main__":
    main()
