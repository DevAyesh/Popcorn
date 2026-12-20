# Android offline performance A/B

The benchmark compares the stock build at `b3d656ecf9a444dd062774a45419ec3232fb1c39` with a candidate on the **same disposable Pixel 6 API 34 emulator**. It uses the real Android folder picker, ordinary release APKs, and real gestures without adding a benchmark dependency to the app. Do not run it on a phone, a personal emulator, or an emulator already containing Popcorn.

## Run

1. Build both source revisions with `:app:assembleRelease` using the same JDK, Android SDK, Gradle and host. Use release APKs that are signed by an authorized **test** key, not a production key or an existing user's debug signing identity. Use the same key for both where practical, record whether R8/resource shrinking differs, and keep signing material private. The benchmark rejects debuggable packages after installation.
2. Start one fresh portrait Pixel 6 Android 14 (API 34, Google APIs) AVD with English UI, default font scale, and fixed display settings. Reserve at least 3 GB host and emulator free space. Keep the emulator hardware acceleration, CPU, memory and display settings unchanged. Leave its Wi-Fi off; the runner also enters airplane mode and does not configure TMDB.
3. Make FFmpeg with libx264, Python 3.11+, and adb available on the host. Run with absolute paths:

   ```bash
   python3 android/tools/perf_bench.py \
     --serial emulator-5554 --confirm-disposable-emulator \
     --baseline-apk /tmp/popcorn-before-signed.apk --baseline-ref b3d656ecf9a444dd062774a45419ec3232fb1c39 \
     --candidate-apk /tmp/popcorn-after-signed.apk --candidate-ref FULL_CANDIDATE_COMMIT \
     --output /tmp/popcorn-perf-results
   ```

   Use `--datasets 50 --iterations 1 --launch-samples 1 --scroll-samples 2` for a wiring check only. Use the defaults for comparisons (50, 500, and 2,000 files; three independent fresh-install trials per build and dataset, with the order reversed every second trial). Add `--record` for separate Movie, TV, and episode scrolling recordings; the measured gestures never overlap with recording. For an optional GitHub Actions job, run this command after obtaining both signed release artifacts in one hardware-accelerated emulator job, set a timeout appropriate to the dataset, and upload the report directory even on failure. Avoid running benchmark arms concurrently.

The fixture generator encodes short moving test videos at 360p, 720p and 1080p (H.264 with AAC). It copies them to distinct files, not hard links, in a fixture-only Downloads folder. Both APKs see the same paths and media. The 500- and 2,000-file fixtures include one series with 200 episodes in two seasons, plus other movies and shows. The 50-file fixture has 18 episodes in its main series; its short TV and episode collections are not used for scrolling metrics because they may fit on screen. The runner verifies the actual SAF media count and expects visible fixture labels to change in both scroll directions. It refuses an existing Popcorn installation, uninstalls its own APK after each arm and cleans up the temporary corpus.

## Interpret and compare

`report.json` records artifact hashes/sizes, launcher states, emulator configuration, video fixture hashes, per-trial results and completion status. Compare before/after within the same dataset and journey. Retain all raw `framestats`, `meminfo`, and launch outputs. If a run fails, inspect its failure screenshot and the last UI hierarchy; incomplete runs do not establish comparative performance.

| Output | Meaning and limit |
|---|---|
| HWUI duration P50/P90/P95/P99 | `FrameCompleted − IntendedVsync` for valid recent frames; not CPU duration or final display latency. The runner resets gfxinfo before each short swipe sample to limit recent-buffer truncation. |
| Deadline overrun P50/P90/P95/P99 and miss percentage | `FrameCompleted − FrameDeadline` when that deadline was supplied by Android; positive values are HWUI deadline misses in the sampled window. This is not a SurfaceFlinger jank rate, a Macrobenchmark `frameOverrunMs` result, or a physical-device estimate. |
| Launch samples | `am start -W` total and Android-reported launch state; process-cold forces the process to stop (OS disk cache is not cleared). Background resume is recorded separately and may be hot; it is not necessarily a warm activity recreation. Zero/unavailable totals are not treated as 0 ms. This does not isolate logo hold or time to fully drawn. |
| Memory | Boundary PSS snapshots for total, Java heap and native heap after forward/reverse journeys, not peak memory, Java heap allocation size, or leak detection. |
| Picker/search probes | Wall time from opening the picker to verified counts, or typing a query to a visible result. Includes interaction and UIAutomator overhead; not scanner/query CPU time. |
| Reverse browsing | Revisits previously rendered rows. It does not prove a memory/disk cache hit without a trustworthy internal cache counter. |

Links: [Android gfxinfo](https://developer.android.com/tools/dumpsys#Gfxinfo), [startup measurements](https://developer.android.com/topic/performance/issues/launch-time#how-to-measure), [Macrobenchmark metrics](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics), [measuring app performance](https://developer.android.com/topic/performance/measuring-performance).

This corpus is deliberately synthetic. It exercises genuine frame extraction and storage without personal videos, but it is not representative of every SD-card/provider, long GOP, bitrate, 4K, or codec. It does not measure online TMDB requests, scan-under-scroll concurrency, thermal or low-memory recovery, repeat player lifecycle, precise animation timing, baseline profile effectiveness, or physical-device jank. Use a release-like Macrobenchmark + Perfetto run on a supported physical device for those claims; do not fill unavailable metrics with estimates.

Host-only checks: `python3 android/tools/perf_bench_test.py`. Device execution and before/after measurements were not available when this harness was added.
