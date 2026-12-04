from __future__ import annotations

import json
import math
import shutil
from pathlib import Path

from build123d import (
    Align,
    Axis,
    Box,
    chamfer,
    Cone,
    Cylinder,
    Plane,
    Polygon,
    Pos,
    Rot,
    export_step,
    export_stl,
    extrude,
    fillet,
    mirror,
)


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2"
ASSET_DIR = ROOT / "design" / "assets"
PHONE_HOLDER_ASSET = ASSET_DIR / "phonecar_v2_phone_holder.stl"
STEP_DIR = OUT / "step"
STL_DIR = OUT / "stl"
PREVIEW_DIR = OUT / "preview"
PRINT_STL_DIR = OUT / "stl_print"
for directory in (STEP_DIR, STL_DIR, PREVIEW_DIR, PRINT_STL_DIR):
    directory.mkdir(parents=True, exist_ok=True)


WHEEL_R = 28.0
TIRE_W = 18.0
RIM_R = 23.7
RIM_W = 16.0
WHEEL_HUB_D = 14.0
WHEEL_HUB_L = 10.0
TRACK_HALF = 56.0
WHEELBASE = 160.0
FRONT_Y = 60.0
REAR_Y = -100.0
AXLE_Z = 28.0

DECK_BOTTOM = 60.0
DECK_TOP = 64.0
DECK_HALF_X = 84.0
DECK_Y0 = -140.0
DECK_Y1 = 100.0

PHONE_DOCK_W = 84.8
PHONE_DOCK_D = 39.0
PHONE_DOCK_H = 38.8
PHONE_DOCK_YC = -5.0
PHONE_DOCK_BASE_H = 6.8
PHONE_DOCK_BASE_Z = DECK_TOP
PHONE_DOCK_BASE_TOP = PHONE_DOCK_BASE_Z + PHONE_DOCK_BASE_H
PHONE_SLOT_WIDTH = 76.8
PHONE_SLOT_THICKNESS = 9.6
PHONE_BARE_THICKNESS = 8.8
PHONE_WIDTH = 76.0
PHONE_HEIGHT = 158.0
PHONE_POST_Y = (PHONE_DOCK_YC - 13.8, PHONE_DOCK_YC + 13.8)
PHONE_POST_HOLE_W = 10.65
PHONE_POST_HOLE_D = 4.80
PHONE_POST_W = 10.10
PHONE_POST_D = 4.25
PHONE_POST_BOTTOM_Z = DECK_TOP - 10.5
PHONE_POST_LOCK_Z = PHONE_POST_BOTTOM_Z + 4.8

TT_LENGTH = 64.4
TT_GEARBOX_LENGTH = 48.4
TT_GEARBOX_WIDTH = 19.8
TT_GEARBOX_HEIGHT = 18.8
TT_MOTOR_D = 22.4
TT_SHAFT_D = 5.4
TT_SHAFT_FLAT_HALF = 1.75
TT_SHAFT_LENGTH = 9.5
TT_SHAFT_TO_FRONT = 11.2
TT_SHAFT_Z = AXLE_Z - 9.4
TT_OUTPUT_Y = -34.0
TT_BASE_Z = AXLE_Z - 9.4

SERVO_BASE_Z = 12.0
SERVO_OUTPUT_Y = 60.0
SERVO_OUTPUT_X = 0.0
SERVO_MODEL_Y_OFFSET = SERVO_OUTPUT_Y - 16.6
SERVO_BODY_X = 11.8
SERVO_BODY_Y = 22.5
SERVO_BODY_H = 22.7
SERVO_EAR_SPAN = 32.4
SERVO_EAR_BOTTOM_Z = SERVO_BASE_Z + 15.9
SERVO_EAR_TOP_Z = SERVO_BASE_Z + 18.4
SERVO_BODY_TOP_Z = SERVO_BASE_Z + SERVO_BODY_H
SERVO_SPLINE_TOP_Z = SERVO_BASE_Z + 26.9

KINGPIN_X = 40.0
KINGPIN_Y = FRONT_Y
STEER_ARM_LEN = 16.0
STEER_PIN_Y = KINGPIN_Y - STEER_ARM_LEN
STEER_ARM_Z0 = 36.8
STEER_ARM_Z1 = 39.7
TIEBAR_Z0 = 40.0
TIEBAR_Z1 = 43.0

GEAR_MODULE = 1.0
GEAR_WIDTH = 7.0
GEAR_X0 = 29.2
GEAR_X1 = GEAR_X0 + GEAR_WIDTH
MOTOR_PINION_TEETH = 12
IDLER_TEETH = 24
AXLE_GEAR_TEETH = 24
AXLE_GEAR_PHASE = 97.5
IDLER1_Y = TT_OUTPUT_Y - 18.0
IDLER2_Y = IDLER1_Y - 24.0
AXLE_GEAR_Y = REAR_Y

DECK_SOCKETS = (
    (-24.0, 33.0),
    (24.0, 33.0),
    (-24.0, 78.0),
    (24.0, 78.0),
    (-24.0, -20.0),
    (24.0, -20.0),
    (-24.0, -121.0),
    (24.0, -121.0),
)
DECK_LOCK_SOCKETS = (
    (-24.0, 78.0),
    (24.0, 78.0),
    (-24.0, -121.0),
    (24.0, -121.0),
)
FRONT_DECK_SOCKETS = DECK_SOCKETS[:4]
REAR_DECK_SOCKETS = DECK_SOCKETS[4:]


def box(x0, x1, y0, y1, z0, z1):
    x0, x1 = sorted((x0, x1))
    y0, y1 = sorted((y0, y1))
    z0, z1 = sorted((z0, z1))
    return Pos(x0, y0, z0) * Box(
        x1 - x0,
        y1 - y0,
        z1 - z0,
        align=(Align.MIN, Align.MIN, Align.MIN),
    )


def rounded_box(x0, x1, y0, y1, z0, z1, radius):
    x0, x1 = sorted((x0, x1))
    y0, y1 = sorted((y0, y1))
    z0, z1 = sorted((z0, z1))
    part = box(x0, x1, y0, y1, z0, z1)
    edges = part.edges().filter_by(Axis.Z)
    if edges and radius > 0:
        radius = min(radius, 0.45 * (x1 - x0), 0.45 * (y1 - y0))
        part = fillet(edges, radius=radius)
    return part


def cyl_z(x, y, z0, z1, radius):
    return Pos(x, y, z0) * Cylinder(
        radius, z1 - z0, align=(Align.CENTER, Align.CENTER, Align.MIN)
    )


def cyl_x(x0, x1, y, z, radius):
    x0, x1 = sorted((x0, x1))
    return Pos(x0, y, z) * Rot(0, 90, 0) * Cylinder(
        radius, x1 - x0, align=(Align.CENTER, Align.CENTER, Align.MIN)
    )


def cyl_y(x, y0, y1, z, radius):
    y0, y1 = sorted((y0, y1))
    return Pos(x, y0, z) * Rot(-90, 0, 0) * Cylinder(
        radius, y1 - y0, align=(Align.CENTER, Align.CENTER, Align.MIN)
    )


def hex_prism_z(across_flats, z0, z1):
    radius = across_flats / math.sqrt(3)
    points = [
        (
            radius * math.cos(math.radians(30 + 60 * index)),
            radius * math.sin(math.radians(30 + 60 * index)),
        )
        for index in range(6)
    ]
    with_options = Polygon(*points)
    face = Plane.XY.offset(z0) * with_options
    return extrude(face, amount=z1 - z0)


def hex_prism_x(across_flats, x0, x1, y=0.0, z=0.0, phase_deg=0.0):
    radius = across_flats / math.sqrt(3)
    points = [
        (
            radius * math.cos(math.radians(30 + 60 * index + phase_deg)),
            radius * math.sin(math.radians(30 + 60 * index + phase_deg)),
        )
        for index in range(6)
    ]
    face = Plane.XY * Polygon(*points)
    solid = extrude(face, amount=x1 - x0)
    return Pos(x0, y, z) * Rot(0, 90, 0) * solid


def rounded_slot_xy(x0, x1, y0, y1, z0, z1, axis="y"):
    if axis == "y":
        radius = (x1 - x0) / 2
        body = box(x0, x1, y0 + radius, y1 - radius, z0, z1)
        body = body + cyl_z((x0 + x1) / 2, y0 + radius, z0, z1, radius)
        body = body + cyl_z((x0 + x1) / 2, y1 - radius, z0, z1, radius)
    else:
        radius = (y1 - y0) / 2
        body = box(x0 + radius, x1 - radius, y0, y1, z0, z1)
        body = body + cyl_z(x0 + radius, (y0 + y1) / 2, z0, z1, radius)
        body = body + cyl_z(x1 - radius, (y0 + y1) / 2, z0, z1, radius)
    return body


def prism_yz(points, x0, x1):
    face = Plane.YZ.offset(x0) * Polygon(*points, align=None)
    return extrude(face, amount=x1 - x0)


def involute_inv(angle):
    return math.tan(angle) - angle


def gear_profile_points(teeth, module, pressure_angle_deg=20.0, backlash=0.20):
    pressure_angle = math.radians(pressure_angle_deg)
    pitch_radius = module * teeth / 2
    base_radius = pitch_radius * math.cos(pressure_angle)
    addendum_radius = pitch_radius + module
    dedendum_radius = pitch_radius - 1.25 * module
    backlash_angle = backlash / (2 * pitch_radius)
    half_pitch_angle = math.pi / (2 * teeth)
    pitch_inv = involute_inv(pressure_angle)

    def half_tooth_angle(radius):
        if radius <= base_radius:
            return half_pitch_angle + pitch_inv - backlash_angle
        alpha = math.acos(base_radius / radius)
        return half_pitch_angle + pitch_inv - involute_inv(alpha) - backlash_angle

    pitch_angle = 2 * math.pi / teeth
    points = []
    flank_samples = 22
    tip_samples = 7
    root_samples = 5
    for tooth in range(teeth):
        center = tooth * pitch_angle
        root_half = half_tooth_angle(base_radius)
        points.append(
            (
                dedendum_radius * math.cos(center - root_half),
                dedendum_radius * math.sin(center - root_half),
            )
        )
        for index in range(flank_samples + 1):
            radius = base_radius + (addendum_radius - base_radius) * index / flank_samples
            angle = center - half_tooth_angle(radius)
            points.append((radius * math.cos(angle), radius * math.sin(angle)))
        tip_half = half_tooth_angle(addendum_radius)
        for index in range(1, tip_samples):
            angle = center - tip_half + 2 * tip_half * index / tip_samples
            points.append(
                (addendum_radius * math.cos(angle), addendum_radius * math.sin(angle))
            )
        for index in range(flank_samples + 1):
            radius = addendum_radius - (addendum_radius - base_radius) * index / flank_samples
            angle = center + half_tooth_angle(radius)
            points.append((radius * math.cos(angle), radius * math.sin(angle)))
        points.append(
            (
                dedendum_radius * math.cos(center + root_half),
                dedendum_radius * math.sin(center + root_half),
            )
        )
        next_root_right = (tooth + 1) * pitch_angle - half_tooth_angle(base_radius)
        root_left = center + root_half
        for index in range(1, root_samples):
            angle = root_left + (next_root_right - root_left) * index / root_samples
            points.append(
                (dedendum_radius * math.cos(angle), dedendum_radius * math.sin(angle))
            )
    return points, pitch_radius, addendum_radius, dedendum_radius


def make_spur_gear(teeth, width, bore_kind="round", bore_size=4.2, lightening=False):
    points, _, _, _ = gear_profile_points(teeth, GEAR_MODULE)
    with_builder = None
    face = Plane.XY * Polygon(*points)
    part = extrude(face, amount=width)
    if bore_kind == "round":
        part = part - cyl_z(0, 0, -0.2, width + 0.2, bore_size / 2)
    elif bore_kind == "hex":
        part = part - hex_prism_z(bore_size, -0.2, width + 0.2)
    if lightening and teeth >= 20:
        hole_radius = 2.0
        ring_radius = (bore_size / 2 + teeth * GEAR_MODULE / 2) / 2
        for index in range(5):
            angle = math.radians(index * 72 + 36)
            x = ring_radius * math.cos(angle)
            y = ring_radius * math.sin(angle)
            part = part - cyl_z(x, y, -0.2, width + 0.2, hole_radius)
    return part


def make_pinion():
    gear = make_spur_gear(MOTOR_PINION_TEETH, GEAR_WIDTH, "hex", 5.2)
    return gear


def make_idler_gear():
    gear = make_spur_gear(IDLER_TEETH, GEAR_WIDTH, "round", 4.45, lightening=True)
    hub = cyl_z(0, 0, 0.8, GEAR_WIDTH - 0.8, 4.6)
    hub = hub - cyl_z(0, 0, 0.5, GEAR_WIDTH - 0.5, 2.23)
    return gear + hub


def make_axle_gear():
    points, _, _, _ = gear_profile_points(AXLE_GEAR_TEETH, GEAR_MODULE)
    gear = extrude(Plane.XY * Polygon(*points), amount=GEAR_WIDTH)
    hole = make_d_hole_z(4.2, 3.85, -0.2, GEAR_WIDTH + 0.2)
    hole = Rot(0, 0, -AXLE_GEAR_PHASE) * hole
    gear = gear - hole
    return gear


def make_wheel_rim():
    outer = cyl_z(0, 0, 0, RIM_W, RIM_R)
    outer = outer - cyl_z(0, 0, -0.2, 13.0, 20.2)
    part = outer - cyl_z(0, 0, -0.2, RIM_W + 0.2, WHEEL_HUB_D / 2 + 0.25)
    hub = cyl_z(0, 0, 3.0, 13.0, 10.5)
    hub = hub - cyl_z(0, 0, 2.8, 13.2, WHEEL_HUB_D / 2 + 0.25)
    part = part + hub
    outboard_flange = cyl_z(0, 0, RIM_W - 1.5, RIM_W, RIM_R + 0.45)
    outboard_flange = outboard_flange - cyl_z(0, 0, RIM_W - 1.6, RIM_W + 0.1, 20.0)
    part = part + outboard_flange
    inboard_flange = Pos(0, 0, 0.0) * Cone(
        RIM_R,
        RIM_R + 0.45,
        1.5,
        align=(Align.CENTER, Align.CENTER, Align.MIN),
    )
    inboard_flange = inboard_flange - cyl_z(0, 0, -0.1, 1.6, 20.0)
    part = part + inboard_flange
    for angle in (0, 120, 240):
        hole_x = 13.8 * math.cos(math.radians(angle))
        hole_y = 13.8 * math.sin(math.radians(angle))
        part = part - cyl_z(hole_x, hole_y, 12.8, 16.2, 3.8)
        key_slot = box(6.8, 7.95, -1.25, 1.25, -0.2, RIM_W + 0.2)
        key_slot = Rot(0, 0, angle) * key_slot
        part = part - key_slot
    return part


def make_tire():
    outer = cyl_z(0, 0, 0, TIRE_W, WHEEL_R)
    inner = cyl_z(0, 0, -0.2, TIRE_W + 0.2, 24.0)
    part = outer - inner
    return part


def make_wheel_hub():
    part = cyl_z(0, 0, 0, WHEEL_HUB_L, WHEEL_HUB_D / 2)
    shoulder = cyl_z(0, 0, 0, 1.6, 7.05)
    part = part + shoulder
    bore = cyl_z(0, 0, -0.2, WHEEL_HUB_L + 0.2, 4.18)
    bore = bore - box(4.18, 5.0, -5.0, 5.0, -0.3, WHEEL_HUB_L + 0.3)
    bore = bore - box(-5.0, -4.18, -5.0, 5.0, -0.3, WHEEL_HUB_L + 0.3)
    bore = bore - box(-5.0, 5.0, 4.18, 5.0, -0.3, WHEEL_HUB_L + 0.3)
    bore = bore - box(-5.0, 5.0, -5.0, -4.18, -0.3, WHEEL_HUB_L + 0.3)
    part = part - bore
    for angle in (0, 120, 240):
        key = box(6.9, 7.75, -0.9, 0.9, 0.8, WHEEL_HUB_L - 0.8)
        key = Rot(0, 0, angle) * key
        part = part + key
    return part


def make_d_shaft_x(x0, x1, y, z, radius=4.0, flat_half=3.7):
    shaft = cyl_x(x0, x1, y, z, radius)
    shaft = shaft - box(x0 - 0.2, x1 + 0.2, y - 5.0, y + 5.0, z + flat_half, z + 5.0)
    shaft = shaft - box(x0 - 0.2, x1 + 0.2, y - 5.0, y + 5.0, z - 5.0, z - flat_half)
    return shaft


def make_d_hole_z(radius, flat_half, z0, z1):
    hole = cyl_z(0, 0, z0, z1, radius)
    hole = hole - box(flat_half, radius + 1.0, -radius - 1.0, radius + 1.0, z0 - 0.1, z1 + 0.1)
    hole = hole - box(-radius - 1.0, -flat_half, -radius - 1.0, radius + 1.0, z0 - 0.1, z1 + 0.1)
    return hole


def make_front_steer_module():
    plate = rounded_box(-31.0, 31.0, 28.0, 88.0, 13.0, 17.0, 4.0)
    plate = plate + rounded_box(-45.0, 45.0, 46.0, 74.0, 13.0, 17.0, 3.5)
    plate = plate - rounded_slot_xy(-6.6, 6.6, 41.5, 68.5, 12.7, 17.3, "y")
    plate = plate - rounded_slot_xy(-23.0, 23.0, 47.0, 71.0, 12.7, 17.3, "x")

    for side in (-1, 1):
        x = side * KINGPIN_X
        plate = plate + cyl_z(x, KINGPIN_Y, 15.5, 19.7, 6.5)
        plate = plate + cyl_z(x, KINGPIN_Y, 17.0, 40.0, 3.15)
        plate = plate - cyl_z(x, KINGPIN_Y, 34.8, 41.0, 1.65)
        plate = plate + box(
            x - 3.5,
            x + 3.5,
            KINGPIN_Y - 3.5,
            KINGPIN_Y + 3.5,
            13.0,
            19.5,
        )

    for x in (-1, 1):
        plate = plate + box(
            x * 6.0, x * 11.2, 38.5, 43.5, 17.0, SERVO_EAR_BOTTOM_Z
        )
        plate = plate + box(
            x * 6.0, x * 11.2, 66.5, 72.0, 17.0, SERVO_EAR_BOTTOM_Z
        )
    plate = plate + box(-9.5, 9.5, 38.7, 43.3, SERVO_EAR_BOTTOM_Z - 2.0, SERVO_EAR_BOTTOM_Z)
    plate = plate + box(-9.5, 9.5, 66.8, 72.0, SERVO_EAR_BOTTOM_Z - 2.0, SERVO_EAR_BOTTOM_Z)
    for x in (-1, 1):
        for pin_y in (41.0, 69.25):
            plate = plate - box(
                x * 8.6 - 1.6,
                x * 8.6 + 1.6,
                pin_y - 1.6,
                pin_y + 1.6,
                20.0,
                SERVO_EAR_BOTTOM_Z + 0.2,
            )

    for side in (-1, 1):
        for y in (33.0, 78.0):
            x = side * 24.0
            pylon = rounded_box(
                x - 4.0,
                x + 4.0,
                y - 4.0,
                y + 4.0,
                17.0,
                DECK_BOTTOM - 8.0,
                1.5,
            )
            plate = plate + pylon
            plate = plate + cyl_z(x, y, DECK_BOTTOM - 8.0, DECK_BOTTOM, 3.0)
            if (x, y) in DECK_LOCK_SOCKETS:
                plate = plate - box(
                    x - 1.6,
                    x + 1.6,
                    y - 1.6,
                    y + 1.6,
                    DECK_BOTTOM - 9.0,
                    DECK_BOTTOM + 0.2,
                )

    plate = plate + rounded_box(-16.0, 16.0, 84.0, 88.0, 13.0, 17.0, 1.0)
    plate = plate - rounded_slot_xy(-10.0, 10.0, 84.2, 88.2, 12.8, 17.2, "x")
    plate = plate - box(-6.8, 6.8, 42.0, 67.0, 12.5, 17.5)

    return plate


def make_servo_retainer():
    frame_z0 = SERVO_EAR_TOP_Z + 0.2
    frame_z1 = SERVO_EAR_TOP_Z + 2.6
    outer = rounded_box(-11.5, 11.5, 36.0, 74.0, frame_z0, frame_z1, 1.2)
    inner = rounded_box(-6.3, 6.3, 41.0, 69.0, frame_z0 - 0.1, frame_z1 + 0.1, 0.8)
    part = outer

    # Four thick bosses sit directly on the front-module ear supports.
    # Rigid printed pins lock the retainer down; no snap or flex is required.
    for side in (-1, 1):
        for y0, y1, pin_y in (
            (38.5, 43.5, 41.0),
            (66.5, 72.0, 69.25),
        ):
            part = part + box(
                side * 6.0,
                side * 11.2,
                y0,
                y1,
                SERVO_EAR_BOTTOM_Z,
                frame_z1,
            )
            part = part - box(
                side * 8.6 - 1.6,
                side * 8.6 + 1.6,
                pin_y - 1.6,
                pin_y + 1.6,
                27.7,
                frame_z1 + 0.2,
            )
    for side in (-1, 1):
        part = part + cyl_z(
            side * 10.176,
            53.642,
            frame_z0 - 0.2,
            34.5,
            3.0,
        )
        part = part + cyl_z(
            side * 10.176,
            53.642,
            32.8,
            39.9,
            2.0,
        )
    part = part - inner
    return part


def make_knuckle_right():
    barrel = cyl_z(KINGPIN_X, KINGPIN_Y, 20.0, 39.8, 6.5)
    barrel = barrel - cyl_z(KINGPIN_X, KINGPIN_Y, 19.8, 40.0, 3.35)
    flange = cyl_z(KINGPIN_X, KINGPIN_Y, 19.8, 22.3, 8.6)
    flange = flange - cyl_z(KINGPIN_X, KINGPIN_Y, 19.6, 22.5, 3.35)
    arm = rounded_box(
        KINGPIN_X - 3.5,
        KINGPIN_X + 3.5,
        STEER_PIN_Y,
        KINGPIN_Y,
        STEER_ARM_Z0,
        STEER_ARM_Z1,
        1.8,
    )
    boss = cyl_z(KINGPIN_X, STEER_PIN_Y, STEER_ARM_Z0 - 0.4, STEER_ARM_Z1 + 0.2, 5.4)
    part = barrel + flange + arm + boss

    axle = make_d_shaft_x(45.0, 63.2, KINGPIN_Y, AXLE_Z)
    axle_root = Pos(45.0, KINGPIN_Y, AXLE_Z) * Rot(0, 90, 0) * Cone(
        7.2,
        4.0,
        2.0,
        align=(Align.CENTER, Align.CENTER, Align.MIN),
    )
    part = part + axle_root + axle
    part = part - box(
        55.0,
        63.4,
        KINGPIN_Y - 1.6,
        KINGPIN_Y + 1.6,
        AXLE_Z - 1.6,
        AXLE_Z + 1.6,
    )
    part = part + cyl_z(KINGPIN_X, STEER_PIN_Y, STEER_ARM_Z1 - 0.2, TIEBAR_Z1, 2.7)
    part = part - box(
        KINGPIN_X - 1.3,
        KINGPIN_X + 1.3,
        STEER_PIN_Y - 1.3,
        STEER_PIN_Y + 1.3,
        37.4,
        TIEBAR_Z1 + 0.1,
    )
    part = part - cyl_z(KINGPIN_X, KINGPIN_Y, 19.6, 40.2, 3.37)
    return part


def make_knuckle_left():
    return mirror(make_knuckle_right(), about=Plane.YZ)


def make_kingpin_cap():
    flange = cyl_z(0, 0, 0, 2.2, 6.0)
    shaft = Pos(0, 0, -5.0) * Cone(
        1.18,
        1.43,
        5.0,
        align=(Align.CENTER, Align.CENTER, Align.MIN),
    )
    return flange + shaft


def make_servo_horn():
    hub = cyl_z(0, SERVO_OUTPUT_Y, SERVO_BODY_TOP_Z + 0.2, SERVO_SPLINE_TOP_Z + 0.5, 4.8)
    hub = hub - cyl_z(0, SERVO_OUTPUT_Y, SERVO_BODY_TOP_Z, SERVO_SPLINE_TOP_Z + 0.8, 2.55)
    arm = rounded_box(
        -2.8,
        2.8,
        SERVO_OUTPUT_Y - STEER_ARM_LEN - 3.6,
        SERVO_OUTPUT_Y + 2.8,
        STEER_ARM_Z0,
        STEER_ARM_Z1,
        1.3,
    )
    ring = cyl_z(0, STEER_PIN_Y, STEER_ARM_Z0, STEER_ARM_Z1 + 0.2, 4.2)
    part = hub + arm + ring
    part = part - cyl_z(0, SERVO_OUTPUT_Y, STEER_ARM_Z0 - 0.2, STEER_ARM_Z1 + 0.4, 2.55)
    for angle in (45, 135, 225, 315):
        cutter = box(4.0, 6.1, -0.45, 0.45, SERVO_BODY_TOP_Z + 0.2, SERVO_SPLINE_TOP_Z + 0.5)
        cutter = Pos(0, SERVO_OUTPUT_Y, 0) * Rot(0, 0, angle) * cutter
        part = part - cutter
    part = part + cyl_z(0, STEER_PIN_Y, STEER_ARM_Z1 - 0.2, TIEBAR_Z1, 2.7)
    part = part - box(
        -1.3,
        1.3,
        STEER_PIN_Y - 1.3,
        STEER_PIN_Y + 1.3,
        37.4,
        TIEBAR_Z1 + 0.1,
    )
    return part


def make_steering_tiebar():
    outer = rounded_box(
        -KINGPIN_X - 4.6,
        KINGPIN_X + 4.6,
        STEER_PIN_Y - 3.8,
        STEER_PIN_Y + 3.8,
        TIEBAR_Z0,
        TIEBAR_Z1,
        1.4,
    )
    part = outer
    for pin_x in (-KINGPIN_X, KINGPIN_X):
        part = part - cyl_z(pin_x, STEER_PIN_Y, TIEBAR_Z0 - 0.2, TIEBAR_Z1 + 0.2, 2.9)
    part = part - cyl_z(0, STEER_PIN_Y, TIEBAR_Z0 - 0.2, TIEBAR_Z1 + 0.2, 2.9)
    part = part - rounded_slot_xy(-1.05, 1.05, STEER_PIN_Y + 1.4, STEER_PIN_Y + 7.5, TIEBAR_Z0 - 0.2, TIEBAR_Z1 + 0.2, "y")
    for x in (-32.0, 32.0):
        part = part - rounded_slot_xy(
            x - 4.5,
            x + 4.5,
            STEER_PIN_Y - 1.3,
            STEER_PIN_Y + 1.3,
            TIEBAR_Z0 - 0.2,
            TIEBAR_Z1 + 0.2,
            "x",
        )
    return part


def make_motor_coupler():
    socket = cyl_x(10.2, 20.6, TT_OUTPUT_Y, AXLE_Z, 5.7)
    double_d_bore = cyl_x(10.0, 20.8, TT_OUTPUT_Y, AXLE_Z, 2.8)
    double_d_bore = double_d_bore - box(
        9.8,
        21.0,
        TT_OUTPUT_Y - 5.0,
        TT_OUTPUT_Y + 5.0,
        AXLE_Z + 1.85,
        AXLE_Z + 6.0,
    )
    double_d_bore = double_d_bore - box(
        9.8,
        21.0,
        TT_OUTPUT_Y - 5.0,
        TT_OUTPUT_Y + 5.0,
        AXLE_Z - 6.0,
        AXLE_Z - 1.85,
    )
    socket = socket - double_d_bore
    transition = Pos(20.5, TT_OUTPUT_Y, AXLE_Z) * Rot(0, 90, 0) * Cone(
        5.7,
        4.4,
        7.6,
        align=(Align.CENTER, Align.CENTER, Align.MIN),
    )
    pinion_shoulder = cyl_x(27.9, 29.2, TT_OUTPUT_Y, AXLE_Z, 4.4)
    hex_shaft = hex_prism_x(
        5.0, 28.8, 37.4, TT_OUTPUT_Y, AXLE_Z, phase_deg=-90.0
    )
    part = socket + transition + pinion_shoulder + hex_shaft
    part = part - box(
        33.7,
        37.7,
        TT_OUTPUT_Y - 1.2,
        TT_OUTPUT_Y + 1.2,
        AXLE_Z - 1.2,
        AXLE_Z + 1.2,
    )
    return part


def make_rear_axle():
    part = cyl_x(-63.2, 63.2, REAR_Y, AXLE_Z, 4.0)
    for x0, x1 in (
        (-63.2, -47.0),
        (GEAR_X0 - 0.4, GEAR_X1 + 0.6),
        (47.0, 63.2),
    ):
        part = part - box(
            x0 - 0.2,
            x1 + 0.2,
            REAR_Y - 5.0,
            REAR_Y + 5.0,
            AXLE_Z + 3.7,
            AXLE_Z + 6.0,
        )
        part = part - box(
            x0 - 0.2,
            x1 + 0.2,
            REAR_Y - 5.0,
            REAR_Y + 5.0,
            AXLE_Z - 6.0,
            AXLE_Z - 3.7,
        )
    for x0, x1 in ((-63.4, -55.0), (55.0, 63.4)):
        part = part - box(
            x0,
            x1,
            REAR_Y - 1.6,
            REAR_Y + 1.6,
            AXLE_Z - 1.6,
            AXLE_Z + 1.6,
        )
    return part


def make_rear_steer_none():
    return None


def make_rear_drive_module():
    base = rounded_box(-45.0, 45.0, -136.0, -16.0, 13.4, 18.6, 4.0)
    base = base - rounded_box(-12.0, 12.0, -89.0, -69.5, 13.1, 18.9, 3.0)
    base = base - box(GEAR_X0 - 0.2, GEAR_X1 + 0.3, -114.0, -23.0, 13.0, 19.0)
    for x in (-1, 1):
        base = base - rounded_box(x * 30.0 - 3.0, x * 30.0 + 3.0, -130.0, -124.0, 13.0, 19.0, 1.4)

    for side in (-1, 1):
        x = side * 24.0
        for y in (-20.0, -121.0):
            pylon = rounded_box(
                x - 4.0,
                x + 4.0,
                y - 4.0,
                y + 4.0,
                18.0,
                DECK_BOTTOM - 8.0,
                1.5,
            )
            base = base + pylon
            base = base + cyl_z(x, y, DECK_BOTTOM - 8.0, DECK_BOTTOM, 3.0)
            if (x, y) in DECK_LOCK_SOCKETS:
                base = base - box(
                    x - 1.6,
                    x + 1.6,
                    y - 1.6,
                    y + 1.6,
                    DECK_BOTTOM - 9.0,
                    DECK_BOTTOM + 0.2,
                )
    for y0, y1 in ((-125.0, -121.5),):
        fin = rounded_box(35.3, 41.3, y0, y1, 18.6, 36.0, 1.2)
        fin = fin - box(
            38.3 - 1.675,
            38.3 + 1.675,
            y0 - 0.5,
            y1 + 0.5,
            32.0 - 1.675,
            32.0 + 1.675,
        )
        base = base + fin
    base = base - box(37.15, 39.45, -119.5, -43.2, 17.0, 18.85)

    for side in (-1, 1):
        x = side * 43.0
        tower = rounded_box(x - 2.6, x + 2.6, REAR_Y - 5.0, REAR_Y + 5.0, 13.4, 35.0, 1.3)
        tower = tower - cyl_x(x - 4.7, x + 4.7, REAR_Y, AXLE_Z, 4.15)
        base = base + tower

    gear_plate = rounded_box(25.6, 28.8, -117.0, -24.0, 13.8, 44.0, 2.0)
    gear_plate = gear_plate - cyl_x(25.4, 29.0, IDLER1_Y, AXLE_Z, 2.1)
    gear_plate = gear_plate - cyl_x(25.4, 29.0, IDLER2_Y, AXLE_Z, 2.1)
    gear_plate = gear_plate - cyl_x(25.4, 29.0, TT_OUTPUT_Y, AXLE_Z, 5.05)
    gear_plate = gear_plate - cyl_x(25.4, 29.0, REAR_Y, AXLE_Z, 4.15)
    base = base + gear_plate

    for x in (-1, 1):
        base = base + box(x * 15.0, x * 17.0, -100.0, -93.0, 18.6, 23.0)
        base = base + box(x * 15.0, x * 17.0, -40.0, -33.0, 18.6, 22.0)
        for y in (-25.25, -85.0):
            base = base - cyl_z(x * 16.0, y, 13.0, 19.0, 2.15)

    return base


def make_motor_clip_front():
    top = rounded_box(-17.0, 17.0, -29.0, -21.5, 37.5, 40.4, 1.8)
    part = top
    for x in (-1, 1):
        part = part + rounded_box(x * 14.5, x * 17.5, -29.0, -21.5, 18.8, 38.0, 0.8)
        part = part + cyl_z(x * 16.0, -25.25, 12.8, 18.8, 1.95)
        part = part + cyl_z(x * 16.0, -25.25, 15.3, 16.3, 2.10)
    part = part - rounded_slot_xy(-12.0, 12.0, -26.5, -23.5, 37.2, 40.8, "x")
    return part


def make_motor_clip_rear():
    top = rounded_box(-19.5, 19.5, -89.0, -81.0, 39.3, 42.2, 1.8)
    part = top
    for x in (-1, 1):
        part = part + rounded_box(x * 14.5, x * 17.5, -89.0, -81.0, 18.8, 39.8, 0.8)
        part = part + cyl_z(x * 16.0, -85.0, 12.8, 18.8, 1.95)
        part = part + cyl_z(x * 16.0, -85.0, 15.3, 16.3, 2.10)
    part = part - rounded_slot_xy(-14.0, 14.0, -86.0, -83.0, 39.0, 42.6, "x")
    return part


def make_gearbox_cover():
    cover = rounded_box(36.8, 39.8, -119.0, -43.0, 18.7, 44.0, 2.0)
    cover = cover + box(37.25, 39.35, -119.0, -43.5, 17.1, 18.8)
    for y in (IDLER1_Y, IDLER2_Y):
        cover = cover - cyl_x(36.7, 39.9, y, AXLE_Z, 2.0)
    cover = cover - cyl_x(36.7, 39.9, REAR_Y, AXLE_Z, 4.15)

    for y0, y1 in ((-121.5, -119.0),):
        tab = rounded_box(36.8, 39.8, y0, y1, 28.0, 36.0, 0.8)
        tab = tab - box(
            36.7,
            39.9,
            y0 - 0.5,
            y1 + 0.5,
            32.0 - 1.675,
            32.0 + 1.675,
        )
        cover = cover + tab
    return cover


def make_t_pin(
    head_width,
    head_thickness,
    shaft_length,
    shaft_size,
    head_depth=None,
    lead_in=0.0,
):
    if head_depth is None:
        head_depth = shaft_size
    head = box(
        -head_width / 2,
        head_width / 2,
        -head_depth / 2,
        head_depth / 2,
        0.0,
        head_thickness,
    )
    shaft_top = head_thickness + shaft_length
    shaft = box(
        -shaft_size / 2,
        shaft_size / 2,
        -shaft_size / 2,
        shaft_size / 2,
        head_thickness - 0.4,
        shaft_top,
    )
    if lead_in > 0:
        tip_edges = [
            edge
            for edge in shaft.edges()
            if abs(edge.center().Z - shaft_top) < 0.01
        ]
        if len(tip_edges) != 4:
            raise RuntimeError("Expected four edges at the T-pin insertion tip")
        shaft = chamfer(tip_edges, length=lead_in)
    return head + shaft


def make_cover_pin():
    head = box(-3.0, 3.0, -2.0, 0.0, -1.4, 1.4)
    shaft = box(-1.275, 1.275, -0.4, 8.0, -1.275, 1.275)
    tip_edges = [
        edge for edge in shaft.edges() if abs(edge.center().Y - 8.0) < 0.01
    ]
    shaft = chamfer(tip_edges, length=0.5)
    return head + shaft


def make_lock_pin():
    return make_t_pin(7.0, 2.0, 10.4, 2.55, head_depth=2.9, lead_in=0.5)


def make_wheel_lock_pin():
    return make_t_pin(24.0, 2.2, 8.9, 2.55, head_depth=3.0, lead_in=0.5)


def make_steering_lock_pin():
    return make_t_pin(5.6, 1.9, 4.7, 2.0, head_depth=2.6, lead_in=0.45)


def make_phone_post():
    shaft_height = 17.3
    head_height = 2.8
    head = box(
        -9.0,
        9.0,
        -PHONE_POST_D / 2,
        PHONE_POST_D / 2,
        shaft_height,
        shaft_height + head_height,
    )
    shaft = box(
        -PHONE_POST_W / 2,
        PHONE_POST_W / 2,
        -PHONE_POST_D / 2,
        PHONE_POST_D / 2,
        0.0,
        shaft_height,
    )
    slot = box(-1.675, 1.675, -PHONE_POST_D / 2 - 0.2, PHONE_POST_D / 2 + 0.2, 3.2, 6.5)
    return head + shaft - slot


def make_phone_lock_pin():
    head = box(-3.4, 3.4, -2.0, 0.0, -1.4, 1.4)
    shaft = box(-1.275, 1.275, -0.4, 7.4, -1.275, 1.275)
    tip_edges = [
        edge for edge in shaft.edges() if abs(edge.center().Y - 7.4) < 0.01
    ]
    shaft = chamfer(tip_edges, length=0.5)
    return head + shaft


def make_gear_post():
    head = cyl_z(0, 0, 0, 2.0, 3.4)
    shaft = cyl_z(0, 0, 1.8, 15.0, 1.85)
    return head + shaft


def make_pinion_cap():
    head = cyl_z(0, 0, 0, 1.8, 4.0)
    shank = box(-1.15, 1.15, -1.15, 1.15, 1.6, 5.4)
    return head + shank


def make_axle_spacer():
    outer = cyl_z(0, 0, 0, 4.8, 5.4)
    bore = make_d_hole_z(4.2, 3.85, -0.2, 5.0)
    return outer - bore


def make_fit_gauge():
    plate = rounded_box(-34.0, 34.0, -25.0, 25.0, 0.0, 6.0, 4.0)
    rows = (
        (16.0, (8.0, 8.2, 8.4, 8.6)),
        (6.0, (6.0, 6.2, 6.4, 6.6)),
        (-4.0, (4.0, 4.2, 4.4, 4.6)),
    )
    for y, diameters in rows:
        for index, diameter in enumerate(diameters):
            x = -24.0 + index * 16.0
            plate = plate - cyl_z(x, y, -0.2, 6.2, diameter / 2)
    for index, size in enumerate((3.0, 3.1, 3.2, 3.3)):
        x = -24.0 + index * 16.0
        plate = plate - box(
            x - size / 2,
            x + size / 2,
            -14.0 - size / 2,
            -14.0 + size / 2,
            -0.2,
            6.2,
        )
    return plate


def make_top_deck():
    deck = rounded_box(-DECK_HALF_X, DECK_HALF_X, DECK_Y0, DECK_Y1, DECK_BOTTOM, DECK_TOP, 22.0)
    skirt = rounded_box(-DECK_HALF_X, DECK_HALF_X, DECK_Y0, DECK_Y1, 52.0, DECK_BOTTOM, 22.0)
    skirt = skirt - rounded_box(
        -DECK_HALF_X + 3.0,
        DECK_HALF_X - 3.0,
        DECK_Y0 + 3.0,
        DECK_Y1 - 3.0,
        51.7,
        DECK_BOTTOM + 0.2,
        19.0,
    )
    deck = deck + skirt
    for y in (-112.0, -28.0, 54.0):
        deck = deck + rounded_box(
            -DECK_HALF_X + 3.0,
            DECK_HALF_X - 3.0,
            y,
            y + 4.0,
            57.2,
            DECK_BOTTOM,
            1.4,
        )
    for x in (-50.0, 0.0, 50.0):
        deck = deck + rounded_box(
            x,
            x + 4.0,
            DECK_Y0 + 3.0,
            DECK_Y1 - 3.0,
            57.2,
            DECK_BOTTOM,
            1.4,
        )

    for x, y in DECK_SOCKETS:
        deck = deck + cyl_z(x, y, DECK_BOTTOM - 7.2, DECK_BOTTOM, 5.7)
        if (x, y) in DECK_LOCK_SOCKETS:
            deck = deck - cyl_z(x, y, DECK_BOTTOM - 7.5, DECK_BOTTOM + 0.2, 3.17)
            deck = deck - box(
                x - 1.6,
                x + 1.6,
                y - 1.6,
                y + 1.6,
                DECK_BOTTOM - 0.2,
                DECK_TOP - 2.0,
            )
            deck = deck - box(
                x - 3.6,
                x + 3.6,
                y - 1.6,
                y + 1.6,
                DECK_TOP - 2.0,
                DECK_TOP + 0.2,
            )
        else:
            deck = deck - cyl_z(x, y, DECK_BOTTOM - 7.5, DECK_TOP - 2.0, 3.17)

    for y in PHONE_POST_Y:
        deck = deck - box(
            -PHONE_POST_HOLE_W / 2,
            PHONE_POST_HOLE_W / 2,
            y - PHONE_POST_HOLE_D / 2,
            y + PHONE_POST_HOLE_D / 2,
            PHONE_POST_BOTTOM_Z - 0.2,
            DECK_TOP + 0.2,
        )
        deck = deck - box(
            -3.8,
            3.8,
            y - 10.0,
            y + 10.0,
            PHONE_POST_LOCK_Z - 1.7,
            PHONE_POST_LOCK_Z + 1.7,
        )

    top_edges = [edge for edge in deck.edges() if abs(edge.center().Z - DECK_TOP) < 0.01]
    deck = chamfer(top_edges, length=0.8)
    return deck


PARTS = {
    "01_front_steer_module": make_front_steer_module,
    "02_servo_retainer": make_servo_retainer,
    "03_servo_horn": make_servo_horn,
    "04_steering_tiebar": make_steering_tiebar,
    "05_knuckle_R": make_knuckle_right,
    "06_knuckle_L": make_knuckle_left,
    "07_kingpin_cap": make_kingpin_cap,
    "08_rear_drive_module": make_rear_drive_module,
    "09_motor_clip_front": make_motor_clip_front,
    "10_motor_clip_rear": make_motor_clip_rear,
    "11_gearbox_cover": make_gearbox_cover,
    "12_motor_coupler": make_motor_coupler,
    "13_pinion_12t": make_pinion,
    "14_idler_24t": make_idler_gear,
    "15_axle_gear_24t": make_axle_gear,
    "16_rear_axle": make_rear_axle,
    "17_wheel_hub": make_wheel_hub,
    "18_wheel_rim": make_wheel_rim,
    "19_tire_tpu": make_tire,
    "20_top_deck": make_top_deck,
    "21_gearbox_pin": make_cover_pin,
    "22_fit_gauge": make_fit_gauge,
    "24_phone_post": make_phone_post,
    "25_lock_pin": make_lock_pin,
    "26_wheel_lock_pin": make_wheel_lock_pin,
    "27_steering_lock_pin": make_steering_lock_pin,
    "28_phone_lock_pin": make_phone_lock_pin,
    "29_gear_post": make_gear_post,
    "30_pinion_cap": make_pinion_cap,
    "31_rear_axle_spacer": make_axle_spacer,
}


def make_tt_reference():
    front = TT_OUTPUT_Y + TT_SHAFT_TO_FRONT
    gearbox = rounded_box(
        -TT_GEARBOX_WIDTH / 2,
        TT_GEARBOX_WIDTH / 2,
        front - TT_GEARBOX_LENGTH,
        front,
        TT_BASE_Z,
        TT_BASE_Z + TT_GEARBOX_HEIGHT,
        2.2,
    )
    motor = cyl_y(
        0,
        front - TT_LENGTH,
        front - TT_GEARBOX_LENGTH + 0.2,
        AXLE_Z,
        TT_MOTOR_D / 2,
    )
    shaft = cyl_x(TT_GEARBOX_WIDTH / 2 - 0.2, TT_GEARBOX_WIDTH / 2 + TT_SHAFT_LENGTH, TT_OUTPUT_Y, AXLE_Z, TT_SHAFT_D / 2)
    shaft = shaft - box(
        TT_GEARBOX_WIDTH / 2 - 0.4,
        TT_GEARBOX_WIDTH / 2 + TT_SHAFT_LENGTH + 0.8,
        TT_OUTPUT_Y - 5.0,
        TT_OUTPUT_Y + 5.0,
        AXLE_Z + TT_SHAFT_FLAT_HALF,
        AXLE_Z + 4.0,
    )
    shaft = shaft - box(
        TT_GEARBOX_WIDTH / 2 - 0.4,
        TT_GEARBOX_WIDTH / 2 + TT_SHAFT_LENGTH + 0.8,
        TT_OUTPUT_Y - 5.0,
        TT_OUTPUT_Y + 5.0,
        AXLE_Z - 4.0,
        AXLE_Z - TT_SHAFT_FLAT_HALF,
    )
    return gearbox + motor + shaft


def make_sg90_reference():
    body = rounded_box(
        -SERVO_BODY_X / 2,
        SERVO_BODY_X / 2,
        SERVO_MODEL_Y_OFFSET,
        SERVO_MODEL_Y_OFFSET + SERVO_BODY_Y,
        SERVO_BASE_Z,
        SERVO_BODY_TOP_Z,
        1.2,
    )
    ear_front = rounded_box(
        -SERVO_BODY_X / 2,
        SERVO_BODY_X / 2,
        SERVO_MODEL_Y_OFFSET - 4.7,
        SERVO_MODEL_Y_OFFSET + 1.0,
        SERVO_EAR_BOTTOM_Z,
        SERVO_EAR_TOP_Z,
        0.6,
    )
    ear_rear = rounded_box(
        -SERVO_BODY_X / 2,
        SERVO_BODY_X / 2,
        SERVO_MODEL_Y_OFFSET + 21.5,
        SERVO_MODEL_Y_OFFSET + 27.7,
        SERVO_EAR_BOTTOM_Z,
        SERVO_EAR_TOP_Z,
        0.6,
    )
    boss = cyl_z(0, SERVO_OUTPUT_Y, SERVO_BODY_TOP_Z - 0.1, SERVO_SPLINE_TOP_Z, 2.4)
    return body + ear_front + ear_rear + boss


def export_all():
    for stale in (
        STEP_DIR / "23_phone_dock.step",
        STEP_DIR / "24_phone_pad_tpu.step",
        STL_DIR / "23_phone_dock.stl",
        STL_DIR / "24_phone_pad_tpu.stl",
    ):
        stale.unlink(missing_ok=True)

    report = {}
    for name, builder in PARTS.items():
        part = builder()
        report[name] = {
            "valid": bool(part.is_valid),
            "volume_mm3": round(float(part.volume), 2),
            "bbox": [
                round(part.bounding_box().min.X, 3),
                round(part.bounding_box().min.Y, 3),
                round(part.bounding_box().min.Z, 3),
                round(part.bounding_box().max.X, 3),
                round(part.bounding_box().max.Y, 3),
                round(part.bounding_box().max.Z, 3),
            ],
        }
        export_step(part, STEP_DIR / f"{name}.step")
        export_stl(part, STL_DIR / f"{name}.stl", tolerance=0.07, angular_tolerance=0.16)
    shutil.copy2(PHONE_HOLDER_ASSET, STL_DIR / "23_phone_holder.stl")
    tt = make_tt_reference()
    servo = make_sg90_reference()
    export_step(tt, STEP_DIR / "90_reference_bambu_tt.step")
    export_step(servo, STEP_DIR / "91_reference_sg90.step")
    export_stl(tt, STL_DIR / "90_reference_bambu_tt.stl", tolerance=0.08, angular_tolerance=0.18)
    export_stl(servo, STL_DIR / "91_reference_sg90.stl", tolerance=0.08, angular_tolerance=0.18)
    report_text = json.dumps(report, indent=2, ensure_ascii=False)
    (OUT / "build_report.json").write_text(report_text, encoding="utf-8")
    (OUT / "build_report.json.txt").write_text(report_text, encoding="utf-8")
    print(report_text)


if __name__ == "__main__":
    export_all()
