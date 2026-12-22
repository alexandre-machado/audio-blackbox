package cc.machado.audioblackbox.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the two structural contracts issue #221 fixed, by reading the screen sources directly
 * rather than composing them. This repo deliberately has no Robolectric/Compose-test JVM tier (see
 * [cc.machado.audioblackbox.ui.CompactHarnessApp] and `ScreenLayoutTest`'s class doc) -- real
 * layout/measurement/rendered-colour questions belong to the instrumented, emulator-backed tier
 * this repo reserves for that (`ScreenLayoutTest`, extended for both of these same contracts). A
 * mechanical source check is what lets a fast, deterministic version of each contract run in the
 * `testDebugUnitTest` gate as well, without a device.
 *
 * Regression test for issue #221 -- verified to fail against the pre-fix source and pass after:
 * - Gallery previously nested its own `Scaffold`/`TopAppBar` inside the app's single outer
 *   `Scaffold` (`AppScaffold.kt`), a real violation of the one-`Scaffold` rule documented on
 *   `SettingsScreen.kt` (issues #73/#78).
 * - Every card-level primary CTA button (Save, forward-recording start/stop, Settings Apply) must
 *   share one colour, so none of them can drift back to the wallpaper-derived dynamic colour the
 *   others override away from.
 *
 * Issue #543 restated the second bullet for the v3 dashboard: Save is the only brand-orange
 * control; Live is a neutral key and the engine switch uses state colours.
 * [saveOwnsBrandOrangeAndTheSwitchAndLiveKeyDoNot] checks that role split in the source.
 */
class ScreenSourceContractTest {

    private fun resolveFile(path: String): File {
        val direct = File(path)
        if (direct.isFile) return direct
        val fromModuleParent = File("app", path)
        if (fromModuleParent.isFile) return fromModuleParent
        return direct
    }

    private fun readSource(relativePath: String): String {
        val file = resolveFile(relativePath)
        assertTrue("expected source file to exist at ${file.absolutePath}", file.isFile)
        return file.readText()
    }

    @Test
    fun galleryScreenDoesNotHostItsOwnScaffold() {
        val source = readSource("src/main/java/cc/machado/audioblackbox/ui/gallery/GalleryScreen.kt")
        assertFalse(
            "GalleryScreen.kt must not import material3.Scaffold -- it consumes AppScaffold's " +
                "single outer Scaffold instead (issues #73/#78, #221)",
            source.contains("import androidx.compose.material3.Scaffold"),
        )
        assertFalse(
            "GalleryScreen.kt must not construct its own Scaffold(...)",
            Regex("""\bScaffold\s*\(""").containsMatchIn(source),
        )
        assertFalse(
            "GalleryScreen.kt must not import material3.TopAppBar -- the app uses the shared " +
                "44dp badge header row instead (issue #221)",
            source.contains("import androidx.compose.material3.TopAppBar"),
        )
    }

    /**
     * Oracle (issue #543 replaces the #335 shared-primitive check): the card-level primary CTA is
     * the one place that owns the brand orange. Fails if the Save face stops using [FlightOrange],
     * and fails if the Live key or the engine switch borrow it -- state colours (green/amber) belong
     * to the switch, a neutral key to Live (AGENTS.md §5 semantic colour-role rules).
     */
    @Test
    fun saveOwnsBrandOrangeAndTheSwitchAndLiveKeyDoNot() {
        val controls = readSource("src/main/java/cc/machado/audioblackbox/ui/dashboard/DashboardControls.kt")
        fun body(name: String): String {
            val start = controls.indexOf("internal fun $name(")
            assertTrue("$name not found in DashboardControls.kt", start >= 0)
            val next = Regex("""\n(/\*\*|@Composable)""").find(controls, start)?.range?.first ?: controls.length
            return controls.substring(start, next)
        }
        assertTrue(
            "SaveHazardButton's face must be FlightOrange when armed",
            body("SaveHazardButton").contains("if (armed) FlightOrange"),
        )
        assertFalse(
            "EngineKeySwitch must use state colours only, never the brand orange",
            body("EngineKeySwitch").contains("FlightOrange"),
        )
        val live = body("LiveKeyButton")
        assertTrue(
            "LiveKeyButton's face must be the neutral raised panel colour (orange is only its lamp)",
            live.contains("color = CockpitPanelRaised"),
        )
        assertFalse(
            "LiveKeyButton must not paint its face with the brand orange",
            Regex("""Surface\([^)]*color\s*=\s*FlightOrange""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(live),
        )
    }
}
