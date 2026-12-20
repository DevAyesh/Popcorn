# Local series controls

- The season button opens a modal bottom sheet with only available local seasons. Specials use season zero; missing seasons are not created. The list and grid both sort using the local episode order. The current season survives layout changes and opening/returning from an episode or the player.
- List and grid share local artwork and per-episode metadata, progress, playback, and watched actions. The grid never uses onboarding artwork. The preference is library-wide and survives relaunch; switching views retains the first visible episode when the viewport starts inside the episode list.
- On a movie or individual episode, the watched check acts on that URI only. On a series or season, the watched-status dialog states the affected set before any change. Cancelling makes no changes. Like desktop, a manual decision resets the affected resume position; other URI history and durations are preserved.
- Completion is sticky at 90% (or actual end), matching desktop. A manual edit increments a per-URI revision so a stale playback session cannot immediately undo it. A subsequent real playback session can mark a manually unwatched file watched by reaching completion again.
- Episode layouts, progress and watched status use the existing local preferences and are independent of the TMDB match, artwork cache, and network.
