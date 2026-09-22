"""Physical grid <-> firmware mapping and angle helpers for Clock 24.

Physical grid (verified on photos 2026-09-21): the face is PORTRAIT, 4 columns
(0..3, left to right) x 6 rows (0..5, top to bottom). The four HHMM digits are
2x2 blocks of 2 columns x 3 rows: digit 0 (H tens) = cols 0-1 rows 0-2,
digit 1 = cols 2-3 rows 0-2, digit 2 = cols 0-1 rows 3-5, digit 3 = cols 2-3
rows 3-5. Two coaxial hands per clock: hand 0 = A (proximal, lower), hand 1 =
B (distal, upper). Angles everywhere: 0 = 12 o'clock, clockwise, [0, 360).

Firmware side (Master.ino / Slave.ino, verified 2026-09-20):
  slave = col / 2 + 1, board = row, motor = (col % 2) * 2 + hand,
  index = board * 4 + motor (position in the POS line),
  FINETUNE=R,C,L,D with R = row, C = col, L = hand (the Master parses
  slave = C < 2 ? 1 : 2, board = R, motor = (C % 2) * 2 + L).
"""
from __future__ import annotations

COLS = 4
ROWS = 6
HANDS = 2
HAND_NAMES = ("A", "B")

# Font from Slave/ClockPositions.h: FONT[digit][row][k][hand] (k = 0 left clock, 1 right clock).
FONT = (
    (((180, 90), (180, 270)), ((0, 180), (0, 180)), ((0, 90), (0, 270))),        # 0
    (((225, 225), (180, 180)), ((225, 225), (180, 0)), ((225, 225), (0, 0))),    # 1
    (((90, 90), (180, 270)), ((180, 90), (0, 270)), ((0, 90), (270, 270))),      # 2
    (((90, 90), (180, 270)), ((90, 90), (0, 270)), ((90, 90), (0, 270))),        # 3
    (((180, 180), (180, 180)), ((90, 0), (180, 0)), ((225, 225), (0, 0))),       # 4
    (((180, 90), (270, 270)), ((0, 90), (180, 270)), ((90, 90), (0, 270))),      # 5
    (((180, 90), (270, 270)), ((0, 180), (180, 270)), ((0, 90), (0, 270))),      # 6
    (((90, 90), (180, 270)), ((225, 225), (0, 180)), ((225, 225), (0, 0))),      # 7
    (((180, 90), (180, 270)), ((0, 90), (0, 270)), ((0, 90), (0, 270))),         # 8
    (((180, 90), (180, 270)), ((0, 90), (0, 180)), ((90, 90), (0, 270))),        # 9
)
ZERO_GLYPH = FONT[0]

# Slave: rotationToSteps truncates toward zero at STEPS = 360 * 12 per turn.
STEPS_PER_DEGREE = 12


def wrap(deg: float) -> float:
    """Wrap an angle difference into (-180, 180]."""
    r = (deg + 180.0) % 360.0 - 180.0
    return 180.0 if r == -180.0 else r


def norm360(deg: float) -> float:
    return deg % 360.0


def all_hands():
    for row in range(ROWS):
        for col in range(COLS):
            for hand in range(HANDS):
                yield col, row, hand


def digit_of(col: int, row: int) -> tuple[int, int, int]:
    """(col,row) -> (digit 0..3, k 0 = left clock of the digit, glyph row 0..2)."""
    return (row // 3) * 2 + col // 2, col % 2, row % 3


def to_slave_index(col: int, row: int, hand: int) -> tuple[int, int]:
    """(col,row,hand) -> (slave 1|2, index 0..23 into the POS line)."""
    _check(col, row, hand)
    return col // 2 + 1, row * 4 + (col % 2) * 2 + hand


def from_slave_index(slave: int, index: int) -> tuple[int, int, int]:
    board, motor = divmod(index, 4)
    k, hand = divmod(motor, 2)
    return (slave - 1) * 2 + k, board, hand


def to_finetune(col: int, row: int, hand: int) -> tuple[int, int, int]:
    """(col,row,hand) -> (R, C, L) as the Master parses FINETUNE=R,C,L,D."""
    _check(col, row, hand)
    return row, col, hand


def finetune_command(col: int, row: int, hand: int, delta_deg: float) -> str:
    r, c, l = to_finetune(col, row, hand)
    return "FINETUNE=%d,%d,%d,%+.2f" % (r, c, l, delta_deg)


def quantize_delta(delta_deg: float) -> float:
    """What the slave will actually move: int(D/360*STEPS) steps, truncated toward 0."""
    steps = int(delta_deg * STEPS_PER_DEGREE)
    return steps / STEPS_PER_DEGREE


def time_pose(hhmm: str) -> dict[tuple[int, int, int], float]:
    """Expected angles while the face shows the 4 digits of `hhmm` (as SETTIME does)."""
    if len(hhmm) != 4 or not hhmm.isdigit():
        raise ValueError("time must be 4 digits, got %r" % hhmm)
    out = {}
    for col, row, hand in all_hands():
        digit, k, grow = digit_of(col, row)
        out[(col, row, hand)] = float(FONT[int(hhmm[digit])][grow][k][hand])
    return out


def zero_pose() -> dict[tuple[int, int, int], float]:
    """Expected angles in the SETZERO pose (every digit shows 0)."""
    return time_pose("0000")


def uniform_pose(hand_a: float, hand_b: float) -> dict[tuple[int, int, int], float]:
    """Expected angles when every clock shows hand A at `hand_a` and hand B at `hand_b`."""
    return {key: float(hand_b if key[2] else hand_a) for key in all_hands()}


def parse_pos_lines(text: str) -> dict[tuple[int, int, int], float]:
    """Parse `POS 1 a0,...,a23` / `POS 2 ...` lines (telnet output) into angles."""
    out = {}
    for line in text.splitlines():
        line = line.strip()
        if not line.startswith("POS "):
            continue
        parts = line.split(None, 2)
        if len(parts) < 3:
            continue
        slave = int(parts[1])
        values = [float(v) for v in parts[2].split(",")]
        if slave not in (1, 2) or len(values) != 24:
            raise ValueError("bad POS line: %r" % line)
        for index, angle in enumerate(values):
            out[from_slave_index(slave, index)] = norm360(angle)
    return out


def _check(col, row, hand):
    if not (0 <= col < COLS and 0 <= row < ROWS and 0 <= hand < HANDS):
        raise ValueError("bad hand (%r,%r,%r)" % (col, row, hand))
