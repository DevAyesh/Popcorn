package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingEntryTest {
    @Test fun freshOpensWelcomeAndLegacyInstallsSkip() {
        assertEquals(OnboardingEntry.Welcome, resolveOnboardingEntry(null, false, false))
        assertEquals(OnboardingEntry.Completed, resolveOnboardingEntry(null, true, false))
        assertEquals(OnboardingEntry.Completed, resolveOnboardingEntry(null, false, true))
    }

    @Test fun partialStateSurvivesFolderPreferenceAndActivityRestart() {
        assertEquals(OnboardingEntry.Folder, resolveOnboardingEntry("folder", true, false))
        assertEquals(OnboardingEntry.Tmdb, resolveOnboardingEntry("tmdb", true, true))
        assertEquals(OnboardingEntry.Completed, resolveOnboardingEntry("done", false, false))
    }
}
