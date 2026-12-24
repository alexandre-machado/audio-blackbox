package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.ENGINE_SWITCH_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.MEMORY_TIME_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.ForwardRecordingUiState
import cc.machado.audioblackbox.ui.dashboard.SAVE_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.FORWARD_START_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.FORWARD_STOP_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.theme.SCREEN_GUTTER
import cc.machado.audioblackbox.ui.theme.HEADER_BADGE_SIZE
import java.util.Locale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.absoluteValue
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp

/**
 * The screen-layout harness (issue #78), established after PR #74 shipped a floating bottom bar
 * that covered the dashboard's primary action on a real device while both merge gates approved and
 * CI stayed green -- because nothing in either test tier could see where anything was drawn.
 *
 * These are instrumented Compose UI tests rather than JVM/Robolectric ones on purpose: the defect
 * class is "a floating element covering content", which is a question about real measurement, and
 * this is the only tier that measures the same way the device does. See the PR for the full
 * argument.
 *
 * Every assertion here is the same shape -- some node's bottom edge against the floating bar's top
 * edge, taken from real measured bounds -- because that single relation is what PR #74 broke.
 * [CompactHarnessApp] explains why they run in a fixed small window instead of the emulator's
 * natural size.
 *
 * Synchronization: none of these tests sleeps, retries or polls. `performScrollTo`/`performClick`
 * and the bounds getters all go through the Compose test rule, which does not return until the
 * composition/layout has settled; the fixtures deliberately contain no indefinite animation.
 */
@RunWith(AndroidJUnit4::class)
class ScreenLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int, vararg formatArgs: Any): String =
        composeRule.activity.getString(id, *formatArgs)

    private fun localizedString(locale: Locale, id: Int, vararg formatArgs: Any): String {
        val config = Configuration(composeRule.activity.resources.configuration).apply {
            setLocale(locale)
        }
        val localizedContext = composeRule.activity.createConfigurationContext(config)
        return localizedContext.getString(id, *formatArgs)
    }

    private fun assertSaveSectionValid(locale: Locale) {
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        // Issue #335 folded the Save button into the engine card's action panel and dropped its
        // full-sentence visible label in favour of a short caption, so this is matched by its test
        // tag rather than the button's old on-screen text (which is now only its content
        // description -- see ActionPanelRow).
        val saveButtonNode = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
        saveButtonNode.performScrollTo()
        saveButtonNode.assertIsDisplayed()

        val saveButtonBounds = saveButtonNode.getUnclippedBoundsInRoot()
        assertTrue(
            "the save button is clipped off the right edge: its right edge is at ${saveButtonBounds.right}, " +
                "but root window right edge is at ${rootBounds.right}.",
            saveButtonBounds.right <= rootBounds.right,
        )
        assertTrue(
            "the save button is positioned before the left edge: its left edge is at ${saveButtonBounds.left}, " +
                "but root window left edge is at ${rootBounds.left}.",
            saveButtonBounds.left >= rootBounds.left,
        )

        // The Save button's second line (issue #543 renders it in sentence case, as designed).
        val explanationText = localizedString(locale, R.string.dashboard_panel_save_caption_no_audio)
        val explanationNode = composeRule.onNodeWithText(explanationText)
        explanationNode.performScrollTo()
        explanationNode.assertIsDisplayed()

        val explanationBounds = explanationNode.getUnclippedBoundsInRoot()
        assertTrue(
            "the explanation text is clipped off the right edge: its right edge is at ${explanationBounds.right}, " +
                "but root window right edge is at ${rootBounds.right}.",
            explanationBounds.right <= rootBounds.right,
        )
    }

    /**
     * Oracle: fails if the dashboard's primary action can come to rest inside the floating bar's
     * rectangle -- i.e. if the bar is drawn over the content area instead of the content area being
     * shrunk to exclude it. Under PR #74's pre-fix layout the scroll viewport ran the full height of
     * the window, so scrolling the Save button into view parked it under the bar; under the current
     * layout the viewport ends above the bar and it cannot.
     */
    @Test
    fun dashboardPrimaryActionIsNotObscuredByTheFloatingBottomBar() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }

        // Matched by tag, not text, since issue #335: the Save button's on-screen label is now the
        // short panel caption, not this unique full-sentence string (which survives only as its
        // content description).
        val primaryAction = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
        primaryAction.performScrollTo()
        primaryAction.assertIsDisplayed()
        primaryAction.assertClearOfBottomBar("the dashboard's primary action (Save recent audio)")
    }

    /**
     * Expressed through the last item of each screen, because that is the element a user most often
     * has to reach, but note what is actually pinned: `performScrollTo` scrolls the *minimum* needed
     * to bring a node into the scroll viewport, so a node that lands under the bar proves the
     * viewport itself extends under the bar. It does not prove the node was unreachable -- under PR
     * #74's pre-fix layout the extra bottom `contentPadding` meant scrolling further would have
     * brought it clear, which is why this is not named after reachability (PR #87 review, `@rev`).
     *
     * Oracle: fails if either screen's scroll viewport ends below the floating bar's top edge, i.e.
     * if the content area a screen scrolls within runs to the window's bottom edge with the bar
     * floating on top of it.
     */
    @Test
    fun scrollViewportOfEachScreenEndsAboveTheFloatingBottomBar() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }

        val dashboardLastItem = composeRule.onNodeWithText(string(R.string.dashboard_save_notice_dismiss))
        dashboardLastItem.performScrollTo()
        dashboardLastItem.assertIsDisplayed()
        dashboardLastItem.assertClearOfBottomBar(
            "the dashboard's last item (the save notice's OK button)",
            note = CAME_TO_REST,
        )

        settingsTab().performClick()

        // Issue #299 removed the Apply button (the screen's previous last item) along with it --
        // the Privacy card's "About" row is now the last item the screen renders.
        val settingsLastItem = composeRule.onNodeWithText(string(R.string.settings_about_title))
        settingsLastItem.performScrollTo()
        settingsLastItem.assertIsDisplayed()
        settingsLastItem.assertClearOfBottomBar("the settings screen's last item (About)", note = CAME_TO_REST)
    }

    /**
     * Oracle: fails if tapping a bar item does not swap the rendered destination (or does not
     * announce the new selection), or if the destination that appears is laid out in a content area
     * that extends underneath the bar. The content area is read as the bounds of the destination's
     * scrollable container -- the region the screen believes it owns -- which under the pre-fix
     * layout ran to the bottom of the window with the bar floating on top of it, and now stops above
     * the bar for both destinations.
     */
    @Test
    fun bothDestinationsRenderAndSwitchWithTheirContentAreaClearOfTheBottomBar() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }

        // `assertExists`, not `assertIsDisplayed`: in a 320dp-tall window most of a screen is below
        // the fold by design, and "the destination rendered" is a question about what is composed,
        // not about what happens to be on screen without scrolling.
        dashboardMarker().assertExists()
        dashboardTab().assertIsSelected()
        contentArea().assertClearOfBottomBar("the dashboard's content area")

        settingsTab().performClick()

        settingsMarker().assertExists()
        dashboardMarker().assertDoesNotExist()
        settingsTab().assertIsSelected()
        contentArea().assertClearOfBottomBar("the settings screen's content area")

        dashboardTab().performClick()

        dashboardMarker().assertExists()
        settingsMarker().assertDoesNotExist()
        dashboardTab().assertIsSelected()
        contentArea().assertClearOfBottomBar("the dashboard's content area after switching back")
    }

    /**
     * Issue #420 (owner report, 2026-09-26): the edge where content stops above the navigation bar
     * was not the same on the three screens. The bar itself is shared ([AppScaffold] hosts one
     * [FloatingBottomBar] for every destination), so its own rectangle could not differ; what
     * differed was each screen's *scroll viewport*. Dashboard and Settings put their
     * [SCREEN_GUTTER] padding inside `verticalScroll`, so their viewport runs to the bottom of the
     * content area and cards scroll right up to the bar's margin. Gallery applied the same gutter
     * outside its `LazyColumn`, so its list was clipped a further [SCREEN_GUTTER] above the bar:
     * a visibly different cut-off line, on the same bar, on one of three tabs.
     *
     * Runs all three destinations in one composition, switched through the real bar, with a
     * gallery fixture long enough to overflow [COMPACT_WINDOW_HEIGHT] so every screen really
     * scrolls (the natural-window-size trap, AGENTS.md section 2).
     *
     * Oracle: fails if the floating bar's measured rectangle differs between any two screens, or if
     * any screen's scroll viewport ends anywhere other than the bottom of the content area
     * [AppScaffold] reserves above the bar. Against pre-#420 Gallery (gutter outside the list) the
     * Gallery viewport ends [SCREEN_GUTTER] short and this fails.
     */
    @Test
    fun navigationBarBoundsAndContentCutOffMatchAcrossAllThreeScreens() {
        composeRule.setContent {
            CompactHarnessApp(Destination.DASHBOARD, galleryUiState = showcaseGalleryFixture())
        }

        val screens = listOf(
            "Dashboard" to dashboardTab(),
            "Gallery" to galleryTab(),
            "Settings" to settingsTab(),
        )
        var reference: androidx.compose.ui.unit.DpRect? = null
        for ((name, tab) in screens) {
            tab.performClick()
            tab.assertIsSelected()

            val bar = composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG).getUnclippedBoundsInRoot()
            val expected = reference ?: bar.also { reference = it }
            assertTrue(
                "the navigation bar on $name is at $bar, but on Dashboard it is at $expected: the " +
                    "bar is shared, so its bounds must be identical on every screen.",
                listOf(
                    bar.left - expected.left,
                    bar.top - expected.top,
                    bar.right - expected.right,
                    bar.bottom - expected.bottom,
                ).all { it.value.absoluteValue <= GAP_TOLERANCE_DP },
            )

            val contentBottom = contentArea().getUnclippedBoundsInRoot().bottom
            val viewportBottom = scrollViewportBottom()
            assertTrue(
                "$name's scroll viewport ends at $viewportBottom, ${bar.top - viewportBottom} above " +
                    "the navigation bar, but the content area reserved above the bar ends at " +
                    "$contentBottom (${bar.top - contentBottom} above it). Every screen must let " +
                    "its content scroll to the same edge above the bar; a gutter applied outside " +
                    "the scroll container moves that edge up on one screen only.",
                (viewportBottom - contentBottom).value.absoluteValue <= GAP_TOLERANCE_DP,
            )
        }
    }

    /**
     * The one assertion that runs at the emulator's natural size in an **edge-to-edge** window, the
     * way [MainActivity] draws (`enableEdgeToEdge()`, `MainActivity.kt`). The three tests above run
     * in a fixed box inside a normally-inset window, where the decor has already consumed the
     * system-bar insets, so the inset arithmetic never executes there -- and inset double-counting
     * is a defect this tier was chosen to catch (PR #87 review, `@rev`; issue #80's mechanism).
     *
     * `enableEdgeToEdge` is deliberately *not* added to the compact tests: their box's bottom edge
     * is nowhere near the window's, so mixing real insets into that geometry would be incoherent.
     *
     * Oracle: fails if, with real system-bar insets in play, the content area either runs under the
     * bar (the space was not reserved) or is separated from it by more than the bar's own margin
     * (the space was reserved twice -- the double-count). The gap between the two is exactly
     * [BOTTOM_BAR_MARGIN] when each is counted once: `Scaffold` reserves the whole bar slot,
     * margin included, and the bar's visible surface sits inside that slot inset by that margin.
     */
    @Test
    fun contentAreaClearsTheBottomBarByExactlyItsMarginInAnEdgeToEdgeWindow() {
        composeRule.runOnUiThread { composeRule.activity.enableEdgeToEdge() }
        composeRule.setContent { HarnessApp(Destination.DASHBOARD) }

        contentArea().assertClearOfBottomBar("the dashboard's content area in an edge-to-edge window")

        val gap = bottomBarTop() - contentArea().getUnclippedBoundsInRoot().bottom
        assertTrue(
            "the gap between the content area and the floating bar is $gap, expected " +
                "$BOTTOM_BAR_MARGIN: anything larger means the bar's height was reserved more than " +
                "once (an inset/padding double-count), anything smaller that part of it was not " +
                "reserved at all.",
            (gap - BOTTOM_BAR_MARGIN).value.absoluteValue <= GAP_TOLERANCE_DP,
        )
    }

    /**
     * Oracle: fails if long state text in the engine switch row (e.g. the paused-state explanation,
     * which runs up to ~100+ characters in English and Portuguese) pushes the [androidx.compose.material3.Switch]
     * off the right edge of the screen. Under the pre-fix layout the label column had no weight
     * modifier in the [androidx.compose.foundation.layout.Row], allowing its unbounded measured
     * text width to push the switch beyond the window's right edge; under the fix the text column
     * has `Modifier.weight(1f)` with 16dp spacing so the text wraps naturally and the switch
     * remains fully within root bounds and clear of the screen edge.
     */
    @Test
    fun engineSwitchRemainsWithinRootBoundsAcrossLongStateStringsInCompactWidth() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }

        val engineSwitch = composeRule.onNodeWithTag(ENGINE_SWITCH_TEST_TAG, useUnmergedTree = true)
        engineSwitch.performScrollTo()
        engineSwitch.assertIsDisplayed()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val switchBounds = engineSwitch.getUnclippedBoundsInRoot()

        assertTrue(
            "the continuous recording switch is clipped off the right edge of the screen: " +
                "its right edge is at ${switchBounds.right}, but the root window right edge is at ${rootBounds.right}.",
            switchBounds.right <= rootBounds.right,
        )
        assertTrue(
            "the continuous recording switch is positioned before the left edge of the screen: " +
                "its left edge is at ${switchBounds.left}, but the root window left edge is at ${rootBounds.left}.",
            switchBounds.left >= rootBounds.left,
        )
        val expectedMaxRight = rootBounds.right - SCREEN_GUTTER
        assertTrue(
            "the continuous recording switch right edge is at ${switchBounds.right}, expected to be at or within " +
                "$expectedMaxRight (accounting for $SCREEN_GUTTER dashboard padding).",
            (switchBounds.right - expectedMaxRight).value <= GAP_TOLERANCE_DP,
        )
    }

    /**
     * Oracle: same defect as above, verified under the Portuguese (pt-BR) locale where the paused
     * state string ("Pausado — uma ligação está usando o microfone; a gravação será retomada
     * automaticamente quando ela terminar") is even longer than English.
     */
    @Test
    fun engineSwitchRemainsWithinRootBoundsInCompactWidthWithPortugueseLocale() {
        composeRule.setContent {
            val ptConfig = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag("pt-BR"))
            }
            val ptContext = LocalContext.current.createConfigurationContext(ptConfig)
            CompositionLocalProvider(
                LocalConfiguration provides ptConfig,
                LocalContext provides ptContext,
            ) {
                CompactHarnessApp(Destination.DASHBOARD)
            }
        }

        val engineSwitch = composeRule.onNodeWithTag(ENGINE_SWITCH_TEST_TAG, useUnmergedTree = true)
        engineSwitch.performScrollTo()
        engineSwitch.assertIsDisplayed()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val switchBounds = engineSwitch.getUnclippedBoundsInRoot()

        assertTrue(
            "the continuous recording switch is clipped off the right edge with pt-BR paused text: " +
                "its right edge is at ${switchBounds.right}, but the root window right edge is at ${rootBounds.right}.",
            switchBounds.right <= rootBounds.right,
        )
        val expectedMaxRight = rootBounds.right - SCREEN_GUTTER
        assertTrue(
            "the continuous recording switch right edge is at ${switchBounds.right}, expected to be at or within " +
                "$expectedMaxRight (accounting for $SCREEN_GUTTER dashboard padding).",
            (switchBounds.right - expectedMaxRight).value <= GAP_TOLERANCE_DP,
        )
    }

    /**
     * Oracle: fails if the save button or explanation text clip off-screen under compact width.
     */
    @Test
    fun saveSectionDoesNotClipInCompactWidth() {
        composeRule.setContent {
            CompactHarnessApp(
                Destination.DASHBOARD,
                dashboardUiState = emptyBufferDashboardFixture(),
            )
        }

        assertSaveSectionValid(Locale.ENGLISH)
    }

    /**
     * Oracle: same as above, verified under the Portuguese (pt-BR) locale.
     */
    @Test
    fun saveSectionDoesNotClipInCompactWidthWithPortugueseLocale() {
        val ptLocale = Locale.forLanguageTag("pt-BR")
        composeRule.setContent {
            val ptConfig = Configuration(LocalConfiguration.current).apply {
                setLocale(ptLocale)
            }
            val ptContext = LocalContext.current.createConfigurationContext(ptConfig)
            CompositionLocalProvider(
                LocalConfiguration provides ptConfig,
                LocalContext provides ptContext,
            ) {
                CompactHarnessApp(
                    Destination.DASHBOARD,
                    dashboardUiState = emptyBufferDashboardFixture(),
                )
            }
        }

        assertSaveSectionValid(ptLocale)
    }

    /**
     * Issue #420: German is the longest of the four EU locales added there (compound nouns, no
     * natural break points), so it gets the same compact-width coverage pt-BR has.
     *
     * Oracle: same defect as [engineSwitchRemainsWithinRootBoundsInCompactWidthWithPortugueseLocale],
     * under the German paused-state text: fails if the long switch-state line pushes the Switch
     * past the root's right edge or past the screen gutter.
     */
    @Test
    fun engineSwitchRemainsWithinRootBoundsInCompactWidthWithGermanLocale() {
        composeRule.setContent {
            InLocale(GERMAN) { CompactHarnessApp(Destination.DASHBOARD) }
        }

        val engineSwitch = composeRule.onNodeWithTag(ENGINE_SWITCH_TEST_TAG, useUnmergedTree = true)
        engineSwitch.performScrollTo()
        engineSwitch.assertIsDisplayed()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val switchBounds = engineSwitch.getUnclippedBoundsInRoot()

        assertTrue(
            "the continuous recording switch is clipped off the right edge with de paused text: " +
                "its right edge is at ${switchBounds.right}, but the root window right edge is at ${rootBounds.right}.",
            switchBounds.right <= rootBounds.right,
        )
        val expectedMaxRight = rootBounds.right - SCREEN_GUTTER
        assertTrue(
            "the continuous recording switch right edge is at ${switchBounds.right}, expected to be at or within " +
                "$expectedMaxRight (accounting for $SCREEN_GUTTER dashboard padding).",
            (switchBounds.right - expectedMaxRight).value <= GAP_TOLERANCE_DP,
        )
    }

    /** Oracle: same as [saveSectionDoesNotClipInCompactWidth], under the German (de) locale. */
    @Test
    fun saveSectionDoesNotClipInCompactWidthWithGermanLocale() {
        composeRule.setContent {
            InLocale(GERMAN) {
                CompactHarnessApp(
                    Destination.DASHBOARD,
                    dashboardUiState = emptyBufferDashboardFixture(),
                )
            }
        }

        assertSaveSectionValid(GERMAN)
    }

    /**
     * Regression test for issue #335: the Save/Live action panel pair now lives inside the engine
     * card itself (`ActionPanelRow`), replacing the two standalone `SaveSection`/
     * `ForwardRecordingSection` cards this file used to exercise separately. This and the two
     * `@Test`s below it walk both buttons through every state those two used to carry, to pin them
     * all down in the one place they now live.
     *
     * Split into three `@Test` methods rather than three `composeRule.setContent {}` calls inside
     * one -- `createAndroidComposeRule<ComponentActivity>()`'s `ComponentActivity` accepts exactly
     * one `setContent` per instance, and JUnit hands each `@Test` method a fresh one (`@get:Rule`
     * re-creates it per test). A second call throws `IllegalStateException: ... has already set
     * content` (`@rev`, PR #343 round 2) -- this file's other multi-state tests avoid the same trap
     * by driving all their states through one `setContent` and one composition, as
     * [scrollViewportOfEachScreenEndsAboveTheFloatingBottomBar] does by switching tabs; there is no
     * equivalent single-composition way to move here without a live ViewModel, since these states
     * are three different [cc.machado.audioblackbox.ui.dashboard.DashboardUiState] values passed in
     * at composition time, not something a click can transition between.
     *
     * Oracle (each test): fails if either button is missing, wrongly enabled/disabled for its
     * state, or the live button's test tag does not flip between its start and stop identities.
     */
    @Test
    fun actionPanelSaveButtonIsDisabledWithNoBufferedAudio() {
        composeRule.setContent {
            CompactHarnessApp(Destination.DASHBOARD, dashboardUiState = emptyBufferDashboardFixture())
        }
        composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).apply {
            performScrollTo()
            assertIsDisplayed()
            assertIsNotEnabled()
        }
        // Live (forward recording) is independent of the lookback buffer and stays enabled.
        composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).apply {
            // Oracle: the real DashboardScreen call site selects start resources while idle.
            assertContentDescriptionEquals(
                composeRule.activity.getString(R.string.dashboard_forward_start_button),
            )
            assertTextContains(
                composeRule.activity.getString(R.string.dashboard_panel_live_label).uppercase(),
            )
            performScrollTo()
            assertIsDisplayed()
            assertIsEnabled()
        }
        composeRule.onNodeWithTag(FORWARD_STOP_BUTTON_TEST_TAG).assertDoesNotExist()
    }

    /**
     * Buffer holds audio, exporting in progress: Save must render disabled-styled (`inProgress`)
     * even though `onClick` is still wired -- the fix for `@rev`'s PR #339 finding that
     * `inProgress` alone did not apply the disabled look.
     */
    @Test
    fun actionPanelSaveButtonIsDisabledStyledWhileExporting() {
        composeRule.setContent {
            CompactHarnessApp(
                Destination.DASHBOARD,
                dashboardUiState = DashboardViewModel.mapUiState(
                    captureState = CaptureState.Recording,
                    bufferedMillis = 5L * 60_000L,
                    capacityMinutes = 30,
                    saveState = SaveUiState.Exporting,
                ),
            )
        }
        composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).apply {
            performScrollTo()
            assertIsDisplayed()
            assertIsNotEnabled()
        }
    }

    /**
     * Forward recording live: the Live control must present as its save-and-end identity, and the start
     * identity must no longer exist -- one control, not two, per [AvionicsPanelButton]'s doc.
     */
    @Test
    fun actionPanelLiveButtonPresentsAsSaveAndEndWhileForwardRecording() {
        composeRule.setContent {
            CompactHarnessApp(
                Destination.DASHBOARD,
                dashboardUiState = DashboardViewModel.mapUiState(
                    captureState = CaptureState.Recording,
                    bufferedMillis = 5L * 60_000L,
                    capacityMinutes = 30,
                    saveState = SaveUiState.Idle,
                    forwardRecordingState = ForwardRecordingUiState.Recording(
                        displayName = "blackbox_2026-09-04_10-00-00_forward.m4a",
                        elapsedMillis = 42_000L,
                    ),
                ),
            )
        }
        composeRule.onNodeWithTag(FORWARD_STOP_BUTTON_TEST_TAG).apply {
            performScrollTo()
            assertIsDisplayed()
            assertIsEnabled()
        }
        composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).assertDoesNotExist()
        // Oracle: live already writes the file; a separate Save must be disabled.
        composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).assertIsNotEnabled()
    }

    /**
     * Regression test for `@sec`'s PR #343 round-2 finding: the deleted `ForwardRecordingSection`
     * exposed the ticking elapsed clock through a `liveRegion = Polite` semantics node, which
     * `ActionPanelRow` dropped when it folded that section into a single panel button. This checks
     * the restoration -- see `ActionPanelRow`'s doc for why issue #291 does not excuse the gap
     * (that issue is about a `RemoteViews` widget's reflective `setInt` call, an unrelated
     * mechanism, not Compose's own `Modifier.semantics { liveRegion = ... }`).
     *
     * Oracle: fails if the Live/save-and-end button does not carry [SemanticsProperties.LiveRegion] while
     * forward recording is active, or if its announced text does not include the elapsed clock
     * (i.e. if the live region exists but never actually changes as time passes).
     */
    @Test
    fun actionPanelLiveButtonExposesALiveRegionWithTheElapsedClockWhileForwardRecording() {
        composeRule.setContent {
            CompactHarnessApp(
                Destination.DASHBOARD,
                dashboardUiState = DashboardViewModel.mapUiState(
                    captureState = CaptureState.Recording,
                    bufferedMillis = 5L * 60_000L,
                    capacityMinutes = 30,
                    saveState = SaveUiState.Idle,
                    forwardRecordingState = ForwardRecordingUiState.Recording(
                        displayName = "blackbox_2026-09-04_10-00-00_forward.m4a",
                        elapsedMillis = 42_000L,
                    ),
                ),
            )
        }
        val stopButton = composeRule.onNodeWithTag(FORWARD_STOP_BUTTON_TEST_TAG)
        stopButton.performScrollTo()
        val config = stopButton.fetchSemanticsNode().config
        assertTrue(
            "expected the Live/save-and-end button to carry a LiveRegion semantics property while forward " +
                "recording is active, so TalkBack re-announces it as the elapsed clock changes",
            config.contains(SemanticsProperties.LiveRegion),
        )
        assertEquals(LiveRegionMode.Polite, config.getOrNull(SemanticsProperties.LiveRegion))

        val announced = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: ""
        // Oracle: inverting isForwardRecording at the DashboardScreen resolver call must fail.
        val context = composeRule.activity
        assertEquals(
            context.getString(
                R.string.dashboard_forward_live_announcement,
                context.getString(R.string.dashboard_forward_elapsed_cd, "00:42"),
                context.getString(R.string.dashboard_forward_stop_button),
            ),
            announced,
        )
        stopButton.assertTextContains(
            context.getString(R.string.dashboard_panel_live_stop_label).uppercase(),
        )
        assertTrue(
            "expected the Live/save-and-end button's announced content description (\"$announced\") to " +
                "include the elapsed clock, not just the static \"save-and-end\" action name -- otherwise " +
                "the live region exists but never actually changes as time passes",
            announced.contains("00:42"),
        )
    }

    /**
     * Every gallery row action must be reachable at compact width, in this locale.
     *
     * ## Why this no longer looks at text
     * Issue #153 was a *text* bug -- the pt-BR "Excluir" label wrapping mid-word -- so this
     * originally found the button by its visible label and asserted the label occupied one line.
     * PR #179 then replaced those labelled buttons with compact `IconButton`s, at which point there
     * was no label left to wrap and this assertion started failing on `main` while looking for text
     * the UI had deliberately stopped rendering.
     *
     * The requirement underneath #153 survives that redesign and is what is asserted here instead:
     * the destructive action has to be **visible and inside the viewport** at the narrowest
     * supported width, in both locales. A Delete the user cannot see is a worse outcome than a
     * Delete whose label wraps, and it is the failure an icon row can still produce -- by pushing
     * the last button off the edge -- which is exactly what a text-only assertion would now miss.
     *
     * Mid-word wrapping is no longer possible by construction rather than by assertion: an icon has
     * no text to break. That is a stronger guarantee than the one it replaces, so #153 does not need
     * a text assertion to stay closed.
     */
    private fun assertGalleryActionButtonsValid(locale: Locale) {
        val rootRight = composeRule.onRoot().getUnclippedBoundsInRoot().right

        // Content descriptions are formatted with the recording's timestamp, so match on the
        // stable prefix rather than reconstructing the whole string from the fixture.
        for (cdRes in GALLERY_ACTION_CONTENT_DESCRIPTIONS) {
            // These are format strings ("Delete recording from %1$s"), so they must be resolved
            // WITH an argument -- localizedString goes through getString(id, vararg), and an empty
            // vararg makes Android's String.format throw MissingFormatArgumentException on the
            // placeholder rather than returning the raw template. Substituting a sentinel and
            // cutting at it yields the locale-correct literal prefix without reaching for raw
            // resource access, and without depending on where in the string the placeholder sits.
            val sentinel = "\u0000TIMESTAMP\u0000"
            val prefix = localizedString(locale, cdRes, sentinel).substringBefore(sentinel).trim()
            assertTrue(
                "content description template for $cdRes has no stable prefix to match on",
                prefix.isNotEmpty(),
            )

            val nodes = composeRule.onAllNodesWithContentDescription(prefix, substring = true)
            val node = nodes[0]
            node.performScrollTo()
            node.assertIsDisplayed()

            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "the gallery action \"$prefix\" starts off the left edge (${bounds.left} < 0)",
                bounds.left >= 0.dp,
            )
            assertTrue(
                "the gallery action \"$prefix\" runs past the right edge " +
                    "(${bounds.right} > $rootRight) -- the action row does not fit at compact width",
                bounds.right <= rootRight,
            )
        }
    }

    /**
     * Oracle: fails if any gallery row action (play/pause, share, delete) is clipped or pushed
     * outside the viewport at compact width, in pt-BR -- the locale whose longer strings made
     * issue #153 visible in the first place.
     */
    @Test
    fun galleryActionButtonsDoNotWrapInCompactWidthWithPortugueseLocale() {
        val ptLocale = Locale.forLanguageTag("pt-BR")
        composeRule.setContent {
            val ptConfig = Configuration(LocalConfiguration.current).apply {
                setLocale(ptLocale)
            }
            val ptContext = LocalContext.current.createConfigurationContext(ptConfig)
            CompositionLocalProvider(
                LocalConfiguration provides ptConfig,
                LocalContext provides ptContext,
            ) {
                CompactHarnessApp(
                    Destination.GALLERY,
                    galleryUiState = showcaseGalleryFixture(),
                )
            }
        }

        assertGalleryActionButtonsValid(ptLocale)
    }

    @Test
    fun galleryActionButtonsDoNotWrapInCompactWidth() {
        composeRule.setContent {
            CompactHarnessApp(
                Destination.GALLERY,
                galleryUiState = showcaseGalleryFixture(),
            )
        }

        assertGalleryActionButtonsValid(Locale.ENGLISH)
    }

    /**
     * Regression test for issue #221 Finding A, restated for the v3 dashboard (issue #543): a
     * card-level primary CTA must render in the brand [FlightOrange], never the wallpaper-derived
     * dynamic colour it once drifted to, and Live is deliberately the neutral raised panel key
     * ([CockpitPanelRaised]).
     *
     * Oracle: fails if the armed Save face's pixel is not FlightOrange (within rounding), or if the
     * Live key's face is not CockpitPanelRaised. Save is sampled at 10% across and 25% down (inside
     * its 8dp striped frame, below the 3dp highlight and clear of the centred title); Live is
     * sampled at 50% across and 12% down (below its 2dp top highlight and above its centred text).
     */
    @Test
    fun saveFaceIsBrandOrangeAndLiveKeyIsNot() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }

        val saveButton = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
        saveButton.performScrollTo()
        saveButton.assertIsDisplayed()
        val saveColor = saveButton.containerPixelColor(xFraction = 0.10f, yFraction = 0.25f)

        val liveButton = composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG)
        liveButton.performScrollTo()
        liveButton.assertIsDisplayed()
        val liveColor = liveButton.containerPixelColor(xFraction = 0.5f, yFraction = 0.12f)

        fun close(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color) =
            (a.red - b.red).absoluteValue < 0.02f && (a.green - b.green).absoluteValue < 0.02f &&
                (a.blue - b.blue).absoluteValue < 0.02f
        assertTrue("Save face $saveColor is not FlightOrange", close(saveColor, cc.machado.audioblackbox.ui.theme.FlightOrange))
        assertTrue(
            "Live key face $liveColor is not CockpitPanelRaised",
            close(liveColor, cc.machado.audioblackbox.ui.theme.CockpitPanelRaised),
        )
    }

    /**
     * Regression test for issue #221, Finding B point 1: Gallery used to host its own `Scaffold`
     * nested inside the app's single outer `Scaffold` (`AppScaffold.kt`), applying its own
     * `innerPadding` on top of the one `AppScaffold` already applied. Dashboard and Gallery now
     * share the same outer gutter (`SCREEN_GUTTER`). The approved #543 dashboard header has no
     * badge, while Gallery retains its 44dp badge and 12dp gap. The offset between their titles
     * therefore pins the Gallery header's position without mistaking the intentional badge for
     * extra `Scaffold` padding.
     *
     * Oracle: fails if Gallery's title differs from the badge-plus-gap offset in either direction.
     */
    @Test
    fun galleryHeaderKeepsSharedGutterBesideItsBadge() {
        // A single setContent, switched via the tab -- as the other cross-destination tests in
        // this file do -- rather than a second setContent call, which AndroidComposeTestRule
        // rejects once an Activity already has content.
        composeRule.setContent { HarnessApp(Destination.DASHBOARD) }
        val dashboardTitleLeft = composeRule.onNodeWithText(string(R.string.app_name))
            .getUnclippedBoundsInRoot().left

        galleryTab().performClick()

        val galleryTitle = composeRule.onNodeWithText(string(R.string.gallery_title))
        galleryTitle.assertIsDisplayed()
        val galleryTitleLeft = galleryTitle.getUnclippedBoundsInRoot().left

        // The approved dashboard v3 removes its badge. Gallery retains the shared 44dp badge and
        // 12dp gap; the remaining offset must be exactly those two, with no extra content gutter.
        val expectedOffset = HEADER_BADGE_SIZE + 12.dp
        assertTrue(
            "Gallery title offset ${galleryTitleLeft - dashboardTitleLeft} differs from its badge + gap $expectedOffset",
            ((galleryTitleLeft - dashboardTitleLeft) - expectedOffset).value.absoluteValue <= GAP_TOLERANCE_DP,
        )
    }

    /**
     * Regression test for issue #337: the dashboard header's sample-rate tag overflowed on a real
     * S25 rendering `44.1 kHz · Estéreo` (Settings' long form, before this fix wired the dashboard
     * tag to its own short form). Exercises exactly the combination the automatic screenshot gate
     * cannot see -- HIGH_FIDELITY, pt-BR -- at the app's smallest supported width.
     *
     * Oracle: fails if the tag's right edge runs past the root window's right edge. Against the
     * pre-fix code (Settings' full-word `specLabelRes()` on the dashboard tag, no weight cap on
     * [cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar]'s tag slot) this fails; against the
     * fix (complete channel label, with its own width, and a wrapping left label) it passes.
     */
    @Test
    fun dashboardSampleRateTagDoesNotOverflowAtCompactWidthWithHighFidelityPresetInPortuguese() {
        val ptLocale = Locale.forLanguageTag("pt-BR")
        composeRule.setContent {
            val ptConfig = Configuration(LocalConfiguration.current).apply { setLocale(ptLocale) }
            val ptContext = LocalContext.current.createConfigurationContext(ptConfig)
            CompositionLocalProvider(
                LocalConfiguration provides ptConfig,
                LocalContext provides ptContext,
            ) {
                CompactHarnessApp(
                    Destination.DASHBOARD,
                    dashboardUiState = DashboardViewModel.mapUiState(
                        captureState = CaptureState.Paused,
                        bufferedMillis = 5L * 60_000L,
                        capacityMinutes = 30,
                        saveState = SaveUiState.Idle,
                        qualityPreset = QualityPreset.HIGH_FIDELITY,
                    ),
                )
            }
        }

        val tagText = localizedString(ptLocale, R.string.dashboard_preset_high_fidelity_specs)
        val tagNode = composeRule.onNodeWithText(tagText)
        tagNode.performScrollTo()
        tagNode.assertIsDisplayed()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val tagBounds = tagNode.getUnclippedBoundsInRoot()
        assertTrue(
            "the dashboard sample-rate tag \"$tagText\" overflows the right edge: its right edge is " +
                "at ${tagBounds.right}, but the root window right edge is at ${rootBounds.right}.",
            tagBounds.right <= rootBounds.right,
        )
    }

    /**
     * Regression test for issues #342 and #543: the buffered-time readout must stay one complete
     * line and inside the window at compact width in pt-BR with the widest realistic value, a
     * 3-digit capacity fully buffered (300:00 / 300:00). The 64sp readout steps down to fit; the
     * capacity text beside it must not be pushed off the right edge.
     *
     * Oracle: fails if the time wraps or overflows its slot, or if either the time or the
     * "/ 300:00" capacity runs past the root's right edge or they overlap.
     */
    @Test
    fun bufferedTimeReadoutDoesNotOverflowAtCompactWidthWithWidestValueInPortuguese() {
        val ptLocale = Locale.forLanguageTag("pt-BR")
        composeRule.setContent {
            InLocale(ptLocale) {
                CompactHarnessApp(
                    Destination.DASHBOARD,
                    dashboardUiState = DashboardViewModel.mapUiState(
                        captureState = CaptureState.Paused,
                        bufferedMillis = 300L * 60_000L,
                        capacityMinutes = 300,
                        saveState = SaveUiState.Idle,
                    ),
                )
            }
        }

        val timeNode = composeRule.onNodeWithTag(MEMORY_TIME_TEST_TAG, useUnmergedTree = true)
        timeNode.performScrollTo()
        timeNode.assertIsDisplayed()
        val capacityNode = composeRule.onNodeWithText("/ 300:00")
        capacityNode.assertIsDisplayed()

        val layout = timeNode.textLayout()
        assertTrue(
            "the buffered time \"300:00\" must be one complete line: lines=${layout.lineCount}, " +
                "overflow=${layout.hasVisualOverflow}",
            layout.lineCount == 1 && !layout.hasVisualOverflow,
        )
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val timeBounds = timeNode.getUnclippedBoundsInRoot()
        val capacityBounds = capacityNode.getUnclippedBoundsInRoot()
        assertTrue(
            "the capacity text overflows the right edge: ${capacityBounds.right} > ${rootBounds.right}",
            capacityBounds.right <= rootBounds.right,
        )
        assertTrue(
            "the buffered time overlaps the capacity: time right ${timeBounds.right}, capacity left ${capacityBounds.left}",
            timeBounds.right <= capacityBounds.left,
        )
    }

    /**
     * Regression test for issue #340: bottom-nav labels now read "Cockpit"/"Recordings"/"Avionics"
     * (pt-BR: "Cockpit"/"Gravações"/"Aviônicos"), matching `docs/design/index.html`. "Recordings"
     * and "Gravações" are both longer than the "Gallery"/"Galeria" they replace -- the issue
     * explicitly warns against fixing #337's overflow only to ship a second one here.
     *
     * Oracle: fails if a label's node cannot be found under its new text (the rename did not
     * happen), if it runs past the screen's right edge, or if it wraps onto a second line at the
     * app's smallest supported width -- checked by comparing its rendered height against
     * "Cockpit"'s, a label in the same bar short enough to never wrap.
     */
    private fun assertNavLabelsFitOnOneLineAtCompactWidth(locale: Locale) {
        val cockpitNode = composeRule.onNodeWithText(localizedString(locale, R.string.nav_dashboard_label))
        cockpitNode.assertIsDisplayed()
        val cockpitBounds = cockpitNode.getUnclippedBoundsInRoot()
        val cockpitHeight = cockpitBounds.bottom - cockpitBounds.top
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()

        for (labelRes in listOf(R.string.nav_dashboard_label, R.string.nav_gallery_label, R.string.nav_settings_label)) {
            val labelText = localizedString(locale, labelRes)
            val node = composeRule.onNodeWithText(labelText)
            node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            val height = bounds.bottom - bounds.top

            assertTrue(
                "nav label \"$labelText\" overflows the right edge of the screen: its right edge is " +
                    "at ${bounds.right}, but the root window right edge is at ${rootBounds.right}.",
                bounds.right <= rootBounds.right,
            )
            assertTrue(
                "nav label \"$labelText\" appears to wrap onto a second line at compact width: its " +
                    "height ($height) is more than 50% taller than the single-line \"Cockpit\" " +
                    "label's ($cockpitHeight) in the same bar.",
                height <= cockpitHeight * 1.5f,
            )
            // Issue #420: the two checks above cannot see a label the bar *clips* rather than
            // wraps -- a clipped label keeps its single-line height and stays inside the window.
            // Mutation run on PR #423 showed exactly that: an overlong German label passed both.
            // The text layout itself is the signal: one line, laid out at least as wide as the
            // label needs unconstrained. Not `hasVisualOverflow`: NavigationBarItem gives its label
            // a height slot slightly under the text's line height, so that flag is true even for
            // "Recordings" in English (second mutation run on PR #423); only width is meaningful.
            val labelNode = composeRule.onNodeWithText(labelText, useUnmergedTree = true)
            val layout = labelNode.textLayout()
            val neededWidth = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                "nav label \"$labelText\" does not fit its slot at compact width: it needs " +
                    "${neededWidth}px on one line but was laid out ${layout.size.width}px wide on " +
                    "${layout.lineCount} line(s).",
                layout.lineCount == 1 && neededWidth <= layout.size.width + 0.5f,
            )
            val labelBounds = labelNode.getUnclippedBoundsInRoot()
            val itemBounds = tab(labelText).getUnclippedBoundsInRoot()
            assertTrue(
                "nav label \"$labelText\" spills out of its own tab: label spans " +
                    "${labelBounds.left}..${labelBounds.right}, tab spans " +
                    "${itemBounds.left}..${itemBounds.right}.",
                labelBounds.left >= itemBounds.left && labelBounds.right <= itemBounds.right,
            )
        }
    }

    /** The [TextLayoutResult] the node's Text actually rendered with. */
    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("no text layout for node", results.isNotEmpty())
        return results.first()
    }

    @Test
    fun bottomNavLabelsMatchDesignSystemAndFitAtCompactWidth() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD) }
        assertNavLabelsFitOnOneLineAtCompactWidth(Locale.ENGLISH)
    }

    @Test
    fun bottomNavLabelsMatchDesignSystemAndFitAtCompactWidthInPortuguese() {
        val ptLocale = Locale.forLanguageTag("pt-BR")
        composeRule.setContent {
            val ptConfig = Configuration(LocalConfiguration.current).apply { setLocale(ptLocale) }
            val ptContext = LocalContext.current.createConfigurationContext(ptConfig)
            CompositionLocalProvider(
                LocalConfiguration provides ptConfig,
                LocalContext provides ptContext,
            ) {
                CompactHarnessApp(Destination.DASHBOARD)
            }
        }
        assertNavLabelsFitOnOneLineAtCompactWidth(ptLocale)
    }

    /** Issue #420: the German nav labels ("Aufnahmen"/"Avionik") under the same one-line oracle. */
    @Test
    fun bottomNavLabelsFitAtCompactWidthInGerman() {
        composeRule.setContent { InLocale(GERMAN) { CompactHarnessApp(Destination.DASHBOARD) } }
        assertNavLabelsFitOnOneLineAtCompactWidth(GERMAN)
    }

    /** Issue #420: French runs longest on this bar ("Avionique"), same oracle. */
    @Test
    fun bottomNavLabelsFitAtCompactWidthInFrench() {
        composeRule.setContent { InLocale(FRENCH) { CompactHarnessApp(Destination.DASHBOARD) } }
        assertNavLabelsFitOnOneLineAtCompactWidth(FRENCH)
    }

    /** Spanish nav labels ("Cockpit"/"Grabaciones"/"Aviónica") under the one-line 360dp oracle. */
    @Test
    fun bottomNavLabelsFitAtCompactWidthInSpanish() {
        composeRule.setContent { InLocale(SPANISH) { CompactHarnessApp(Destination.DASHBOARD) } }
        assertNavLabelsFitOnOneLineAtCompactWidth(SPANISH)
    }

    /** Italian nav labels ("Cockpit"/"Registrazioni"/"Avionica"): 13 chars must stay on one line. */
    @Test
    fun bottomNavLabelsFitAtCompactWidthInItalian() {
        composeRule.setContent { InLocale(ITALIAN) { CompactHarnessApp(Destination.DASHBOARD) } }
        assertNavLabelsFitOnOneLineAtCompactWidth(ITALIAN)
    }

    /**
     * Oracle: at >100% font scale (horizontalScroll branch), the active tab's 3dp orange top bar
     * must still measure to the tab's full width (> 0dp) and the label stay centered in the tab.
     */
    @Test
    fun activeBottomNavIndicatorHasFullTabWidthAt130PercentFontScale() {
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.3f)) {
                CompactHarnessApp(Destination.DASHBOARD)
            }
        }
        val activeTab = dashboardTab()
        activeTab.assertIsSelected()
        val tabBounds = activeTab.getUnclippedBoundsInRoot()
        val indicator = composeRule.onNodeWithTag(ACTIVE_TAB_INDICATOR_TEST_TAG, useUnmergedTree = true)
        indicator.assertIsDisplayed()
        val indicatorBounds = indicator.getUnclippedBoundsInRoot()
        val indicatorWidth = indicatorBounds.right - indicatorBounds.left
        val tabWidth = tabBounds.right - tabBounds.left
        assertTrue(
            "active tab indicator width must be > 0dp at 130% font scale: $indicatorBounds",
            indicatorWidth > 0.dp,
        )
        assertTrue(
            "active tab indicator ($indicatorWidth) must span the active tab ($tabWidth)",
            (indicatorWidth - tabWidth).value.absoluteValue <= GAP_TOLERANCE_DP,
        )
        val labelBounds = composeRule.onNodeWithText(string(R.string.nav_dashboard_label), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val leftGap = labelBounds.left - tabBounds.left
        val rightGap = tabBounds.right - labelBounds.right
        assertTrue(
            "active tab label is not centered inside its >=96dp tab: leftGap=$leftGap, rightGap=$rightGap",
            (leftGap - rightGap).value.absoluteValue <= GAP_TOLERANCE_DP,
        )
    }

    // ---- helpers ----

    /**
     * Bottom edge of the current screen's vertical scroll container: `verticalScroll` on Dashboard
     * and Settings, the `LazyColumn` on Gallery. Picked as the tallest node that exposes a vertical
     * scroll range rather than "the only one", so a nested scrollable (a dialog's list, say) cannot
     * turn this into a matcher error.
     */
    private fun scrollViewportBottom(): Dp {
        val nodes = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNodes()
        assertTrue("no vertically scrollable node on screen", nodes.isNotEmpty())
        val tallest = nodes.maxBy { it.boundsInRoot.height }
        return with(composeRule.density) { tallest.boundsInRoot.bottom.toDp() }
    }

    /**
     * Renders [content] with [locale]'s resources, the same `LocalConfiguration`/`LocalContext`
     * override the pt-BR tests above spell out inline.
     */
    @Composable
    private fun InLocale(locale: Locale, content: @Composable () -> Unit) {
        val config = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
        val context = LocalContext.current.createConfigurationContext(config)
        CompositionLocalProvider(
            LocalConfiguration provides config,
            LocalContext provides context,
            content = content,
        )
    }

    /**
     * Samples a caller-chosen interior patch of a rendered control (issue #221). The default
     * samples the Live key above its centered text; Save overrides both fractions to stay clear
     * of its striped rim, top highlight and centered title.
     */
    private fun SemanticsNodeInteraction.containerPixelColor(
        xFraction: Float = 0.5f,
        yFraction: Float = 0.08f,
    ): androidx.compose.ui.graphics.Color {
        val pixelMap = captureToImage().toPixelMap()
        val x = (pixelMap.width * xFraction).toInt().coerceIn(0, pixelMap.width - 1)
        val y = (pixelMap.height * yFraction).toInt().coerceIn(0, pixelMap.height - 1)
        return pixelMap[x, y]
    }

    /** The bar's own [androidx.compose.material3.Surface], i.e. its visible rectangle. */
    private fun bottomBarTop(): Dp =
        composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG).getUnclippedBoundsInRoot().top

    /**
     * The region [AppScaffold] leaves for screen content. Matched by tag rather than by "the one
     * node with a scroll action": that shortcut degrades into an "expected exactly one node" matcher
     * error the day a third destination brings a second scrollable (PR #87 review, `@rev`), and a
     * matcher error is the least useful thing to read out of a layout suite.
     */
    private fun contentArea(): SemanticsNodeInteraction = composeRule.onNodeWithTag(APP_CONTENT_TEST_TAG)

    /** `hasClickAction` separates the Settings *tab* from the Settings screen's own title, which is
     * the same word. */
    private fun tab(label: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(label) and hasClickAction())

    private fun dashboardTab() = tab(string(R.string.nav_dashboard_label))

    private fun settingsTab() = tab(string(R.string.nav_settings_label))

    private fun galleryTab() = tab(string(R.string.nav_gallery_label))

    /** Unique element that only the dashboard renders. */
    private fun dashboardMarker() =
        composeRule.onNodeWithTag(ENGINE_SWITCH_TEST_TAG)

    /** Text that only the settings screen renders. */
    private fun settingsMarker() =
        composeRule.onNodeWithText(string(R.string.settings_card_retention_label))

    private fun SemanticsNodeInteraction.assertClearOfBottomBar(what: String, note: String = "") {
        val barTop = bottomBarTop()
        val bottom = getUnclippedBoundsInRoot().bottom
        assertTrue(
            "$what is not clear of the floating bottom bar: it extends to $bottom, " +
                "but the bar's top edge is at $barTop.$note",
            bottom <= barTop,
        )
    }

    private companion object {
        /**
         * The gallery row's actions, identified by content description because PR #179 made them
         * icon-only. Play/pause alternates between two strings depending on playback state, so the
         * play variant is the one the idle fixture renders.
         */
        val GALLERY_ACTION_CONTENT_DESCRIPTIONS = listOf(
            R.string.gallery_play_cd,
            R.string.gallery_share_cd,
            R.string.gallery_delete_cd,
        )

        /** Guards against reading a minimum-scroll landing spot as a reachability failure. */
        const val CAME_TO_REST =
            " It came to rest there after the smallest scroll that brings it into the viewport, so" +
                " this is a statement about where the viewport ends, not about whether the item" +
                " could be reached by scrolling further."

        /** Dp arithmetic on real measured bounds lands on fractional pixels; 1dp is far below the
         * bar height a double-count would add, so this loosens nothing that matters. */
        const val GAP_TOLERANCE_DP = 1f

        val GERMAN: Locale = Locale.forLanguageTag("de")
        val FRENCH: Locale = Locale.forLanguageTag("fr")
        val SPANISH: Locale = Locale.forLanguageTag("es")
        val ITALIAN: Locale = Locale.forLanguageTag("it")
    }
}
