# Android TMDB catalog matching

Popcorn indexes local media independently of network metadata. Movies are
identified locally by a document URI. A series lookup is scoped to its local
folder identity (or to its root/parent and cleaned title when no named series
folder exists). The only title sent automatically is the cleaned search text;
Popcorn does not send SAF document IDs, directory paths, or URI-based history.

## Catalog flow

- Match an exact normalized title or original title and, when confidently
  known, the original first-air/release year. Results tied on that evidence are
  left unmatched rather than choosing a popular result.
- Find movies or shows through [movie search](https://developer.themoviedb.org/reference/search-movie)
  and [TV search](https://developer.themoviedb.org/reference/search-tv).
- Keep [movie](https://developer.themoviedb.org/reference/movie-details),
  [series](https://developer.themoviedb.org/reference/tv-series-details),
  [season](https://developer.themoviedb.org/reference/tv-season-details),
  and [episode details](https://developer.themoviedb.org/reference/tv-episode-details)
  independently keyed by catalog ID, language, and applicable season/episode
  numbers. Validate response identifiers before assigning metadata.
- Use season response episode summaries for visible rows, when available.
  Episode Details uses the exact episode endpoint and its own IMDb ID; no
  series score, summary, IMDb link, or still substitutes for missing episode data.
  The season selector lists only seasons with local content, and rows can only
  play local files.

## Fix match and offline behavior

From movie or series Details, choose **Fix match**, search for a title, and
inspect the actual TMDB candidates and their release years/posters. Confirm one
explicitly or reset the manual match to automatic resolution. For an unnamed
season root, the group can be matched without inventing an accessible parent.
Manual choices are stored separately from the disposable cache and take
precedence over automatic lookup. URI playback history is unchanged.

The v3 cache deliberately ignores older filename-only episode records. A scoped
lookup points to a resolved ID; fresh positive entries last 24 hours. Stale
verified entries may be reused during connectivity errors. A bounded serial
worker deduplicates visible requests and reuses season responses. HTTP 429
observes a bounded `Retry-After` and does not block the UI; see
[TMDB rate limiting](https://developer.themoviedb.org/docs/rate-limiting).
No live credentials are required for the cache-seeded Android fixtures.

This does not claim live account verification. Local media remains playable
when the network, API key, or catalog match is unavailable.
