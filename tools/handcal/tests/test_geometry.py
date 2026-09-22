import unittest

from handcal import geometry as g


def master_parse(r, c, l):
    """What Master.ino does with FINETUNE=R,C,L,D (verified 2026-09-20)."""
    slave = 1 if c < 2 else 2
    board = r
    motor = (c % 2) * 2 + l
    return slave, board * 4 + motor


class GeometryTest(unittest.TestCase):
    def test_round_trip(self):
        seen = set()
        for key in g.all_hands():
            s, i = g.to_slave_index(*key)
            self.assertIn(s, (1, 2))
            self.assertTrue(0 <= i < 24)
            self.assertEqual(g.from_slave_index(s, i), key)
            seen.add((s, i))
        self.assertEqual(len(seen), 48)

    def test_finetune_agrees_with_master(self):
        for key in g.all_hands():
            self.assertEqual(master_parse(*g.to_finetune(*key)), g.to_slave_index(*key))

    def test_examples(self):
        # slave 1 = cols 0-1 (digits 0 and 2), slave 2 = cols 2-3 (digits 1 and 3); board = row
        self.assertEqual(g.to_slave_index(0, 0, 0), (1, 0))
        self.assertEqual(g.to_slave_index(1, 0, 1), (1, 3))
        self.assertEqual(g.to_slave_index(0, 5, 0), (1, 5 * 4 + 0))
        self.assertEqual(g.to_slave_index(2, 0, 0), (2, 0))
        self.assertEqual(g.to_slave_index(3, 4, 1), (2, 4 * 4 + 3))
        self.assertEqual(g.to_finetune(3, 4, 1), (4, 3, 1))
        self.assertEqual(g.finetune_command(3, 4, 1, -3.456), "FINETUNE=4,3,1,-3.46")
        self.assertEqual(g.digit_of(2, 4), (3, 0, 1))

    def test_zero_pose_matches_font(self):
        z = g.zero_pose()
        self.assertEqual((z[(0, 0, 0)], z[(0, 0, 1)]), (180, 90))
        self.assertEqual((z[(1, 0, 0)], z[(1, 0, 1)]), (180, 270))
        self.assertEqual((z[(2, 4, 0)], z[(2, 4, 1)]), (0, 180))
        self.assertEqual((z[(3, 5, 0)], z[(3, 5, 1)]), (0, 270))
        for (col, row, hand), a in z.items():      # identical for the four digits
            self.assertEqual(a, z[(col % 2, row % 3, hand)])

    def test_time_and_uniform_pose(self):
        t = g.time_pose("1637")   # the photos of 2026-09-21
        self.assertEqual((t[(0, 0, 0)], t[(0, 0, 1)]), (225, 225))   # digit 1, row 0, left clock
        self.assertEqual((t[(3, 0, 0)], t[(3, 0, 1)]), (270, 270))   # digit 6, row 0, right clock
        self.assertEqual((t[(0, 5, 0)], t[(0, 5, 1)]), (90, 90))     # digit 3, row 2, left clock
        self.assertEqual((t[(3, 5, 0)], t[(3, 5, 1)]), (0, 0))       # digit 7, row 2, right clock
        self.assertEqual((t[(3, 4, 0)], t[(3, 4, 1)]), (0, 180))     # digit 7, row 1, right clock
        self.assertEqual(g.time_pose("0000"), g.zero_pose())
        u = g.uniform_pose(90, 270)
        self.assertTrue(all(u[k] == (270 if k[2] else 90) for k in g.all_hands()))

    def test_parse_pos(self):
        z = g.zero_pose()
        lines = []
        for s in (1, 2):
            vals = [z[g.from_slave_index(s, i)] for i in range(24)]
            lines.append("POS %d %s" % (s, ",".join("%.2f" % v for v in vals)))
        text = "OK GETPOS\n" + "\n".join(lines) + "\nLOG something\n"
        self.assertEqual(g.parse_pos_lines(text), z)
        from handcal.calibrate import check_zero_pose
        self.assertEqual(check_zero_pose(z), [])
        z[(3, 1, 1)] = 175.0
        self.assertEqual(len(check_zero_pose(z)), 1)

    def test_wrap_and_quantize(self):
        self.assertEqual(g.wrap(190), -170)
        self.assertEqual(g.wrap(-190), 170)
        self.assertEqual(g.wrap(180), 180)
        self.assertEqual(g.wrap(-180), 180)
        self.assertEqual(g.wrap(0.5), 0.5)
        self.assertAlmostEqual(g.quantize_delta(2.37), 28 / 12)
        self.assertAlmostEqual(g.quantize_delta(-2.37), -28 / 12)


if __name__ == "__main__":
    unittest.main()
