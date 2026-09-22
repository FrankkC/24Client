# handcal: photo-based hand calibration prototype for Clock 24

Prototype of the detection pipeline for the "calibrate the hands from a
photo" feature of 24Client. Pure numpy + Pillow so that every step maps
1:1 onto Android primitives (`Matrix.setPolyToPoly`, `Bitmap` pixel
sampling); no OpenCV. Validated on synthetic photos and on five real
photos of the clock (2026-09-21, see below). The Android port and the UI
are the next step.

## Physical layout (corrected 2026-09-21 from the photos)

The face is **portrait**, 4 columns x 6 rows of clocks; the four HHMM
digits are 2x2 blocks of 2 columns x 3 rows (HH on top, MM below). This
is exactly the `R,C` space of `FINETUNE=R,C,L,D`: R = row 0..5, C = column
0..3, L = hand (0 = A proximal, 1 = B distal). Slave 1 drives columns 0-1,
slave 2 columns 2-3; POS index = row*4 + (col%2)*2 + hand. The FineTune
screen in the app is a faithful map of the face. The handoff's "8x3" was
the logical, not the physical, arrangement.

Measured on the photos: hub pitch equal in both directions within 1%
(ratio 0.99-1.01 on two frontal photos, so no ruler needed); hand length
hub-to-tip 0.45 pitch, hand width 0.11 pitch; each hand has a rounded end
centred on the axis and a square tip; a small dark dot (shaft) sits at the
rounded end. Frame outer size 53.3 x 73.3 cm (Hackaday).

## Setup and commands

```bash
cd 24Client/tools/handcal
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
.venv/bin/python -m unittest discover -s tests          # unit tests
.venv/bin/python -m handcal mapping                     # grid -> slave/index/FINETUNE table
.venv/bin/python -m handcal eval --out out/eval         # synthetic benchmark
.venv/bin/python -m handcal detect PHOTO.jpg --corners taps.txt --time 1637 \
      --pitch-ratio 1.0 --r-out 0.38 --out out/run1
```

`detect` inputs:

- `--corners`: pixel positions of the **hub** (rounded end of the hands)
  of the four corner clocks, top-left (0,0), top-right (3,0), bottom-right
  (3,5), bottom-left (0,5), as four `x,y` tokens or a file. They may be
  off by up to about 0.2 pitch: the hubs are refined automatically (see
  below). Further off and the refinement gives up ("tap kept").
- expected angles: `--expected FILE` with the `POS 1`/`POS 2` lines from
  `GETPOS`; or `--time HHMM` (angles from the firmware font, for photos of
  the running clock); or `--pose A,B` (every clock with hand A at A deg
  and B at B deg); default: the SETZERO glyph.
- `--pitch-ratio`: vertical/horizontal hub pitch; use `1.0` for this clock
  (`auto` derives it from the taps and is wrong for tilted photos).
- `--hand-width` (0.11), `--r-in` (0.14), `--r-out` (0.38): geometry as
  fractions of the pitch.

Outputs in `--out`: `overlay.png` (rectified face; cyan = expected, orange
= detected, orange dots = refined hubs, white dots = grid hubs),
`profiles.png` (polar profile per clock), `rectified.jpg`, `result.json`,
`commands.txt` (the `FINETUNE` lines, one per hand to correct).

## Pipeline

1. **Rectify**: 4-point homography from the corner hubs to a canonical
   face where hub (col,row) sits at `(P/2 + col*P, P/2 + row*P)`.
2. **Corner refinement** (`hubs.py`), twice: in the rectified image each
   corner hub is re-located from the hands themselves, mapped back to the
   photo, and the homography recomputed. Then every interior hub is
   refined the same way from its grid position. Hub rules: two hands at
   different angles -> intersection of their fitted axes; one bar (hands
   overlapping or opposite) -> along the bar axis, a run about one pitch
   long is a pair of opposite hands (hub at its middle), a run about half
   a pitch long is a single bar (hub = rounded end nearest the tap + half a
   hand width), a tap in a short gap between two runs is on the hub of
   opposite hands. Interior hubs moved by a median of 1-6 px on the real
   photos, corners by up to 45 px (my taps were that imprecise).
3. **Polar sampling** per clock around the refined hub: angles 0..360 in
   0.5 deg steps, radii `r_in..r_out`, bilinear.
4. **Ridge measure** per sample: `S(theta,r) - max(S(theta-d,r), S(theta+d,r))`
   with `d = 1.3 x hand half-width + 1.5 px`, normalised by the clock
   contrast (median vs 99.5th percentile) and clipped to [0,1]. A hand is
   a bright ridge and scores ~1; lighting gradients, specular blobs and
   hand shadows score ~0.
5. **Profile and peaks**: mean ridge score along each ray; local maxima
   above 0.5 at least 8 deg apart are hands.
6. **Refinement**: centroid of the half-max region, then a weighted
   principal-axis fit of the ridge-weighted samples in a sector around the
   peak (two passes). The fit is what makes the angle insensitive to the
   hub position.
7. **Assignment** (`calibrate.py`): every peak goes to the nearest expected
   hand; `|error| <= 2 deg` is `ok`, up to 45 deg `correct` (D = -error),
   above `confirm`; a clock with fewer peaks than hands, or with all peaks
   nearest to the same hand, is `ambiguous`. When the two hands are
   expected on top of each other only the visible bar is measured and the
   same error is reported for both.

## Results on the real photos (2026-09-21, clock showing 16:37)

Five Pixel 9 Pro photos (3072x4080): far (pitch 136 px), two frontal close
(pitch ~490 px), one tilted ~30 deg from the left, one from the right
(strong hand shadows). Expected angles from the font (`--time 1637`),
pitch ratio 1.0, taps refined automatically. Repeatability of the measured
error per hand between photos:

| photos | hands | std | max |
|---|---|---|---|
| frontal vs frontal | 48 | 0.20 | 0.56 |
| frontal vs far | 48 | 0.43 | 1.45 |
| frontal vs tilted-left | 48 | 0.48 | 1.17 |
| frontal vs tilted-right | 46 | 0.80 | 4.03 (one hand, shadowed) |

Across the five photos the per-hand max deviation from the median is 0.7
deg on average, 1.2 deg at the 90th percentile. The clock itself is well
aligned: five hands beyond 2 deg (c2 r2 A -3.9, c2 r1 A/B -3.1/-3.3,
c1 r1 A -2.1, c1 r4 B -2.1), all consistent across photos. Caveat: in this
pose 12 clocks have their two hands overlapping, so only the top hand is
measured there; a calibration pose with the hands apart avoids that.

Synthetic benchmark (`eval`): line-fit mean 0.1-0.4 deg, worst 1 deg in
the dim/noisy case, residual after one correction pass under 1 deg; the
polar centroid alone is 2-3x worse; planted 120 deg and overlapping-hand
traps flagged in every scenario.

## Findings that change the design

- **Layout** is 4x6 portrait (above), not 8x3.
- **Pitch ratio** is 1.00 within 1%: hard-code it; never infer it from
  the taps on a tilted photo (four coplanar points cannot fix the aspect).
- **Taps need only be rough** (within ~0.2 pitch of the hub) thanks to the
  hub refinement, but must be near the *rounded* end of the hands. A
  magnified tap view in the app is worth it.
- **Ridge, not brightness**, and **line fit, not polar centroid**.
- **Close hands are a blind spot**: two hands closer than 8-15 deg merge or
  vanish; such clocks are reported ambiguous/missing, never with a wrong
  angle (unit-tested).
- **Calibration pose**: choose one where the two hands of every clock are
  apart and at cardinal angles, e.g. all clocks with A = 0 and B = 90
  (an "L"): every hub is then found by intersection, nothing overlaps,
  adjacent clocks' hands never line up, and the aspect has no first-order
  effect. Needs a small firmware command (all A to a, all B to b, logical
  positions updated). Without firmware changes SETZERO is acceptable
  (hands 90 or 180 deg apart, cardinal, no overlaps). 45/315 works too and
  would even let the photo self-calibrate the pitch ratio (median opening
  of the 24 V's must be 90 deg), but the ratio is already known.

## Why an ambiguous clock cannot be resolved from one photo

When a hand is more than 45 degrees from where the firmware believes it is, the nearest
expected hand is the wrong one and the app reports the clock as ambiguous instead of
guessing. Telling the two hands apart optically would remove that limit, so the three free
signals were measured on 72 clocks across three clean photos (2026-09-21):

| signal | result | usable |
|---|---|---|
| hand length | B/A = 1.011, spread 0.015, B longer in 49 of 72 | no, that 1% is magnification |
| hand width | median difference 0.002 of a pitch | no |
| hub occlusion | upper hand picked in 40% of cases | no |

The occlusion is real: the distal hand does lie over the proximal one. It gives no signal
because both rounded ends are centred on the axis with the same radius, so the bright disc
at the hub looks identical from every direction. The step between the two hands shows up
only as a shading line, which depends on the light and on the resolution.

What remains, if the case ever needs to be automatic: a second pose. `SETCAL=0,90` then
`SETCAL=0,120` leaves hand A untouched, because its target has not changed and the slave
moves by the shortest path, and moves hand B by exactly 30 degrees. Comparing the two
photos, the peak that stayed is A. One command and one photo settle all 24 clocks, and it
also separates the pairs that overlapped in the first pose. Not implemented: in 15 of 17
photos of a real session there was no ambiguity at all, and the two that had it were photos
of hands that had been moved by hand.

## Firmware facts the app flow must respect (verified in the 24Clocks repo)

- `OK FINETUNE` is printed by the Master *before* the slave moves. The
  slave executes `fineTune()` blocking (360 us per step, 12 steps/deg) and
  only then answers the `GETPOS` the Master queued right after. Wait for
  the `POS 1`/`POS 2` lines before sending the next `FINETUNE` (the
  slave's 64-byte serial buffer can overflow while it is blocked).
- The `GETPOS` the Master sends right after `SETZERO`/`SETTIME` is
  answered before the hands move, so those `POS` values are stale. Send
  `GETPOS` again about 2 s later and check the values against the pose.
- `D` is truncated toward zero at 1/12 deg by the slave
  (`geometry.quantize_delta` reproduces it).
- Every command a slave receives is echoed as `LOG [SLAVE n] CMD...`, and
  `FINETUNE` also produces `LOG [SLAVE n] MSG_Fine tune executed`.

## Android port (app/src/main/java/it/comi/a24client/calib)

The pipeline is ported 1:1 to Java and driven by `CalibrationActivity`:

| Python | Java |
|---|---|
| `geometry.py` | `HandGeometry` (+ `Homography`) |
| `imageops.py` | `GrayImage`, `Homography` |
| `rectify.py` | `Rectifier` |
| `detect.py` | `HandDetector` |
| `hubs.py` | `HubRefiner` |
| `calibrate.py` | `Calibrator` |
| `run_pipeline` | `CalibrationPipeline` |
| overlay | `OverlayRenderer` |
| (new) | `AutoCorners`, `ClockLink`, `PhotoLoader`, `PhotoTapView` |

`ClockLink` holds the protocol rules (pose, settle, GETPOS, one FINETUNE at a time waiting
for the POS lines). `AutoCorners` finds the four corner hubs without user input;
`PhotoTapView` shows them and lets the user drag one if the detection is off.

### Finding the corner hubs automatically (`AutoCorners`)

Only possible in the calibration pose, and that is what makes it easy: with hand A and hand
B at different angles every clock is one compact bright blob, and since the arms reach 0.45
of the pitch, two adjacent clocks never touch. In a digit pose the strokes of a glyph merge
across clocks and this would not work.

Threshold the bright pixels, label the blobs, keep the ones that look like a clock, fit a
projective 4x6 grid to their centroids, and map the four corner cells back to hub positions.
The centroid is not the hub, but the offset is the same for every clock because the pose is
the same, so it is a constant translation in grid space, computed from the pose and the hand
geometry and subtracted. On synthetic faces (frontal, tilted, rolled) the corners land within
2% of a pitch, against the 20% that `HubRefiner` tolerates.

Three things that real photos force:

- **The threshold must be local.** A sunlit wall can be brighter than the white hands. With a
  global threshold the wall becomes one huge blob that swallows the clocks at the edge of the
  face. Bright therefore means brighter than the local mean over about a third of a pitch,
  which a thin hand satisfies and a wall does not. The window can be guessed before the pitch
  is known, because the face is 6 clocks tall and fills most of the photo.
- **Blobs touching the photo border are dropped**: the face is not fully in frame.
- **Compactness filter.** The local threshold leaves thin bright lines along the edges of the
  wooden frame, and they have the right area to pass for clocks. An L is compact, a line is
  not, so blobs with an aspect ratio above 4 are rejected.

### Keeping the connection alive

Taking the photo sends the app to the background and the Master drops its single telnet
client. The socket then looks healthy from Java (`PrintWriter` swallows write errors), so a
command is sent into the void and the app waits forever for a reply. Every network step
therefore probes with `ECHO` first and reconnects if it does not answer, then waits about two
seconds, because the Master ignores commands sent right after a client connects. A correction
that goes unconfirmed is never retried: it may have reached the slave with only the reply
lost, and applying the same delta twice is worse than stopping, so the app asks for a fresh
photo instead.

`app/src/test/.../RealPhotoParityTest` runs the Java pipeline on the real photos and checks
it against the Python numbers (the photos are not in git; the test skips without them).
Because Android unit tests have no AWT, it reads 8-bit PGM copies, produced with
`python -m handcal pgm PHOTO.jpg --out PHOTO.pgm`.

## Next steps

1. Photos in the calibration pose (see findings), one frontal at ~1 m and
   one tilted, plus the `GETPOS` lines; ideally also a photo after moving
   a few hands by known `FINETUNE` amounts, to check the measured errors
   against ground truth.
2. Port to the app: `imageops.solve_homography` -> `Matrix.setPolyToPoly`,
   `bilinear` -> a `Bitmap` int array, `detect.py`, `hubs.py` and
   `calibrate.py` are loops over small arrays. Then the screen: camera
   capture, tap the four corner hubs on a magnified view, overlay,
   correction list with checkboxes, apply (one `FINETUNE` at a time, wait
   for `POS`), verify (re-photo), `SETNTP`.
