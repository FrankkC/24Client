"""Match detected peaks to expected hands, compute errors, propose FINETUNEs."""
from __future__ import annotations

from dataclasses import dataclass

from .geometry import HAND_NAMES, HANDS, finetune_command, quantize_delta, wrap, zero_pose

OK, CORRECT, CONFIRM, AMBIGUOUS, MISSING, NODATA = "ok", "correct", "confirm", "ambiguous", "missing", "nodata"


@dataclass
class CalibConfig:
    tol_deg: float = 2.0        # |error| below this: leave alone
    max_auto_deg: float = 45.0  # above this: ask for confirmation


@dataclass
class HandResult:
    col: int
    row: int
    hand: int
    expected: float
    detected: float | None
    error: float | None
    status: str
    delta: float | None        # proposed FINETUNE D (positive = clockwise)
    command: str | None
    note: str = ""

    @property
    def key(self):
        return (self.col, self.row, self.hand)

    @property
    def label(self):
        return "c%d r%d %s" % (self.col, self.row, HAND_NAMES[self.hand])


def evaluate(detections, expected: dict, cfg: CalibConfig) -> list[HandResult]:
    results = []
    for det in detections:
        exp = [expected[(det.col, det.row, h)] for h in range(HANDS)]
        results.extend(_evaluate_clock(det, exp, cfg))
    return results


def _evaluate_clock(det, exp, cfg):
    def mk(h, detected=None, error=None, status=NODATA, note=""):
        delta = command = None
        if status in (CORRECT, CONFIRM):
            delta = -error
            command = finetune_command(det.col, det.row, h, delta)
        return HandResult(det.col, det.row, h, exp[h], detected, error, status, delta, command, note)

    if det.note:
        return [mk(h, note=det.note) for h in range(HANDS)]
    peaks = det.peaks
    if not peaks:
        return [mk(h, status=MISSING, note="no hand found") for h in range(HANDS)]
    if abs(wrap(exp[0] - exp[1])) < 10.0:
        # The two hands are expected on top of each other: they cannot be told
        # apart. One peak -> the same error for both; two peaks -> ambiguous.
        if len(peaks) == 1:
            err = wrap(peaks[0].angle - exp[0])
            status = OK if abs(err) <= cfg.tol_deg else (CORRECT if abs(err) <= cfg.max_auto_deg else CONFIRM)
            note = "hands expected overlapping: one bar seen, same error for both" if status != OK else ""
            return [mk(h, peaks[0].angle, err, status, note) for h in range(HANDS)]
        note = "hands expected overlapping but %d bars seen at %s" % (len(peaks), ", ".join("%.1f" % p.angle for p in peaks))
        return [mk(h, status=AMBIGUOUS, note=note) for h in range(HANDS)]
    if len(peaks) < HANDS:
        note = "only %d peak found, expected %d (hands overlapping? one hand off by 45+ deg)" % (len(peaks), HANDS)
        return [mk(h, status=AMBIGUOUS, note=note) for h in range(HANDS)]

    assigned = {h: [] for h in range(HANDS)}
    for p in peaks:
        dists = [abs(wrap(p.angle - e)) for e in exp]
        assigned[dists.index(min(dists))].append(p)
    if any(len(v) == 0 for v in assigned.values()):
        note = "all peaks nearest to the same expected hand (%s)" % ", ".join("%.1f" % p.angle for p in peaks)
        return [mk(h, status=AMBIGUOUS, note=note) for h in range(HANDS)]

    out = []
    for h in range(HANDS):
        cands = sorted(assigned[h], key=lambda p: -p.strength)
        p = cands[0]
        note = ""
        if len(cands) > 1:
            note = "extra peak ignored at %.1f (reflection?)" % cands[1].angle
        err = wrap(p.angle - exp[h])
        if abs(err) <= cfg.tol_deg:
            status = OK
        elif abs(err) <= cfg.max_auto_deg:
            status = CORRECT
        else:
            status = CONFIRM
        out.append(mk(h, p.angle, err, status, note))
    return out


def proposals(results, include_confirm=False):
    wanted = (CORRECT, CONFIRM) if include_confirm else (CORRECT,)
    return [r for r in results if r.status in wanted]


def check_zero_pose(expected: dict) -> list[str]:
    """Return a description of every hand whose GETPOS value differs from the '0' glyph."""
    zero = zero_pose()
    bad = []
    for key, angle in zero.items():
        got = expected.get(key)
        if got is None:
            bad.append("c%d r%d %s: missing" % (key[0], key[1], HAND_NAMES[key[2]]))
        elif abs(wrap(got - angle)) > 0.01:
            bad.append("c%d r%d %s: GETPOS %.2f, glyph %.0f" % (key[0], key[1], HAND_NAMES[key[2]], got, angle))
    return bad


def format_table(results) -> str:
    lines = ["%-10s %8s %8s %7s %-9s %s" % ("hand", "expected", "detected", "error", "status", "command / note")]
    for r in results:
        det = "%8.2f" % r.detected if r.detected is not None else "       -"
        err = "%+7.2f" % r.error if r.error is not None else "      -"
        extra = r.command or ""
        if r.command and r.delta is not None:
            extra += "  (moves %+.2f)" % quantize_delta(r.delta)
        if r.note:
            extra += ("  " if extra else "") + r.note
        lines.append("%-10s %8.2f %s %s %-9s %s" % (r.label, r.expected, det, err, r.status, extra))
    return "\n".join(lines)


def summary(results) -> str:
    counts = {}
    for r in results:
        counts[r.status] = counts.get(r.status, 0) + 1
    return ", ".join("%s=%d" % (k, counts[k]) for k in (OK, CORRECT, CONFIRM, AMBIGUOUS, MISSING, NODATA) if k in counts)
