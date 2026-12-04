# Printed parts

## Module folders

- `print_modules/01_front_axle/`: 25 files, front steering, two front wheels, steering-bar pins and front lock pins.
- `print_modules/02_rear_axle/`: 26 files, rear drive, two rear wheels, cover, posts, cap and axle spacers.
- `print_modules/03_other/`: 7 files, top deck, fit gauge, original phone holder, two posts and two phone T-pins.

The three folders contain all 58 print files exactly once. Detailed per-file entries are in `print_modules/module_manifest.json`.

| File | Qty | Recommended material | Notes |
| --- | ---: | --- | --- |
| `01_front_steer_module_print.stl` | 1 | PETG / PLA Tough | Flat base down |
| `02_servo_retainer_print.stl` | 1 | PETG | Flat frame on bed; 4 square T-pin bosses |
| `03_servo_horn_print.stl` | 1 | PETG | Continuous 1.45 mm socket wall; shallow outer relief notches |
| `04_steering_tiebar_print.stl` | 1 | PETG | Flat |
| `05_knuckle_R_print.stl` | 1 | PETG | Upright; optional local support under axle |
| `06_knuckle_L_print.stl` | 1 | PETG | Upright; optional local support under axle |
| `07_kingpin_cap_x1_print.stl` | 2 | PETG | One-piece solid tapered pin cap; flange down |
| `08_rear_drive_module_print.stl` | 1 | PETG | Base down |
| `09_motor_clip_front_print.stl` | 1 | PETG | Flip so clamp bar is on the bed |
| `10_motor_clip_rear_print.stl` | 1 | PETG | Flip so clamp bar is on the bed |
| `11_gearbox_cover_print.stl` | 1 | PETG | Lay the cover flat; no integral shafts |
| `12_motor_coupler_print.stl` | 1 | PETG | Socket down; vertical print; 3 mm brim |
| `13_pinion_12t_print.stl` | 1 | PETG | 100% infill |
| `14_idler_24t_x1_print.stl` | 2 | PETG | 100% infill |
| `15_axle_gear_24t_print.stl` | 1 | PETG | 100% infill |
| `16_rear_axle_print.stl` | 1 | PETG | Horizontal; brim; 6 walls / 100% |
| `17_wheel_hub_x1_print.stl` | 4 | PETG | Solid hub; no split ring or flex slots |
| `18_wheel_rim_x1_print.stl` | 4 | PLA Tough / PETG | Closed outer face down; 3 vertical through-holes; no support |
| `19_tire_tpu_x1_print.stl` | 4 | TPU 95A | Simple solid ring; 2-3 walls; no support |
| `20_top_deck_print.stl` | 1 | PLA Matte / PLA Basic | Top face down |
| `21_gearbox_pin_print.stl` | 1 | PETG | Flat square T-pin; cover front uses a bottom tongue |
| `22_fit_gauge_print.stl` | 1 | Same as structural | Print before the car |
| `23_phone_holder_print.stl` | 1 | PETG / PLA Tough | Exact PhoneCar v2 STL; base down; 0 overhang |
| `24_phone_post_x1_print.stl` | 2 | PETG | Flat; square post and T-head |
| `25_lock_pin_x1_print.stl` | 8 | PETG | Square T-pins for deck and servo retainer |
| `26_wheel_lock_pin_x1_print.stl` | 4 | PETG | Square axle-end T-pins |
| `27_steering_lock_pin_x1_print.stl` | 3 | PETG | Square tie-bar T-pins |
| `28_phone_lock_pin_x1_print.stl` | 2 | PETG | Flat phone-mount T-keys |
| `29_gear_post_x1_print.stl` | 2 | PETG | Head down; solid Ø3.7 vertical posts |
| `30_pinion_cap_print.stl` | 1 | PETG | Head down; 2.3 mm square shank |
| `31_rear_axle_spacer_x1_print.stl` | 2 | PETG | Double-D thrust rings |

Print simplification: the gearbox cover is a flat plate, both idler posts print flange-down, the rear axle fits through closed bearings, all small pins print flat, and the original PhoneCar holder prints base-down with zero candidate overhang.

## Purchased parts

- 1 x Bambu Lab single-shaft TT geared motor.
- 1 x SG90 servo, 4.8-6 V, 180-degree version.
- 1 x RC receiver, 1 x bidirectional brushed ESC or receiver/ESC combo.
- 1 x suitable 2S battery and charger.
- 4 x tires are printed in TPU; no rubber O-rings required.

## Phone holder

- Source: exact `PhoneCar\screwless\output\v2\stl\phone_holder.stl`.
- Envelope: 84.8 x 39.0 x 38.8 mm.
- Phone slot: 76.8 x 9.6 mm, insertion depth 32 mm.
- Mounting: two square posts plus two flat T-pins.
- No TPU boot, tape, screws or metal hardware.

## Fasteners

None. No screws, heat-set inserts, metal shafts, bearings, or metal pins are used. The gearbox T-pin, 8 common lock pins, 4 wheel T-pins, 3 steering T-pins, 2 phone T-keys, 2 gear posts, pinion cap and 2 axle spacers are printed parts.
