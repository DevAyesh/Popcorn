import unittest

from player_overlay_qa import Frame, _samples, compare_pixels


class PlayerOverlayPixelsTest(unittest.TestCase):
    def setUp(self):
        self.size = 120
        self.base = bytes((180, 120, 80)) * (self.size ** 2)
        self.frame = self.as_frame(self.base)
        self.mask = ((.40, .40, .60, .60),)
        self.samples = _samples(self.mask)

    def as_frame(self, pixels):
        return Frame(self.size, self.size, pixels, 3)

    def test_local_control_changes_are_ignored(self):
        changed = bytearray(self.base)
        for y in range(49, 70):
            for x in range(49, 70):
                start = 3 * (y * self.size + x)
                changed[start:start + 3] = (255, 255, 255)
        bands = compare_pixels(self.frame, self.as_frame(changed), self.samples, 2, .002)
        self.assertTrue(all(band["p99_max_channel_delta"] == 0 for band in bands.values()))

    def test_inset_top_and_bottom_dimming_are_not_masked(self):
        for band, rows in (("top", range(12, 21)), ("bottom", range(99, 112))):
            with self.subTest(band=band):
                changed = bytearray(self.base)
                for y in rows:
                    for x in range(20, 100):
                        start = 3 * (y * self.size + x)
                        changed[start:start + 3] = (110, 72, 48)
                with self.assertRaisesRegex(RuntimeError, f"in the {band} band"):
                    compare_pixels(self.frame, self.as_frame(changed), self.samples, 2, .002)

    def test_full_video_flashing_cannot_pass(self):
        with self.assertRaisesRegex(RuntimeError, "Video changed"):
            compare_pixels(self.frame, self.as_frame(bytes(len(self.base))), self.samples, 9, .025)


if __name__ == "__main__":
    unittest.main()
