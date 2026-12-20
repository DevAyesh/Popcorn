# Popcorn Android library and playback refinements

Draft PR #8 continues on the existing Android branch. Prior Signature Motion
results are separate from this follow-up and are preserved in
[the signature motion report](signature-motion.md).

## Navigation and search

- Previous emulator footage showed a cell-shaped press overlay behind the dock's
  connected red indicator. The clickable cells inherited the ambient indication
  inside rectangular bounds. They now use an explicit interaction source and
  press only the icon; a rounded outline shows keyboard focus. Tab semantics,
  haptics and the single retargetable red indicator remain.
- Simultaneous content fade-in/fade-out let two sets of text render in the same
  frame. The dock remains stationary. Its content slot fades the old page out
  before mounting the next, with a solid background and direction-aware short
  movement. Each tab's saved UI state remains available.
- Lens Reveal uses the search icon's measured position and a radius that reaches
  the farthest corner. It reveals one dedicated search surface, keeps the
  previous destination mounted, requests the keyboard after opening, and
  reverses on Back. The device animator scale applies. Recent searches are local:
  only submitted or opened queries are kept, and the history can be cleared.

## Validation

New behavior must be verified on a disposable Android emulator. Earlier build
and screen evidence does not establish that this follow-up passes. Any remaining
runtime limitations belong in the current PR and accompanying QA report.
