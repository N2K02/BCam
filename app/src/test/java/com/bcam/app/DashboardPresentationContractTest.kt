package com.bcam.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DashboardPresentationContractTest {
    private fun source(name: String): String = listOf(
        File("app/src/main/java/com/bcam/app/$name"),
        File("src/main/java/com/bcam/app/$name")
    ).first { it.isFile }.readText()

    @Test fun recorderUsesSharedThemeAndActualPhase() {
        val home = source("BCamHome.kt")
        val screen = source("BCamComposeUi.kt")
        assertTrue(screen.contains("N2K02DashboardTheme(coolDarkPalette = true)"))
        assertTrue(home.contains("status = HomeText.title(status.phase)"))
        assertTrue(home.contains("HomeText.clock(elapsed)"))
        assertTrue(home.contains("remainingMs?.let(HomeText::space)"))
        assertTrue(home.contains("LocalDensity.current.fontScale >= 1.3f"))
        assertTrue(home.contains("heightIn(min = 48.dp)"))
        assertTrue(home.contains("onClick = if (paused) onResume else onPause"))
        assertTrue(home.contains("onClick = onStop, enabled = !saving"))
        assertTrue(home.contains("Opening Settings stops and saves the recording."))
        assertFalse(home.contains("NavigationBar("))
    }

    @Test fun sharedDashboardUsesVerifiedThemeArtifact() {
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .first { it.isFile }.readText()
        assertTrue(gradle.contains("0.1.0-exp-bbf520932885"))
        assertTrue(gradle.contains("strictly(themeVersion)"))
        assertTrue(gradle.contains("dcb9757972cdc9c35683446157456371b9269a3ceb307e1c4f830e2b3878b812"))
        assertTrue(gradle.contains("Triple(\"theme\", themeVersion, verifiedThemeSha256)"))
    }

    @Test fun systemStatusIconsFollowOpaqueDashboardBackgroundOnly() {
        val screen = source("BCamComposeUi.kt")
        assertTrue(screen.contains("MaterialTheme.colorScheme.background.luminance() > 0.5f"))
        assertTrue(screen.contains("LaunchedEffect(activity, lightStatusIconsBackground, lightNavigationIconsBackground)"))
        assertTrue(screen.contains(".isAppearanceLightStatusBars = lightStatusIconsBackground"))
        assertTrue(screen.contains(".isAppearanceLightNavigationBars = lightNavigationIconsBackground"))
        assertTrue(screen.contains("MaterialTheme.colorScheme.surfaceContainer.luminance() > 0.5f"))
        assertFalse(source("MainActivity.kt").contains("isAppearanceLightStatusBars"))
        assertFalse(screen.contains("enableEdgeToEdge("))
    }
    @Test fun appChromeUsesSharedNeutralRolesWithoutOverlayChanges() {
        val screen = source("BCamComposeUi.kt")
        assertTrue(screen.contains("containerColor = MaterialTheme.colorScheme.background"))
        assertTrue(screen.contains("scrolledContainerColor = if (lightStatusIconsBackground) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface"))
        assertTrue(screen.contains("NavigationBar(containerColor = if (lightStatusIconsBackground) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp)"))
    }
}
