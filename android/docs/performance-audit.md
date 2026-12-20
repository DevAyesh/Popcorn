# Android scrolling and package-size audit

Reference: `b3d656ecf9a444dd062774a45419ec3232fb1c39`. The [passing reference run](https://github.com/DevAyesh/Popcorn/actions/runs/50609875272) verifies correctness, not on-device frame timing. No production signing configuration or desktop code was changed.

## What the reference code did

- One native video-frame worker buffered only 24 thumbnails. Saturated requests were silently discarded even if the card stayed on screen. Composable tiles subscribed via individual Android Views and could continue decoding after remote art made their local previews unnecessary.
- Local frames had fixed decode bounds, a URI-only memory key and no disk cache. Repeated launches decoded the same files again, and a replacement at the same URI could keep an old thumbnail during that process.
- A movie or series grid tile used the full TMDB detail request, including credits and both artwork paths. Unsubscribing left queued work behind. Disk eviction sorted the directory too frequently.
- Browse grouped and sorted unrelated sections on the UI thread and repeatedly normalized filenames while searching. The scanner already performed provider queries off-main; its previous refresh kept the old library even when the user picked a different tree.
- The player already saved on lifecycle/transition boundaries and released Media3 when the app stopped outside Picture-in-Picture. Its progress runnable still refreshed hidden controls.

These are confirmed code paths. They are not a quantified ranking of the user's frame-time bottlenecks.

## Changes and safeguards

- One local thumbnail decode at a time, shared subscriptions, visible over nearby precomposition, removed obsolete demand, and no silent rejection. Active native decode may finish if cancellation is not possible; its obsolete result cannot update a replacement card.
- Measured size buckets, scaled video frames and a sized provider fallback. Memory weighs bitmap allocations, adapts to the device class, and responds to memory pressure. An atomic app-private WebP disk cache is limited by bytes and entry count. URI, timestamp, optional provider size, rendition and cache version identify each entry; unknown timestamps use bounded daily reuse. No files containing media paths or keys are uploaded.
- Cancel local video demands when the relevant remote art arrives; render the same design in Compose without a View per card. Matching, ratings and manual overrides still use the TMDB catalog. Compact cards use scoped requests; full Details keeps full metadata.
- Share a cancellable off-main browse/search index. Ordinary tab sorts are cached within a scan snapshot. Search debounces only typed nonempty lens queries and does not display out-of-date results. Preserve same-folder browsing during refresh; clear old results on folder replacement. Forward cancellation to the provider and reuse unchanged Film metadata where possible.
- Stop periodic control progress updates when playback controls are hidden. Release optimizes compiled code and shrinks resources without changing the application ID or debug signing. Media3 uses RecyclerView in controls and track UI, so its existing compatible pin remains. No additional image-loading or profiling dependency is shipped.

## Baseline size and evidence

The exact reference debug APK is **13,877,730 bytes (13.88 MB decimal)**. ZIP entry sizes below are compressed payload bytes; their total excludes container/signature overhead. Do not compare these to the outer artifact ZIP size or treat them as a download estimate.

| Metric | Reference | Candidate (use CI for actual) |
|---|---:|---|
| Debug APK | 13,877,730 B | NOT MEASURED by this document |
| Debug DEX payload | 12,242,850 B (88.22% of APK) | NOT MEASURED by this document |
| Debug resources.arsc | 731,240 B | NOT MEASURED by this document |
| Debug res/ payload | 686,422 B | NOT MEASURED by this document |
| Debug native libraries | 37,392 B | NOT MEASURED by this document |
| Debug assets | 4,093 B | NOT MEASURED by this document |
| Release APK size | NOT MEASURED | NOT MEASURED |
| Cold/warm launch; P50/P90/P95/P99 frame times; jank | NOT MEASURED | NOT MEASURED |
| Peak memory; extraction counts; hit rate; API call count | NOT MEASURED | NOT MEASURED |
| Scan duration; search response time | NOT MEASURED | NOT MEASURED |

The packaging job builds the same checkout/toolchain for size comparisons and records raw sizes and the release dependency tree. For runtime comparisons it applies the same R8 configuration to both arms and uses an ephemeral signer inside an emulator job. The public release bundle is unsigned. See [benchmark setup and limits](performance-bench.md). Emulator results do not establish physical-device smoothness, a real GC plateau or peak process memory, and socket/cache metrics need instrumented fixtures. No generated Baseline Profile is claimed without a compatible trace-generation and device benchmark run.

Reference material: [Compose performance](https://developer.android.com/develop/ui/compose/performance/bestpractices), [scaled thumbnails](https://developer.android.com/reference/android/media/MediaMetadataRetriever), [Coil sizing and scope](https://coil-kt.github.io/coil/compose/), [official macrobenchmark setup](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview), [Now in Android profiles](https://github.com/android/nowinandroid/tree/main/benchmarks), [R8 and shrinking](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization), [APK Analyzer](https://developer.android.com/studio/debug/apk-analyzer), and [package update signing requirements](https://developer.android.com/google/play/app-updates).
