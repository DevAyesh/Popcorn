"""Host-only tests for the deterministic benchmark inputs and parsers."""
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import perf_bench as bench


class PerfBenchTests(unittest.TestCase):
    def test_dataset_mixes_exact_counts_and_real_seasons(self):
        for count in bench.DATASETS:
            names, movies, long_show = bench.fixtures(count)
            self.assertEqual(count, len(set(names)))
            self.assertEqual(movies, sum("/" not in name for name in names))
            for season in (1, 2):
                self.assertEqual(long_show // 2, sum(name.startswith(
                    f"{bench.MAIN_SHOW}/Season {season}/") for name in names))

    def test_parse_frame_window_flags_deadlines_and_duplicates(self):
        text = """Arbitrary stats
---PROFILEDATA---
Flags,FrameTimelineVsyncId,IntendedVsync,FrameDeadline,FrameCompleted,
0,123,1000000000,1016666667,1015333333,
1,124,1050000000,1066666667,1080000000,
0,125,1100000000,1116666667,1120000000,
0,126,1120000000,1140000000,9223372036854775807,
0,127,1150000000,0,1160000000,
---PROFILEDATA---
---PROFILEDATA---
Flags,IntendedVsync,FrameCompleted,
0,1000000000,1015333333,
0,1200000000,1212000000,
---PROFILEDATA---
"""
        duration, overrun = bench.parse_framestats(text)
        self.assertEqual([15.333333, 20, 10, 12], duration)
        self.assertEqual([-1.333334, 3.333333], overrun)

    def test_unrecognized_or_empty_frames_are_not_zero_duration(self):
        self.assertEqual(([], []), bench.parse_framestats("Unrecognized report"))
        self.assertEqual({"p50": None, "p90": None, "p95": None, "p99": None}, bench.distribution([]))
        self.assertEqual({"p50": 2, "p90": 99, "p95": 99, "p99": 99}, bench.distribution([2, 99, 1]))

    def test_meminfo_reports_pss_and_missing_values(self):
        text = """App Summary
              Java Heap:      12,345        2200
            Native Heap:        992        1000
              TOTAL PSS:      20000   TOTAL RSS:   25000       TOTAL SWAP PSS:        0
"""
        self.assertEqual({"pss_kib": 20000, "java_heap_pss_kib": 12345, "native_heap_pss_kib": 992},
                         bench.parse_meminfo(text))
        self.assertIsNone(bench.parse_meminfo("no process")["pss_kib"])

    def test_valid_startup_fields_parsed_only_by_key(self):
        self.assertEqual("COLD", bench.property_value("Status: ok\nLaunchState: COLD\nTotalTime: 1242\n", "LaunchState"))
        self.assertIsNone(bench.property_value("ThisTime: 8\n", "TotalTime"))

    def test_stage_copies_distinct_files_onto_one_saf_directory(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "source.mp4"
            source.write_bytes(b"payload")
            b = bench.Benchmark(mock.Mock(output=root, serial="test-emulator"), mock.Mock())

            def inspect_push(action, filename, remote, timeout):
                self.assertEqual("push", action)
                self.assertEqual("/sdcard/Download/PopcornBench50-test", remote)
                self.assertGreater(timeout, 0)
                folder = Path(filename)
                a = folder / "a.mp4"
                z = folder / "Series" / "Season 1" / "Episode 01.mp4"
                self.assertEqual(b"payload", z.read_bytes())
                self.assertEqual(b"payload", a.read_bytes())
                self.assertFalse(os.path.samefile(a, z))

            b.adb = mock.Mock(side_effect=inspect_push)
            remote = "/sdcard/Download/PopcornBench50-test"
            b.shell = mock.Mock(side_effect=["", "", f"{remote}/a.mp4\n{remote}/Series/Season 1/Episode 01.mp4\n"])
            with mock.patch.object(bench.time, "sleep") as sleep:
                b.stage(root, "PopcornBench50-test", [source], ["a.mp4", "Series/Season 1/Episode 01.mp4"])
            sleep.assert_called_once_with(.5)
            self.assertEqual(
                [mock.call(f"mkdir -p /sdcard/Download && test ! -e {remote}"),
                 mock.call(f"if test -d {remote}; then find {remote} -type f; fi"),
                 mock.call(f"if test -d {remote}; then find {remote} -type f; fi")],
                b.shell.call_args_list,
            )
            self.assertFalse((root / "PopcornBench50-test").exists())


if __name__ == "__main__":
    unittest.main()
