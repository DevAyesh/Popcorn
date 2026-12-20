package io.github.devayesh.popcorn

internal enum class OnboardingEntry { Welcome, Folder, Tmdb, Completed }

/** An explicit in-progress step takes precedence over preferences created during that very flow. */
internal fun resolveOnboardingEntry(stored: String?, existingPreferences: Boolean, previousInstall: Boolean): OnboardingEntry =
    when (stored) {
        "done" -> OnboardingEntry.Completed
        "welcome" -> OnboardingEntry.Welcome
        "folder" -> OnboardingEntry.Folder
        "tmdb" -> OnboardingEntry.Tmdb
        else -> if (existingPreferences || previousInstall) OnboardingEntry.Completed else OnboardingEntry.Welcome
    }
