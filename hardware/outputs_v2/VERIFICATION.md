# Mechanical verification summary

All values are nominal CAD values. No physical print or road test has been performed yet.

## Motion checks

### Steering

- Range: -35° to +35°
- Step: 1°
- Poses checked: 71
- Unintended collisions: 0
- Moving components checked against chassis and top deck: tires, rims, hubs, square wheel T-pins, both steering knuckles, tie bar, steering T-pins, servo horn.
- Wheel-hub retention uses a square axle-end T-pin; there is no split ring or flexural snap.
- Mechanical steering stops: the horn just touches the integrated retainer posts at ±35° (0.28 mm³ nominal contact at the extreme pose).

### Wheel mounting

- Four wheel assemblies share one common axis height: Z = 28.00 mm.
- Front wheel centers: X = ±56.00 mm, Y = 60.00 mm; rear wheel centers: X = ±56.00 mm, Y = -100.00 mm.
- Tire, rim and hub centers are concentric within the mesh tolerance; the render script rejects any X/Y deviation over 0.05 mm.
- All four tires reach Z = 0.00 mm at the tread, so no wheel floats above the ground plane.
- The front spindles and the one-piece rear axle are continuous at the wheel seats; the obsolete split-ring grooves were removed because wheel retention is now axial pins.

### Gear train

- Pinion tooth cycle: 30°
- Checked at 5° increments over one complete tooth cycle.
- Gear-to-gear overlap: 0
- Gear-to-housing overlap: 0
- Gear-to-motor overlap: 0
- Ratio: 2:1
- Minimum 2D clearance for the calculated involute profiles: approximately 0.19-0.20 mm.

### Installation paths

- Pinion path: open hex end removed the oversized end flange; maximum coupler radius on the pinion travel is 2.89 mm versus a 3.00 mm bore circumradius.
- Rear axle: maximum shaft radius is 4.00 mm through 4.15 mm bearing holes, giving 0.15 mm radial clearance.
- Gearbox cover: lowered by its full-length bottom tongue; it is not required to slide sideways past the rear wheel tower.
- Gear posts: separate flange-down parts are inserted from outboard through the cover, idler gears and backplate.

### Top projection

- Deck footprint: 168 x 240 mm.
- Full lower assembly footprint across steering angles -90° to +90° in 5° steps is inside the deck footprint.
- Worst side margin: 6.49 mm.
- Worst front margin: 2.49 mm.
- Worst rear margin: 4.00 mm.
- Wheel top to deck underside: 4.00 mm.
- Rib underside above wheel top: 0.80 mm.

### Phone holder

- Source: exact PhoneCar v2 `phone_holder.stl`; no scaling or geometry redraw.
- Envelope: 84.8 x 39.0 x 38.8 mm.
- Phone slot: 76.8 x 9.6 mm, depth 32 mm.
- Two square posts pass through the holder and deck; two flat T-keys lock them below the deck.
- Phone post lock-hole side wall: approximately 3.35 mm each side.
- Static overlap, holder to deck: 0 mm³.
- Static overlap, posts/keys to holder and deck: 0 mm³.
- Static overlap, holder to servo horn and tie bar: 0 mm³.
- 76.0 x 8.8 mm phone test block to slot: 0 mm³.
- 76.0 x 9.0 mm maximum test block to slot: 0 mm³.
- Holder footprint is fully on the deck. Deck-edge margins: 41.6 mm left, 41.6 mm right, 115.5 mm rear, 85.5 mm front.
- Holder bottom at Z = 64.0 mm; highest moving part at Z = 56.0 mm gives 8.0 mm vertical clearance.

### Servo horn slicing

- The four through-slots that previously cut the SG90 socket into arcs were removed.
- Four shallow outer relief notches remain; the continuous inner socket wall is 1.45 mm thick.
- The socket bore is Ø5.1 mm nominal; print expansion supplies the light grip on the SG90 spline.
- Layer check at 0.2 mm: 41 layers checked, maximum material components per layer = 1.
- Smallest connected slice area: 22.88 mm²; disconnected layers: 0.

## Static interfaces

Rigid interfaces use line-to-line pin fits or explicit running clearance. No rigid part is intentionally oversized:

| Interface | Nominal reported overlap | Purpose |
| --- | ---: | --- |
| Deck pylon to top deck socket | 0 | Slip fit, retained by 4 square T-pins |
| Motor clips to rear module | 0 | Line-to-line pegs |
| Servo retainer to front module | 0 | Retained by 4 square T-pins |
| Front module to SG90 body | 0 | Servo body clearance |
| Servo horn to SG90 spline | 0.004 mm³ | Line-to-line spline, numerical contact |
| Wheel axle-end T-pin | 0 | Square line-to-line fit |
| Steering T-pins | 0 | Square line-to-line fit |
| Kingpin cap pin to front module | 0 | Line-to-line blind-hole fit |
| Tire to rim flange | 39.7 mm³ per wheel | TPU bead press fit |
| Gear cover T-pin | 0 | Square line-to-line fit |
| Motor coupler to TT D-shaft | 0 | D-bore clearance |
| Pinion cap to coupler | 0 | Square shank inside end bore |
| Rear axle D to axle gear | 0 | Double-D drive fit |
| Rear axle spacers to axle | 0.30 mm³ each | Line-to-line D fit |
| Gear posts to cover/backplate/gears | 0 | Slip fits |
| Phone posts/T-keys to holder/deck | 0 | Square line-to-line fits |

All structural sliding fits and all gear/axle interfaces report zero overlap in the nominal model.
The simplified rim-to-hub interface is also zero overlap in the nominal model; the three vertical key slots provide the required hub-key clearance.

The phone mount adds no deliberate static interference. Its seated assembly has 0 mm³ overlap; the original flexible PhoneCar cross-key was replaced by rigid square posts and flat T-keys.

## Mesh integrity

- 33 assembly-coordinate STLs, 58 oriented print STLs and 58 module copies were checked.
- Watertight meshes: 149 / 149.
- Non-watertight or zero-volume meshes: 0.
- All 149 meshes contain exactly one positive-volume solid; there are no separate arcs, floating islands or enclosed negative shells.
- Module split: front axle 25 files, rear axle 26 files, other 7 files; 58 / 58 source print files assigned exactly once.
- Module STLs are byte-identical copies of the verified print set.
- Full log: `watertight_report.txt`.

## Design audit

- Nozzle used for the design rule: 0.4 mm.
- Minimum allowable printed detail: 0.8 mm.
- Printed feature register: all entries pass the 0.8 mm rule.
- Structural C-clips, split snap rings and flexible deck sockets: 0.
- Deck retention: 4 flush square T-pins.
- Servo retainer retention: 4 square T-pins.
- Kingpin retention: one-piece solid tapered pin cap on each side.
- Wheel retention: 4 square axle-end T-pins.
- Tie-bar retention: 3 rigid vertical square T-pins through closed holes in the tie bar.
- Gearbox-cover retention: one rear T-pin plus a full-length bottom tongue in a module groove.
- Pinion retention: separate square-shank cap; the coupling has an open hex installation path.
- Rear axle retention: one-piece uniform double-D axle plus two outboard thrust rings.
- Phone mount: two square posts and two flat T-keys.
- Pin/hole geometry is nominal line-to-line, not oversized; printer expansion provides light friction.
- Smooth-running pivot/axle interfaces retain 0.30-0.45 mm diametral clearance.
- Full detail: `design_audit_report.json`.

## Printability simplification

The listed values are geometric overhang indicators, not slicer-generated support volume. They use the exported print orientation and count downward faces steeper than 45° that are more than 0.6 mm above the bed.

| Part | Before | After | Change |
| --- | ---: | ---: | ---: |
| Front steering module | 3579 mm² | 183.8 mm² | -95% |
| One wheel rim | 504 mm² | 96.1 mm² | -81% |
| Top deck | 6001 mm² | 51.2 mm² | only small hole and tongue faces remain |
| Rear axle | 870 mm² | 291.3 mm² | raised hex removed; printable straight shaft |
| Gearbox cover | 17 mm² | 0 mm² | integral posts removed |
| Gear posts / pinion cap / spacers | new parts | 0 mm² | vertical-axis or flat print |
| PhoneCar v2 phone holder | original part | 0 mm² | exact STL, base-down print |
| All square T-pins | round vertical pins | 0 mm² | all lie flat |
| Gear posts | 0 mm² | 0 mm² | flange-down vertical print |
| Pinion cap / axle spacers | new parts | 0 mm² | vertical/flat print |
| One tire | 0 mm² | 0 mm² | unchanged, already a solid ring |

- Wheel rim: suspended five-spoke lattice and three suspended slots replaced by a closed bed-facing disc, three vertical through-holes, and vertical key slots.
- Top deck: shallow underside pockets and the dense 5 x 5 rib grid removed; replaced by three longitudinal and three transverse ribs.
- Front module: floating lower tray and tall side braces removed; four vertical columns now support the servo-ear ledges directly from the base plate.
- Gearbox cover: flat plate with a bottom locating tongue; the two idler posts are separate flange-down parts whose tips enter the gear plate holes.
- Rear axle: all sections fit inside the Ø8.3 bearing holes; double-D gear drive replaces the old raised hex.
- Coupler: continuous 11.4 mm socket and tapered thick neck replace the previous thin split/open profile.
- Tire: remains a simple constant-wall TPU ring with no internal cutouts.
- Recommended slicing: keep automatic/tree support off globally. Add local support only under the knuckle axle if needed; the servo retainer may need a very small local support patch under its frame on low-bridging printers.

## Source reports

- `motion_report.json`
- `gear_motion_report.json`
- `projection_report.json`
- `static_report.json`
- `design_audit_report.json`
- `printability_report.json`
- `servo_horn_layer_report.json`
- `watertight_report.txt`
