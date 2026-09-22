"""CLI: python3 -m handcal <detect|synth|eval|mapping> ..."""
from __future__ import annotations

import argparse
import json
import os
import sys

import numpy as np

from . import calibrate, geometry
from .detect import DetectConfig, detect_all
from .imageops import load_gray_and_rgb, save_rgb, to_gray
from .overlay import draw_overlay, draw_profiles
from .rectify import pitch_from_taps, rectify


def parse_corners(tokens):
    if len(tokens) == 1 and os.path.exists(tokens[0]):
        tokens = open(tokens[0]).read().split()
    if len(tokens) != 4:
        raise SystemExit("--corners needs 4 points x,y (TL TR BR BL hubs) or a file with them")
    return np.array([[float(v) for v in t.split(",")] for t in tokens], dtype=np.float64)


def load_expected(path, time=None, pose=None):
    if pose:
        a, b = (float(v) for v in pose.split(","))
        return geometry.uniform_pose(a, b)
    if time:
        return geometry.time_pose(time)
    if not path:
        return geometry.zero_pose()
    with open(path) as f:
        text = f.read()
    exp = geometry.parse_pos_lines(text)
    if len(exp) != 48:
        raise SystemExit("expected file must contain both POS 1 and POS 2 lines (got %d hands)" % len(exp))
    return exp


def run_pipeline(rgb, corners, expected, dcfg, ccfg, ratio=None, refine_corners=False, refine_hubs=False, log=print):
    """Rectify, optionally refine the corner hubs (in rectified space, where the
    pitch is uniform) and re-rectify, then detect every clock."""
    corners = np.asarray(corners, dtype=np.float64)
    if refine_corners:
        from .detect import ridge_offset_px
        from .geometry import COLS, ROWS
        from .hubs import refine_hub
        from .imageops import apply_homography
        corner_ids = ((0, 0), (COLS - 1, 0), (COLS - 1, ROWS - 1), (0, ROWS - 1))
        for it in range(2):
            rect, can, hom = rectify(rgb, corners, ratio=ratio)
            gray_r = to_gray(rect)
            pitch = min(can.pitch, can.pitch_v)
            hubs = {(c, r): can.hub(c, r) for r in range(ROWS) for c in range(COLS)}
            side_px = ridge_offset_px(dcfg, pitch, gray_r, hubs)
            hand_w = (side_px - 1.5) / 1.3 * 2.0
            new_corners = []
            moves = []
            for (c, r), (x, y) in zip(corner_ids, corners):
                cx, cy = can.hub(c, r)
                rx, ry, note = refine_hub(gray_r, cx, cy, pitch, dcfg, side_px)
                ix, iy = apply_homography(hom, np.array([[rx, ry]]))[0]
                new_corners.append((ix, iy))
                moves.append("(%.0f,%.0f)->(%.1f,%.1f) %.1fpx%s" % (x, y, ix, iy, np.hypot(ix - x, iy - y), " " + note if note else ""))
            log("  corner pass %d (pitch %.0f, hand %.1f px): %s" % (it + 1, pitch, hand_w, "; ".join(moves)))
            corners = np.array(new_corners)
    rect, can, hom = rectify(rgb, corners, ratio=ratio)
    dets = detect_all(to_gray(rect), can, dcfg, refine_hubs=refine_hubs)
    if refine_hubs:
        shifts = np.array([d.hub_shift for d in dets])
        notes = [d.hub_note for d in dets if d.hub_note]
        log("  hub refinement: median shift %.1f px, max %.1f px (canonical pitch %.0f)%s"
            % (np.median(shifts), shifts.max(), can.pitch, ("; " + "; ".join(notes)) if notes else ""))
    results = calibrate.evaluate(dets, expected, ccfg)
    return rect, can, dets, results


def add_common(p):
    p.add_argument("--r-in", type=float, default=0.14, help="ray start, fraction of the pitch")
    p.add_argument("--r-out", type=float, default=0.42, help="ray end, fraction of the pitch")
    p.add_argument("--min-strength", type=float, default=0.5)
    p.add_argument("--hand-width", default="0.11", help="hand width as a fraction of the pitch, or 'auto' to estimate it")
    p.add_argument("--ridge-offset", default="auto", help="sideways offset of the ridge test, fraction of the pitch (default from the hand width)")
    p.add_argument("--tol", type=float, default=2.0, help="deg, below this no correction")
    p.add_argument("--max-auto", type=float, default=45.0, help="deg, above this ask confirmation")
    p.add_argument("--pitch-ratio", default="auto", help="vertical/horizontal pitch, or 'auto' from taps")
    p.add_argument("--no-refine", action="store_true", help="use the taps and the grid as they are (no hub search)")


def cfgs(args):
    ridge = None if args.ridge_offset == "auto" else float(args.ridge_offset)
    hand_w = None if args.hand_width == "auto" else float(args.hand_width)
    dcfg = DetectConfig(r_in=args.r_in, r_out=args.r_out, min_strength=args.min_strength, ridge_offset=ridge, hand_width=hand_w)
    ccfg = calibrate.CalibConfig(tol_deg=args.tol, max_auto_deg=args.max_auto)
    ratio = None if args.pitch_ratio == "auto" else float(args.pitch_ratio)
    return dcfg, ccfg, ratio


def cmd_detect(args):
    gray, rgb = load_gray_and_rgb(args.image)
    corners = parse_corners(args.corners)
    expected = load_expected(args.expected, args.time, args.pose)
    if args.expected and not args.time and not args.pose:
        bad = calibrate.check_zero_pose(expected)
        if bad:
            print("NOTE: expected pose is not the SETZERO glyph for %d hands, e.g. %s" % (len(bad), bad[0]))
    dcfg, ccfg, ratio = cfgs(args)
    h_px, v_px = pitch_from_taps(corners)
    print("image %dx%d, pitch from taps: %.1f px horizontal, %.1f px vertical (ratio %.3f)"
          % (rgb.shape[1], rgb.shape[0], h_px, v_px, v_px / h_px))
    rect, can, dets, results = run_pipeline(rgb, corners, expected, dcfg, ccfg, ratio,
                                            refine_corners=not args.no_refine, refine_hubs=not args.no_refine)
    print("canonical pitch %.0f px, ridge offset %.1f px (hand width about %.1f px)"
          % (can.pitch, dets[0].side_px, max(0.0, (dets[0].side_px - 1.5) / 1.3 * 2)))
    print(calibrate.format_table(results))
    print("summary:", calibrate.summary(results))
    props = calibrate.proposals(results)
    if props:
        print("\nproposed corrections (send one at a time, wait for the POS lines after each):")
        for r in props:
            print("  " + r.command)
    if args.out:
        os.makedirs(args.out, exist_ok=True)
        draw_overlay(rect, can, results, dcfg.r_out, dets).save(os.path.join(args.out, "overlay.png"))
        draw_profiles(dets, expected).save(os.path.join(args.out, "profiles.png"))
        save_rgb(os.path.join(args.out, "rectified.jpg"), rect)
        with open(os.path.join(args.out, "result.json"), "w") as f:
            json.dump([r.__dict__ for r in results], f, indent=1)
        with open(os.path.join(args.out, "commands.txt"), "w") as f:
            f.write("".join(r.command + "\n" for r in props))
        print("wrote overlay.png, profiles.png, rectified.jpg, result.json, commands.txt to", args.out)


def cmd_synth(args):
    from .synth import SCENARIOS, generate
    spec = SCENARIOS[args.scenario]
    photo, meta = generate(spec, args.out)
    print("wrote", photo, "taps:", " ".join("%.1f,%.1f" % (x, y) for x, y in meta["taps"]))


def cmd_eval(args):
    from .synth import SCENARIOS, generate
    dcfg, ccfg, ratio = cfgs(args)
    names = args.scenarios or list(SCENARIOS)
    rows = []
    for name in names:
        spec = SCENARIOS[name]
        out_dir = os.path.join(args.out, name)
        photo, meta = generate(spec, out_dir)
        gray, rgb = load_gray_and_rgb(photo)
        corners = np.array(meta["taps"])
        expected = {tuple(int(v) for v in k.split(",")): a for k, a in meta["expected"].items()}
        truth = {tuple(int(v) for v in k.split(",")): a for k, a in meta["truth"].items()}
        true_ratio = spec.pitch_y / spec.pitch_x
        for mode, use_ratio in (("measured", true_ratio), ("auto", None)):
            rect, can, dets, results = run_pipeline(rgb, corners, expected, dcfg, ccfg, use_ratio)
            if mode == "measured":
                draw_overlay(rect, can, results, dcfg.r_out).save(os.path.join(out_dir, "overlay.png"))
                draw_profiles(dets, expected).save(os.path.join(out_dir, "profiles.png"))
            stats = score(results, dets, truth, expected, spec, ccfg)
            stats["scenario"] = "%s/%s" % (name, mode)
            stats["pitch_px"] = pitch_from_taps(corners)[0]
            stats["ratio"] = can.ratio
            rows.append(stats)
            if args.verbose:
                print("=== %s (%s ratio %.3f) ===" % (name, mode, can.ratio))
                print(calibrate.format_table(results))
    print_eval(rows)


def score(results, dets, truth, expected, spec, ccfg):
    special = set()
    if spec.big_error:
        c, r, _ = spec.big_error[0]
        special.update({(c, r, 0), (c, r, 1)})   # the whole clock is ambiguous by design
    if spec.overlap_clock:
        c, r = spec.overlap_clock
        special.update({(c, r, 0), (c, r, 1)})
    by_key = {r.key: r for r in results}
    errs, errs_profile, residuals = [], [], []
    missed, false_props, missed_props = 0, 0, 0
    for key, t in truth.items():
        if key in special:
            continue
        r = by_key[key]
        true_err = geometry.wrap(t - expected[key])
        if r.detected is None:
            missed += 1
            continue
        errs.append(abs(geometry.wrap(r.detected - t)))
        det = next(d for d in dets if (d.col, d.row) == (key[0], key[1]))
        p = min(det.peaks, key=lambda p: abs(geometry.wrap(p.angle - r.detected)))
        errs_profile.append(abs(geometry.wrap(p.angle_profile - t)))
        if abs(true_err) > ccfg.tol_deg + 0.5 and r.status != calibrate.CORRECT:
            missed_props += 1
        if abs(true_err) < ccfg.tol_deg - 1.0 and r.status == calibrate.CORRECT:
            false_props += 1
        if r.status == calibrate.CORRECT:
            residuals.append(abs(geometry.wrap(t + geometry.quantize_delta(r.delta) - expected[key])))
    out = {
        "hands": len(errs), "missed": missed,
        "mean": float(np.mean(errs)), "p95": float(np.percentile(errs, 95)), "max": float(np.max(errs)),
        "mean_profile": float(np.mean(errs_profile)), "max_profile": float(np.max(errs_profile)),
        "false_props": false_props, "missed_props": missed_props,
        "residual_max": float(np.max(residuals)) if residuals else 0.0,
        "n_props": len(residuals),
    }
    if spec.big_error:
        out["big_error"] = by_key[tuple(spec.big_error[0])].status
    if spec.overlap_clock:
        c, r = spec.overlap_clock
        out["overlap"] = "%s/%s" % (by_key[(c, r, 0)].status, by_key[(c, r, 1)].status)
    return out


def print_eval(rows):
    hdr = "%-28s %6s %5s %5s %6s | %7s %7s %7s | %7s %7s | %5s %5s %5s %8s | %-9s %s"
    print(hdr % ("scenario/ratio", "pitch", "ratio", "hands", "missed", "mean", "p95", "max", "profM", "profX",
                 "props", "false", "miss", "residMax", "bigErr", "overlap"))
    for s in rows:
        print(hdr % (s["scenario"], "%.0f" % s["pitch_px"], "%.3f" % s["ratio"], s["hands"], s["missed"],
                     "%.2f" % s["mean"], "%.2f" % s["p95"], "%.2f" % s["max"],
                     "%.2f" % s["mean_profile"], "%.2f" % s["max_profile"],
                     s["n_props"], s["false_props"], s["missed_props"], "%.2f" % s["residual_max"],
                     s.get("big_error", "-"), s.get("overlap", "-")))
    print("(degrees; mean/p95/max = |detected - true| with the line fit, profM/profX = same with the polar centroid only)")


def cmd_pgm(args):
    """Convert a photo to 8-bit grey PGM (for the app's JVM parity tests)."""
    from .imageops import save_pgm
    gray, rgb = load_gray_and_rgb(args.image)
    save_pgm(args.out, gray)
    print("wrote %s (%dx%d)" % (args.out, gray.shape[1], gray.shape[0]))


def cmd_mapping(args):
    print("col row hand -> slave index | FINETUNE R,C,L | zero-pose angle")
    zero = geometry.zero_pose()
    for col, row, hand in geometry.all_hands():
        s, i = geometry.to_slave_index(col, row, hand)
        r, c, l = geometry.to_finetune(col, row, hand)
        print("c%d r%d %s -> slave %d index %2d | %d,%d,%d | %3.0f" % (col, row, geometry.HAND_NAMES[hand], s, i, r, c, l, zero[(col, row, hand)]))


def main(argv=None):
    ap = argparse.ArgumentParser(prog="handcal")
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("detect", help="measure hands on a photo")
    p.add_argument("image")
    p.add_argument("--corners", nargs="+", required=True, help="4 hub taps x,y: TL TR BR BL (or a file)")
    p.add_argument("--expected", help="file with the POS 1/POS 2 lines from GETPOS (default: zero pose)")
    p.add_argument("--time", help="HHMM shown on the face: expected angles from the firmware font")
    p.add_argument("--pose", help="A,B: every clock with hand A at A deg and hand B at B deg (e.g. 90,270)")
    p.add_argument("--out", help="directory for overlay/profiles/json")
    add_common(p)
    p.set_defaults(func=cmd_detect)
    p = sub.add_parser("synth", help="generate one synthetic photo")
    p.add_argument("--scenario", default="frontal")
    p.add_argument("--out", required=True)
    p.set_defaults(func=cmd_synth)
    p = sub.add_parser("eval", help="run the synthetic benchmark")
    p.add_argument("--out", default="out/eval")
    p.add_argument("--scenarios", nargs="*")
    p.add_argument("--verbose", action="store_true")
    add_common(p)
    p.set_defaults(func=cmd_eval)
    p = sub.add_parser("pgm", help="convert a photo to grey PGM (input for the app's parity tests)")
    p.add_argument("image")
    p.add_argument("--out", required=True)
    p.set_defaults(func=cmd_pgm)
    p = sub.add_parser("mapping", help="print the grid -> firmware mapping table")
    p.set_defaults(func=cmd_mapping)
    args = ap.parse_args(argv)
    args.func(args)


if __name__ == "__main__":
    main()
