from __future__ import annotations

import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

from camera_car_v2 import (
    DECK_HALF_X,
    DECK_Y0,
    DECK_Y1,
    FRONT_Y,
    KINGPIN_X,
    KINGPIN_Y,
    PHONE_DOCK_D,
    PHONE_DOCK_W,
    PHONE_DOCK_YC,
    REAR_Y,
    TRACK_HALF,
    TIRE_W,
    WHEEL_R,
)


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "preview" / "05_clearance_map.png"

SCALE = 3.9
CENTER = (560, 610)


def point(x, y):
    return (CENTER[0] + x * SCALE, CENTER[1] - y * SCALE)


def box(draw, x0, x1, y0, y1, fill=None, outline=None, width=2):
    p0 = point(x0, y0)
    p1 = point(x1, y1)
    draw.rectangle([p0[0], p1[1], p1[0], p0[1]], fill=fill, outline=outline, width=width)


def wheel_polygon(center_x, center_y, angle_deg):
    angle = math.radians(angle_deg)
    cs, sn = math.cos(angle), math.sin(angle)
    corners = []
    for local_x, local_y in (
        (-TIRE_W / 2, -WHEEL_R),
        (TIRE_W / 2, -WHEEL_R),
        (TIRE_W / 2, WHEEL_R),
        (-TIRE_W / 2, WHEEL_R),
    ):
        x = center_x + local_x * cs - local_y * sn
        y = center_y + local_x * sn + local_y * cs
        corners.append(point(x, y))
    return corners


def draw_dimension(draw, a, b, text, offset=(0, 0), font=None):
    ax, ay = a[0] + offset[0], a[1] + offset[1]
    bx, by = b[0] + offset[0], b[1] + offset[1]
    draw.line([(ax, ay), (bx, by)], fill=(62, 74, 86), width=2)
    for tip_x, tip_y in ((ax, ay), (bx, by)):
        draw.ellipse([tip_x - 3, tip_y - 3, tip_x + 3, tip_y + 3], fill=(62, 74, 86))
    mid = ((ax + bx) / 2, (ay + by) / 2)
    box_size = draw.textbbox((0, 0), text, font=font)
    text_w = box_size[2] - box_size[0]
    text_h = box_size[3] - box_size[1]
    draw.rounded_rectangle(
        [mid[0] - text_w / 2 - 6, mid[1] - text_h / 2 - 3, mid[0] + text_w / 2 + 6, mid[1] + text_h / 2 + 3],
        radius=5,
        fill=(247, 246, 242),
    )
    draw.text((mid[0] - text_w / 2, mid[1] - text_h / 2 - 2), text, fill=(40, 50, 60), font=font)


def main():
    canvas = Image.new("RGB", (1800, 1240), (246, 246, 243))
    draw = ImageDraw.Draw(canvas, "RGBA")
    title_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 40)
    section_font = ImageFont.truetype(r"C:\Windows\Fonts\msyhbd.ttc", 24)
    body_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 20)
    small_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 17)
    dim_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 16)

    draw.text((46, 28), "顶部平台覆盖与转向间隙", font=title_font, fill=(28, 38, 47))
    draw.text(
        (48, 80),
        "1° 步进运动学检查：-35° 至 +35° 非预期干涉 0；顶板投影覆盖全部下层零件",
        font=body_font,
        fill=(84, 94, 103),
    )

    deck_p0 = point(-DECK_HALF_X, DECK_Y0)
    deck_p1 = point(DECK_HALF_X, DECK_Y1)
    draw.rounded_rectangle(
        [deck_p0[0], deck_p1[1], deck_p1[0], deck_p0[1]],
        radius=22 * SCALE,
        fill=(222, 218, 207, 255),
        outline=(42, 54, 66, 255),
        width=3,
    )

    draw.rectangle(
        [point(-45, 28)[0], point(-45, 88)[1], point(45, 28)[0], point(45, 88)[1]],
        fill=(0, 128, 128, 70),
        outline=(0, 110, 110, 210),
        width=2,
    )
    draw.rectangle(
        [point(-45.6, -136)[0], point(-45.6, -16)[1], point(45.6, -16)[0], point(45.6, -136)[1]],
        fill=(0, 120, 122, 70),
        outline=(0, 110, 110, 210),
        width=2,
    )

    draw.rectangle(
        [
            point(-PHONE_DOCK_W / 2, PHONE_DOCK_YC - PHONE_DOCK_D / 2)[0],
            point(-PHONE_DOCK_W / 2, PHONE_DOCK_YC + PHONE_DOCK_D / 2)[1],
            point(PHONE_DOCK_W / 2, PHONE_DOCK_YC + PHONE_DOCK_D / 2)[0],
            point(PHONE_DOCK_W / 2, PHONE_DOCK_YC - PHONE_DOCK_D / 2)[1],
        ],
        fill=(0, 114, 116, 55),
        outline=(0, 110, 110, 210),
        width=2,
    )

    rear_centers = ((-TRACK_HALF, REAR_Y, 0.0), (TRACK_HALF, REAR_Y, 0.0))
    for center_x, center_y, angle in rear_centers:
        draw.polygon(wheel_polygon(center_x, center_y, angle), fill=(33, 36, 40, 235))

    for angle in (-35, 35):
        theta = math.radians(angle)
        for side in (-1, 1):
            kingpin_x = side * KINGPIN_X
            center_x = kingpin_x + side * 16.0 * math.cos(theta)
            center_y = KINGPIN_Y + side * 16.0 * math.sin(theta)
            poly = wheel_polygon(center_x, center_y, angle)
            draw.polygon(poly, outline=(225, 116, 42, 235), fill=(225, 116, 42, 24))

    for angle in (0,):
        for side in (-1, 1):
            center_x = side * TRACK_HALF
            center_y = FRONT_Y
            poly = wheel_polygon(center_x, center_y, angle)
            draw.polygon(poly, fill=(33, 36, 40, 235), outline=(20, 22, 24, 255))

    for side in (-1, 1):
        x = side * KINGPIN_X
        draw.line([point(x, KINGPIN_Y), point(x, KINGPIN_Y - 16)], fill=(0, 150, 150, 255), width=3)
        draw.ellipse([point(x, KINGPIN_Y)[0] - 4, point(x, KINGPIN_Y)[1] - 4, point(x, KINGPIN_Y)[0] + 4, point(x, KINGPIN_Y)[1] + 4], fill=(0, 150, 150, 255))

    draw_dimension(draw, point(-DECK_HALF_X, DECK_Y1 + 16), point(DECK_HALF_X, DECK_Y1 + 16), "顶板宽 168 mm", font=dim_font)
    draw_dimension(draw, point(DECK_HALF_X + 13, DECK_Y0), point(DECK_HALF_X + 13, DECK_Y1), "顶板长 240 mm", font=dim_font)
    draw_dimension(draw, point(-TRACK_HALF, REAR_Y - 35), point(TRACK_HALF, REAR_Y - 35), "后轮距 112 mm", font=dim_font)
    draw_dimension(draw, point(-95, REAR_Y), point(-95, FRONT_Y), "轴距 160 mm", font=dim_font)
    draw.text((point(-73, FRONT_Y - 18)[0], point(-73, FRONT_Y - 18)[1]), "前", font=section_font, fill=(37, 49, 59))
    draw.text((point(-73, REAR_Y + 10)[0], point(-73, REAR_Y + 10)[1]), "后", font=section_font, fill=(37, 49, 59))
    draw.text(
        (point(-31, 3)[0], point(-31, 3)[1]),
        "PhoneCar v2 手机支架",
        font=small_font,
        fill=(48, 68, 76),
    )
    draw.text((point(-30, 22)[0], point(-30, 22)[1]), "前转向模块", font=small_font, fill=(0, 100, 100))
    draw.text((point(-30, -122)[0], point(-30, -122)[1]), "后驱齿轮模块", font=small_font, fill=(0, 100, 100))

    draw.line([(1008, 142), (1008, 1120)], fill=(214, 214, 208), width=2)
    draw.text((1050, 156), "校核结果", font=section_font, fill=(29, 39, 48))
    checks = [
        ("转向非预期干涉", "0 mm³", (0, 128, 128)),
        ("仿真角度", "-35° … +35° / 71 帧", (33, 44, 54)),
        ("顶板垂直净空", "轮顶至顶板 4.0 mm", (33, 44, 54)),
        ("轮径", "Ø56 mm", (33, 44, 54)),
        ("最小侧向投影余量", "6.49 mm", (33, 44, 54)),
        ("最小前后投影余量", "2.49 mm", (33, 44, 54)),
        ("齿轮啮合周期", "完整 30° / 2:1", (33, 44, 54)),
        ("手机支架底座", "84.8 × 39.0 mm 完整落在顶板", (0, 128, 128)),
    ]
    y = 218
    for label, value, color in checks:
        draw.text((1052, y), label, font=body_font, fill=(78, 87, 95))
        draw.text((1700, y), value, font=body_font, fill=color, anchor="ra")
        y += 50

    draw.text((1050, 630), "打印设计约束", font=section_font, fill=(29, 39, 48))
    notes = [
        "结构壁厚 ≥ 2.0 mm，主要承力件 ≥ 3.0 mm",
        "齿轮端面宽 7 mm，模数 1.0，设计侧隙约 0.2 mm",
        "8 mm 轴套配合 0.30 mm，转向柱配合 0.40 mm",
        "所有承力连接为打印销或实体定位结构，无金属紧固件",
        "全部小销为方孔扁 T 销，平躺打印；手机支架为原 PhoneCar v2",
        "顶板翻面打印，裙边和加强筋朝上，无需支撑",
    ]
    y = 690
    for note in notes:
        draw.text((1052, y), "•", font=body_font, fill=(235, 126, 34))
        draw.text((1074, y), note, font=small_font, fill=(65, 76, 85))
        y += 43

    draw.text((1050, 960), "图例", font=section_font, fill=(29, 39, 48))
    draw.rounded_rectangle([1052, 1014, 1090, 1040], radius=4, fill=(33, 36, 40, 255))
    draw.text((1102, 1014), "0° 轮位", font=small_font, fill=(65, 76, 85))
    draw.rounded_rectangle([1052, 1060, 1090, 1086], radius=4, fill=(225, 116, 42, 40), outline=(225, 116, 42, 235), width=2)
    draw.text((1102, 1060), "±35° 轮位投影", font=small_font, fill=(65, 76, 85))
    draw.rounded_rectangle([1052, 1106, 1090, 1132], radius=4, fill=(0, 128, 128, 70), outline=(0, 110, 110, 210), width=2)
    draw.text((1102, 1106), "下层模块近似轮廓", font=small_font, fill=(65, 76, 85))

    draw.text(
        (46, 1188),
        "注意：本图为 CAD 名义尺寸。实际首件请先打印 22_fit_gauge，并按打印机收缩结果选择配合。",
        font=small_font,
        fill=(110, 110, 104),
    )
    OUT.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(OUT, quality=95)
    print(OUT)


if __name__ == "__main__":
    main()
