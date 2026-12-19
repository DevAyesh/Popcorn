# Popcorn 3 · Cinematic editorial research

## Decision

**Build the editorial direction (B), with A's artwork composition and C's
focused interaction feedback.** Home should answer what to play and what can
be resumed, rather than explain that Popcorn scans files. Put the feature's
title, episode line and actions in the artwork composition, use a short wordmark
bar, and give one resumable title a full-width split row. Reserve movie-style
poster density for the dedicated Movies and TV destinations. Make selection
local to the icon/label, not an entire pink navigation cell.

The separately delivered design study compares identical, fictional
media in both themes. Its imagery and interface were authored for this study;
they are not screen captures, production metadata, or bundled media.

| Study | Strength | Tradeoff | Decision |
|---|---|---|---|
| A · Wide Frame | Strongest initial artwork impact, actions visually part of the hero | Full-bleed art competes with toolbar/contrast and pushes library content down; less tolerant of long localized titles | Borrow cohesive art and caption, not a transparent toolbar |
| B · The Edit | Compact header; clear title, reading order, one-tap resume, visible beginning of the shelf | Needs a clear tonal fallback when there is no backdrop | Adopt: one primary action, stable content insets, light and dark surfaces |
| C · Playful Control | Distinct, focused selected/pressed states, clearer secondary controls | Several expressive shapes in one viewport can make the UI busy | Borrow press feedback and compact indicator; avoid playful surface proliferation |

Use the horizontal artwork in the detail hero without mirroring the exact
desktop layout. Do not animate artwork continuously for visual impact. An
enlarged or reduced-motion layout should not depend on the interaction to make
information visible. If overlaid copy becomes too tall, grow the feature
composition or switch to a legible tonal caption; don't hide actions. At
expanded width, use a compact rail and clamp readable content; never stretch
poster proportions across a tablet.

## Popcorn evidence

- **Android current state**: [run 50528241495](https://github.com/DevAyesh/Popcorn/actions/runs/50528241495),
  artifact [17325708842](https://github.com/DevAyesh/Popcorn/actions/runs/50528241495/artifacts/17325708842),
  exact commit `a83314eda1bb7a282daba1bab53e3e50255b7c93`. Visually inspected
  `after-03-home-dark.png` and `after-04-home-light.png`. The screenshots
  support removing the permanent device-storage line and the featured chip,
  joining the disconnected art/title/action blocks, parsing episode text for
  presentation, changing the half-empty one-item resume row, and replacing
  the full-cell selected tint. These are synthetic QA videos; no conclusion
  about real TMDB quality is made from their image sharpness. The run has real
  same-signer upgrade/search/cache evidence but its whole emulator test did
  not pass. A screenshot is not playback verification.
- **Desktop**: read the root README, [API boundary](../../docs/API.md),
  [index](../../ui/index.html), [tokens](../../ui/css/tokens.css),
  [base](../../ui/css/base.css), [library](../../ui/css/library.css),
  [detail and settings](../../ui/css/screens.css), [player](../../ui/css/player.css),
  and `ui/js/views` / `ui/js/components`. Mac is a web UI over Tauri/Rust,
  not the Android storage or playback architecture. Film Noir combines red
  primary action with readable editorial text; the desktop hero/shows use
  artwork under a controlled treatment, and player controls recede from video.
  Neither the Condensed desktop font stack nor desktop-size hero scale should
  be copied to a handset.
- Inspected desktop screenshots:
  [Home dark](../../docs/images/home-dark.webp) and
  [Home light](../../docs/images/home-light.webp);
  [Movies](../../docs/images/movies.webp);
  [movie details](../../docs/images/movie-details.webp);
  [show details](../../docs/images/show-details.webp);
  [episodes](../../docs/images/episodes-light.webp);
  [search](../../docs/images/search.webp); and
  [player](../../docs/images/player.webp). Adopt the separation of browse,
  title details and playback. Keep an honest recent/resume section, a clear
  text hierarchy and dark player chrome. Leave desktop code, assets and poster
  composition untouched.

## Official guidance and implementation references

| Source consulted | Applicable finding / decision |
|---|---|
| [Compose](https://developer.android.com/compose) and [incremental migration](https://developer.android.com/develop/ui/compose/migrate/strategy) | Build full new presentation destinations where possible; coexist with Views while keeping a single owner for playback and saved data. Use stable app state and lifecycle-aware collection, not a second media player created by a composable. |
| [Shared elements](https://developer.android.com/develop/ui/compose/animation/shared-elements) | Shared bounds/element need compatible layouts and stable matched identifiers; don't fake a match across a View boundary. Prefer a bounded entry/exit without a shared element until both endpoint lifecycles have device coverage. |
| [Mobile design](https://developer.android.com/design/ui/mobile), [edge-to-edge](https://developer.android.com/design/ui/mobile/guides/layout-and-content/edge-to-edge), [Android splash](https://developer.android.com/develop/ui/views/launch/splash-screen) | Let system insets protect controls and keyboard, supply minimum 48dp targets, and retain one platform-led starting window rather than a blocking splash activity. Motion is optional and meaningful. |
| [Google Design Expressive research](https://design.google/library/expressive-material-design-google-research), [Material 3](https://m3.material.io/) | Use scale, differentiation, and clear grouping, not decorative gradients or arbitrary rounded shapes. One red primary action and one identifiable focused/selected state matter more than applying every expressive component. |
| [Compose samples](https://github.com/android/compose-samples) · Jetsnack / Jetcaster / Reply | Jetsnack is a useful custom-design-system and art transition reference; Jetcaster is useful for ordering media and transient now-playing controls; Reply is an adaptive nav/layout reference; none supplies this app’s layout, assets, or dependencies. |
| [Now in Android](https://github.com/android/nowinandroid) | Follow unidirectional state and screenshot test ideas, but avoid mirroring its module count in a small app; take snapshots at agreed widths, both themes and large font. |
| [Next Player](https://github.com/anilbeesetti/nextplayer) · [Media3](https://github.com/androidx/media) · [Media3 surface guidance](https://developer.android.com/media/media3/ui/surface) | Use center play/seek controls, clear track actions, and a dark player. Treat surface ownership, portrait/landscape and playback history as regression boundaries during migration. Gesture actions need visible/talkback alternatives. |
| [Tivi](https://github.com/chrisbanes/tivi) | Archived UI/architecture reference for series navigation only; do not inherit versions or an account requirement. |
| [Coil](https://coil-kt.github.io/coil/compose/) | Constraint-aware image sizing and cancellation are worth following. Preserve existing deduped metadata and frame extraction; don't run a duplicate network pipeline to add an image API. |
| [Rive Android](https://github.com/rive-app/rive-android) | Evaluated as an animation runtime, not adopted: a native starting-window timeline and restrained Compose transitions don't justify another engine and asset pipeline. |

Production practices were reviewed through these public official pages (not
installed or signed-in app sessions):

- [Infuse scanning/indexing](https://support.firecore.com/hc/en-us/articles/27862264977047-Library-Scanning-Indexing)
  and [artwork choices](https://support.firecore.com/hc/en-us/articles/4405042929559-Overriding-Artwork-and-Metadata):
  browsing and art enrichment are distinct operations. Preserve offline
  playback and accept missing art gracefully rather than force a full scan.
- [Netflix mobile layout](https://help.netflix.com/en/node/575087423404644),
  [Apple TV Home](https://support.apple.com/en-gb/guide/iphone/iphbf1137ac0/ios),
  [Disney+ watchlist/resume](https://help.disneyplus.com/article/disneyplus-managing-watchlist),
  and [Plex mobile navigation](https://support.plex.tv/articles/navigating-the-mobile-apps/):
  prioritize quick return to in-progress media and clear destinations;
  don't import account promotion, feeds, or invented recommendations.
- [Letterboxd apps](https://letterboxd.com/apps/),
  [Spotify sort and filter](https://support.spotify.com/lc/article/sort-and-filter/),
  [YouTube Music browse/search](https://support.google.com/youtubemusic/answer/13401025?hl=en),
  and [Google TV mobile guide](https://support.google.com/googletv/answer/10066945):
  library controls should be discoverable but subordinate to artwork;
  retain a selected order and keep search focused on local media. Use
  `Recently modified` unless the storage layer actually tracks an addition date.

**Access limits:** Mobbin's public landing page was accessible, but its
authenticated screens were not inspected. Refero opened without readable
examples; Page Flows, Screenlane, and Figma Community did not expose readable
flows in this browsing session. The Material 3 site required JavaScript in
the text reader; decisions are anchored in Google's separately accessible
Expressive research and Android documentation. The generic animation URL
could not be read, so specific shared-element guidance was consulted. No
licensed production screenshots are bundled; references above are links.

## Preservation checklist for regression QA

Check this list against the candidate; “preserve” is a requirement, not a
claim that the checks have run.

- [ ] Same app ID, same signer for the controlled upgrade, no writes to the user’s media.
- [ ] Existing `popcorn` preferences and persisted SAF folder grant survive an upgrade.
- [ ] Local recursive scanning, movie discovery, regular and special episodes, and unrecognized filenames still accessible.
- [ ] Stable resume/duration/watched keys for the same local URI; repeatably update Continue Watching.
- [ ] Offline playback uses the same Media3 lifecycle; release once, rotate and resume, fullscreen and Back, scrubbing/options and tracks if present.
- [ ] Local video frame and optional metadata cache do not show stale recycled art. Clean titles and exact episode coordinates used; no secret appears in screenshots, fixtures, or logs.
- [ ] Movie IMDb links and TMDB scores retain correct attribution; a TV episode uses its own score when available, never an inferred series average.
- [ ] Preserve explicit Light/Dark/Follow system selection; support no-motion startup and keep dark chrome confined to playback where appropriate.
- [ ] Search, sort, independently retained tab scroll state, episode drill-down, and Back from player/details remain usable without TMDB.
- [ ] Verify keyboard, font scaling, contrast, selected role, insets and portrait/landscape/rail at each actually tested width; note device coverage gaps.
- [ ] Inspect real before/after evidence and label synthetic media. Do not imply live TMDB, physical refresh-rate benchmarks, or untouched platform testing without evidence.
- [ ] Keep desktop and upstream code untouched. Compose changes are scoped to Android on the new fork branch.

## Color contrast preflight

The ratios below are calculated from the proposed solid token pairs (not emulator pixel measurements):

| Text / surface | Ratio |
|---|---:|
| `#F8F8FA` / `#0C0C0E` | 18.42:1 |
| `#A6A6B0` / `#222226` | 6.57:1 |
| `#121216` / `#FAFAFB` | 17.91:1 |
| `#666671` / `#F0F0F3` | 4.98:1 |
| `#FFFFFF` / `#F04450` | 3.72:1 |
| `#FFFFFF` / `#C91F32` | 5.64:1 |
| `#FFFFFF` / `#C2233B` | 5.84:1 |

Keep the dark brand red as a marker or use an accessible pairing, not
as a fill for white normal-sized labels; the deeper red tested above is
appropriate for the CTA. A hero scrim must hold contrast over bright source
art; when that cannot be guaranteed, place copy on an opaque tonal surface.
