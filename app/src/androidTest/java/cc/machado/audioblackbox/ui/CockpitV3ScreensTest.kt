package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.permissions.OnboardingStep
import cc.machado.audioblackbox.ui.dashboard.DashboardScreen
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.FORWARD_START_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.gallery.GalleryScreen
import cc.machado.audioblackbox.ui.gallery.GalleryUiState
import cc.machado.audioblackbox.ui.gallery.ItemPlaybackState
import cc.machado.audioblackbox.ui.gallery.RecordingItem
import cc.machado.audioblackbox.ui.gallery.RecordingListItem
import cc.machado.audioblackbox.ui.onboarding.OnboardingScreen
import cc.machado.audioblackbox.ui.settings.SettingsScreen
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsConfirmationContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class CockpitV3ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val width = mutableStateOf(360.dp)
    private val height = mutableStateOf(780.dp - 72.dp)
    private val scale = mutableFloatStateOf(1f)
    private val destination = mutableStateOf(Destination.DASHBOARD)
    private val language = mutableStateOf(Locale.forLanguageTag("pt-BR"))
    private val recordingCount = mutableIntStateOf(1)
    private val recordingSize = mutableStateOf(28_900_000L)
    private val recordingInProgress = mutableStateOf(false)
    private var refreshes = 0
    private var deleteConfirmations = 0
    private var deleteCancellations = 0

    private val recording = RecordingItem(
        uri = "content://media/external/audio/media/1".toUri(),
        displayName = "blackbox_2026-12-24_11-39-07_30min.m4a",
        mimeType = "audio/mp4", sizeBytes = 123456, durationMillis = 30 * 60_000L,
        capturedAtMillis = 1_755_780_000_000L,
    )

    private fun content(onboarding: Boolean = false, deleteModal: Boolean = false) {
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply { setLocale(language.value) }
            val context = LocalContext.current.createConfigurationContext(config)
            val density = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val fit = minOf(1f, maxWidth / width.value, maxHeight / height.value) * 0.98f
                CompositionLocalProvider(
                    LocalContext provides context,
                    LocalConfiguration provides config,
                    LocalDensity provides Density(density.density * fit, scale.value),
                ) {
                    Box(Modifier.requiredSize(width.value, height.value)) {
                        AudioBlackboxTheme {
                            AppScaffold(destination.value, { destination.value = it }, !onboarding) {
                                if (onboarding) {
                                    OnboardingScreen(OnboardingStep.CONSENT)
                                } else when (destination.value) {
                                    Destination.DASHBOARD -> DashboardScreen(
                                        DashboardViewModel.mapUiState(CaptureState.Paused, 18 * 60_000L, 30, SaveUiState.Idle),
                                        {}, {}, {}, {}, {}, {},
                                        gauges = SAMPLE_GAUGES,
                                        saveFormat = cc.machado.audioblackbox.settings.SaveAudioFormat.AAC,
                                    )
                                    Destination.GALLERY -> GalleryScreen(
                                        GalleryUiState(
                                            isLoading = false,
                                            items = List(recordingCount.intValue) { i ->
                                                RecordingListItem(
                                                    recording.copy(uri = "content://media/external/audio/media/${i + 1}".toUri(),
                                                        sizeBytes = recordingSize.value),
                                                    ItemPlaybackState.Stopped,
                                                    isInProgress = recordingInProgress.value,
                                                )
                                            },
                                            pendingDelete = if (deleteModal) recording else null,
                                        ),
                                        {}, {}, {}, {},
                                        { deleteConfirmations++ }, { deleteCancellations++ }, {},
                                        onRefresh = { refreshes++ },
                                    )
                                    Destination.SETTINGS -> SettingsScreen(settingsFixture(), {}, {}, {}, {})
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun str(id: Int): String {
        val config = Configuration(rule.activity.resources.configuration).apply { setLocale(language.value) }
        return rule.activity.createConfigurationContext(config).getString(id)
    }

    /** Real glyph extents, because hasVisualOverflow also reports unused constraint width as overflow. */
    private fun assertGlyphsInside(label: String, layout: TextLayoutResult) {
        for (line in 0 until layout.lineCount) {
            assertFalse("$label ellipsized", layout.isLineEllipsized(line))
            assertTrue("$label cut at the side", layout.getLineRight(line) <= layout.size.width + 1f)
        }
        assertTrue("$label cut at the bottom", layout.getLineBottom(layout.lineCount - 1) <= layout.size.height + 1f)
    }

    private fun scrollToEnd() {
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
    }

    /**
     * Oracle: actual screen bounds have 16dp gutters at both phone sizes, including top and
     * the end of overflowing content. Changing only the token or a per-screen padding fails.
     */
    @Test
    fun allMainScreensUseSixteenDpGuttersAtBothApprovedSizes() {
        content()
        for ((w, h) in listOf(360.dp to (780.dp - 72.dp), 411.dp to (731.dp - 72.dp))) {
            for (screen in listOf(Destination.DASHBOARD, Destination.GALLERY, Destination.SETTINGS)) {
                rule.runOnIdle { width.value = w; height.value = h; destination.value = screen }
                rule.waitForIdle()
                val area = rule.onNodeWithTag(APP_CONTENT_TEST_TAG).getUnclippedBoundsInRoot()
                val factor = area.width.value / w.value
                val expected = 16f * factor
                val header = rule.onNodeWithTag(SCREEN_HEADER_TEST_TAG).getUnclippedBoundsInRoot()
                assertEquals("$screen left", expected, (header.left - area.left).value, 1f)
                assertEquals("$screen right", expected, (area.right - header.right).value, 1f)
                assertEquals("$screen top", expected, (header.top - area.top).value, 1f)
                if (screen == Destination.GALLERY) {
                    // Enough recordings for the list to overflow, so its end gutter is reached by scrolling.
                    rule.runOnIdle { recordingCount.intValue = 8 }
                    rule.waitForIdle()
                    scrollToEnd()
                    // Prefetched cards are composed but not placed, and report NaN bounds.
                    val cards = rule.onAllNodesWithTag("recording_card")
                    val card = cards.fetchSemanticsNodes().indices
                        .map { cards[it].getUnclippedBoundsInRoot() }
                        .filterNot { it.bottom.value.isNaN() }
                        .maxBy { it.bottom.value }
                    assertEquals(expected, (card.left - area.left).value, 1f)
                    assertEquals(expected, (area.right - card.right).value, 1f)
                    assertEquals("$screen bottom", expected, (area.bottom - card.bottom).value, 1f)
                    rule.runOnIdle { recordingCount.intValue = 1 }
                } else {
                    if (screen == Destination.SETTINGS) scrollToEnd()
                    val last = rule.onNodeWithTag(if (screen == Destination.SETTINGS)
                        "settings_last_card" else FORWARD_START_BUTTON_TEST_TAG).getUnclippedBoundsInRoot()
                    assertEquals("$screen bottom", expected, (area.bottom - last.bottom).value, 1f)
                }
            }
        }
    }

    /** Oracle: translated subtitle's real glyph layout and refresh bounds never intersect at 100/200%. */
    @Test
    fun portugueseRefreshReservesSpaceAndRemainsReachableAtTwoHundredPercent() {
        destination.value = Destination.GALLERY
        content()
        for (fontScale in listOf(1f, 2f)) {
            rule.runOnIdle { scale.floatValue = fontScale }
            rule.waitForIdle()
            val subtitle = rule.onNodeWithTag(SCREEN_SUBTITLE_TEST_TAG, useUnmergedTree = true)
            val refresh = rule.onNodeWithContentDescription(str(R.string.gallery_refresh_cd))
            val textBounds = subtitle.getUnclippedBoundsInRoot()
            val button = refresh.getUnclippedBoundsInRoot()
            val area = rule.onNodeWithTag(APP_CONTENT_TEST_TAG).getUnclippedBoundsInRoot()
            val factor = area.width.value / width.value.value
            val layouts = mutableListOf<TextLayoutResult>()
            subtitle.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertGlyphsInside("subtitle at $fontScale", layouts.single())
            assertFalse("refresh overlaps subtitle at $fontScale",
                textBounds.left < button.right && textBounds.right > button.left &&
                    textBounds.top < button.bottom && textBounds.bottom > button.top)
            assertTrue(button.width.value >= 48f * factor - 1f)
            assertTrue(button.height.value >= 48f * factor - 1f)
            refresh.assertIsDisplayed().performClick()
        }
        assertEquals(2, refreshes)
    }

    /** Oracle: long names stay on one line, and expanding exposes the complete name at 200%. */
    @Test
    fun recordingNamesNeverWrapAndExpandedDetailsKeepTheFullName() {
        destination.value = Destination.GALLERY
        scale.floatValue = 2f
        content()
        val name = rule.onNodeWithText(recording.displayName, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        rule.onNodeWithTag("recording_card").performClick()
        scrollToEnd()
        val names = rule.onAllNodesWithText(recording.displayName, useUnmergedTree = true)
        names.assertCountEquals(2)
        val full = names.onLast().performScrollTo().assertIsDisplayed()
        val fullLayouts = mutableListOf<TextLayoutResult>()
        full.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(fullLayouts) }
        assertGlyphsInside("full name in the details", fullLayouts.single())
    }

    /** Oracle: actual action targets share the metadata row at 100%, move below at 200%, stay
     * right-aligned and 48dp, and preserve play/share/delete order. Each metadata number remains
     * whole, including a long file size; the live badge has a separate row below the name. */
    @Test
    fun recordingMetadataAndActionsAdaptWithoutCuttingNumbers() {
        destination.value = Destination.GALLERY
        recordingInProgress.value = true
        content()
        for (w in listOf(360.dp, 411.dp)) {
            for (locale in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
                for (fontScale in listOf(1f, 2f)) {
                    for (size in listOf(28_900_000L, Long.MAX_VALUE)) {
                        rule.runOnIdle {
                            width.value = w
                            language.value = Locale.forLanguageTag(locale)
                            scale.floatValue = fontScale
                            recordingSize.value = size
                        }
                        rule.waitForIdle()
                        val case = "$w / $locale / $fontScale / $size"
                        val row = rule.onNodeWithTag("recording_metadata_row", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        val actions = rule.onNodeWithTag("recording_actions", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        val area = rule.onNodeWithTag(APP_CONTENT_TEST_TAG).getUnclippedBoundsInRoot()
                        val factor = area.width.value / w.value
                        assertEquals("$case: actions must align right", row.right.value, actions.right.value, 1f)
                        assertTrue("$case: row outside window", row.left >= area.left && row.right <= area.right)
                        val whole = rule.onAllNodesWithTag("recording_duration_size", useUnmergedTree = true)
                        val parts = if (whole.fetchSemanticsNodes().isNotEmpty()) whole
                            else rule.onAllNodesWithTag("recording_metadata_part", useUnmergedTree = true)
                        assertTrue("$case: metadata missing", parts.fetchSemanticsNodes().isNotEmpty())
                        var metadataBottom = row.top
                        for (index in parts.fetchSemanticsNodes().indices) {
                            val node = parts[index]
                            node.assertIsDisplayed()
                            val layouts = mutableListOf<TextLayoutResult>()
                            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                            val layout = layouts.single()
                            assertEquals("$case: number wrapped", 1, layout.lineCount)
                            assertGlyphsInside(case, layout)
                            val bounds = node.getUnclippedBoundsInRoot()
                            assertTrue("$case: metadata outside row", bounds.left >= row.left && bounds.right <= row.right)
                            metadataBottom = maxOf(metadataBottom, bounds.bottom)
                            if (fontScale == 1f && size == 28_900_000L) {
                                assertTrue("$case: text must precede actions", bounds.right <= actions.left)
                                assertEquals("$case: text not vertically centered",
                                    (bounds.top + bounds.bottom).value / 2f,
                                    (actions.top + actions.bottom).value / 2f, 1f)
                            }
                        }
                        if (fontScale == 2f || size == Long.MAX_VALUE) {
                            assertTrue("$case: long or large text requires its own row", metadataBottom <= actions.top)
                        }
                        val config = Configuration(rule.activity.resources.configuration).apply { setLocale(language.value) }
                        val resources = rule.activity.createConfigurationContext(config).resources
                        var previousRight = row.left
                        for (id in listOf(R.string.gallery_play_cd, R.string.gallery_share_cd, R.string.gallery_delete_cd)) {
                            val button = rule.onNodeWithContentDescription(resources.getString(id, recording.displayName))
                            button.assertIsDisplayed()
                            val b = button.getUnclippedBoundsInRoot()
                            assertTrue("$case: target too small", b.width.value >= 48f * factor - 1f && b.height.value >= 48f * factor - 1f)
                            assertTrue("$case: action order changed", b.left >= previousRight)
                            previousRight = b.right
                        }
                        val name = rule.onNodeWithText(recording.displayName, useUnmergedTree = true).getUnclippedBoundsInRoot()
                        val badge = rule.onNodeWithText(str(R.string.gallery_recording_badge).uppercase(), useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        assertTrue("$case: badge must be below name and above metadata", name.bottom <= badge.top && badge.bottom <= row.top)
                    }
                }
            }
        }
    }

    /** Oracle: introduction uses the same outer inset even when legal copy forces scrolling. */
    @Test
    fun introductionKeepsItsFourGuttersAcrossLocalesAtLargeText() {
        scale.floatValue = 2f
        content(onboarding = true)
        for ((w, h) in listOf(360.dp to (780.dp - 72.dp), 411.dp to (731.dp - 72.dp))) {
            rule.runOnIdle { width.value = w; height.value = h }
            for (locale in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
                rule.runOnIdle { language.value = Locale.forLanguageTag(locale) }
                // Start at the top of the real production scroll container for each language.
                rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                    .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
                rule.waitForIdle()
                val area = rule.onNodeWithTag(APP_CONTENT_TEST_TAG).getUnclippedBoundsInRoot()
                val expected = 16f * area.width.value / width.value.value
                var card = rule.onNodeWithTag("onboarding_card").getUnclippedBoundsInRoot()
                assertEquals(expected, (card.left - area.left).value, 1f)
                assertEquals(expected, (area.right - card.right).value, 1f)
                assertEquals(expected, (card.top - area.top).value, 1f)
                scrollToEnd()
                card = rule.onNodeWithTag("onboarding_card").getUnclippedBoundsInRoot()
                assertEquals(expected, (area.bottom - card.bottom).value, 1f)
            }
        }
    }

    /**
     * Oracle: the production plate and body stay whole at 200% in the space the window grants on a
     * 360x708 screen. Laid out here because a Dialog window resets LocalDensity to the device's.
     */
    @Test
    fun confirmationPlateIsWholeAtTwoHundredPercentInSixLanguages() {
        var confirmed = 0
        var dismissed = 0
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply { setLocale(language.value) }
            CompositionLocalProvider(
                LocalContext provides LocalContext.current.createConfigurationContext(config),
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                AudioBlackboxTheme {
                    AvionicsCard(Modifier.widthIn(max = 360.dp * 0.92f).heightIn(max = 708.dp * 0.8f)) {
                        AvionicsCardHeaderBar(label = str(R.string.gallery_delete_confirm_title))
                        AvionicsConfirmationContent(
                            str(R.string.gallery_delete_confirm_body),
                            str(R.string.gallery_delete_confirm_action), { confirmed++ },
                            str(R.string.gallery_delete_cancel_action), { dismissed++ },
                        )
                    }
                }
            }
        }
        for (locale in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
            rule.runOnIdle { language.value = Locale.forLanguageTag(locale) }
            rule.waitForIdle()
            for (text in listOf(
                str(R.string.gallery_delete_confirm_title).uppercase(),
                str(R.string.gallery_delete_confirm_body),
                str(R.string.gallery_delete_confirm_action),
                str(R.string.gallery_delete_cancel_action),
            )) {
                val layouts = mutableListOf<TextLayoutResult>()
                rule.onNodeWithText(text, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals(2f, layouts.single().layoutInput.density.fontScale, 0f)
                assertGlyphsInside("$locale '$text'", layouts.single())
            }
            for (label in listOf(R.string.gallery_delete_confirm_action, R.string.gallery_delete_cancel_action)) {
                rule.onNodeWithText(str(label)).performScrollTo().assertIsDisplayed().performClick()
            }
        }
        assertEquals(6, confirmed)
        assertEquals(6, dismissed)
    }

    /** Oracle: the real delete dialog shows its translated title and both actions work. */
    @Test
    fun deleteDialogKeepsItsTitleAndBothActionsInSixLanguages() {
        destination.value = Destination.GALLERY
        content(deleteModal = true)
        for (locale in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
            rule.runOnIdle { language.value = Locale.forLanguageTag(locale) }
            val title = rule.onNodeWithText(str(R.string.gallery_delete_confirm_title).uppercase())
            val layouts = mutableListOf<TextLayoutResult>()
            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertGlyphsInside("$locale title", layouts.single())
            title.assertIsDisplayed()
            for (label in listOf(R.string.gallery_delete_confirm_action, R.string.gallery_delete_cancel_action)) {
                rule.onNodeWithText(str(label)).performScrollTo().assertIsDisplayed().performClick()
            }
        }
        assertEquals(6, deleteConfirmations)
        assertEquals(6, deleteCancellations)
    }

}
