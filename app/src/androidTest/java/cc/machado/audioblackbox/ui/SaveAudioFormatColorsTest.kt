package cc.machado.audioblackbox.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.ui.settings.SaveAudioFormatSection
import cc.machado.audioblackbox.ui.theme.*
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Regression oracles and their targeted production mutations:
 * - Remove field container colors: the CockpitSlate fill checks fail, before/after focus.
 * - Remove disabledTextColor from itemColors: the disabled Opus TextDim check fails.
 * - Remove the reason's explicit color: the reason TextMuted check fails (inherits disabled text).
 * - Remove popup border: the straight-edge blended CockpitBorderStrong pixel check fails.
 * - Popup shape has no reliable capture oracle here; see assertPopupBorder.
 * Other color assertions are smoke checks only: the theme already maps the M3 defaults to
 * those tokens (including the popup fill). They do not detect removal of explicit overrides.
 * Mutation verification requires CI connectedDebugAndroidTest: apply each mutation separately,
 * verify the named failure, then restore production and run clean. Not verified by compilation.
 */
class SaveAudioFormatColorsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun fieldUsesCockpitColorsBeforeAndAfterFocus() {
        render(opusAvailable = true)
        val field = rule.onNodeWithTag("saveFormatField")
        // Regression oracle: M3's transparent container exposes the CockpitPanel card instead.
        field.assertFillColor(CockpitSlate, atBottom = true)
        // Smoke checks: these colors also follow from the existing theme's M3 role mappings.
        field.assertContainsColor(TextStencil)
        rule.onNodeWithTag("saveFormatLabel", useUnmergedTree = true).assertContainsColor(TextMuted)
        rule.onNodeWithTag("saveFormatIcon", useUnmergedTree = true).assertContainsColor(TextMuted)

        field.performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // Regression oracle for the focused container override, independently of unfocused.
        field.assertFillColor(CockpitSlate, atBottom = true)
        // Smoke checks only (primary/onSurface/onSurfaceVariant already map to these tokens).
        field.assertContainsColor(FlightOrange)
        field.assertContainsColor(TextStencil)
        rule.onNodeWithTag("saveFormatLabel", useUnmergedTree = true).assertContainsColor(FlightOrange)
        rule.onNodeWithTag("saveFormatIcon", useUnmergedTree = true).assertContainsColor(TextMuted)
    }

    @Test fun popupUsesPanelAndEnabledAndDisabledTextTokens() {
        render(opusAvailable = false)
        openMenu()
        // Smoke checks: default surfaceContainer/onSurface already match these colors.
        rule.onNodeWithTag("saveFormatPopup").assertFillColor(CockpitPanel, popup = true)
        rule.onNodeWithTag("saveFormatAac").assertIsEnabled().assertContainsColor(TextStencil, popup = true)
        // Regression oracle: stock M3 menus have no explicit border.
        rule.onNodeWithTag("saveFormatPopup").assertPopupBorder()
        // Regression oracles: default disabled text is onSurface at 38%, not these opaque tokens.
        rule.onNodeWithTag("saveFormatOpus").assertIsNotEnabled().assertContainsColor(TextDim, popup = true)
        rule.onNodeWithTag("saveFormatReason", useUnmergedTree = true).assertContainsColor(TextMuted, popup = true)
    }

    @Test fun availableOpusUsesEnabledTextToken() {
        render(opusAvailable = true)
        openMenu()
        // Color smoke check only; the enabled/reason semantics still guard availability behavior.
        rule.onNodeWithTag("saveFormatOpus").assertIsEnabled().assertContainsColor(TextStencil, popup = true)
        rule.onNodeWithTag("saveFormatReason", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun render(opusAvailable: Boolean) {
        rule.setContent {
            AudioBlackboxTheme {
                SaveAudioFormatSection(SaveAudioFormat.AAC, opusAvailable, false) {}
            }
        }
    }

    private fun openMenu() {
        rule.onNodeWithText(rule.activity.getString(R.string.settings_save_audio_format)).performClick()
        // The #577 cause is unconfirmed. The last frame may not have been presented by the
        // popup window even if Compose advanced. Observe its node before advancing the clock.
        rule.onNodeWithTag("saveFormatPopup").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(500L)
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertPopupBorder() {
        val pixels = drawPopupNode().toPixelMap()
        // The tagged Column includes menu padding and shares the Surface's outer bounds.
        // Sample the center of the 1dp stroke on a straight edge, clear of text and corners.
        val edgeX = with(rule.density) { 0.5.dp.toPx().toInt() }
        val expectedBorder = CockpitBorderStrong.compositeOver(CockpitPanel)
        val actualBorder = pixels[edgeX, pixels.height / 2]
        assertTrue(
            "Popup border regression oracle: expected $expectedBorder, got $actualBorder",
            colorsWithinTolerance(expectedBorder, actualBorder),
        )

        // No corner/shape pixel oracle. CI run 45599862657 showed that capturing the tagged
        // popup content does not expose the area outside CARD_SHAPE's arc as transparent (the
        // corner pixel read back as opaque CockpitPanel), so a corner check would test the
        // capture mechanism, not the shape. The border above is the popup's regression oracle:
        // stock M3 menus draw no border, so reverting fails it.
    }

    // Skia's 8-bit blending can round differently from Color.compositeOver; allow ±3 per
    // channel for translucent composites, while keeping opaque glyph/fill checks exact.
    private fun colorsWithinTolerance(expected: Color, actual: Color): Boolean {
        val expectedArgb = expected.toArgb()
        val actualArgb = actual.toArgb()
        return listOf(24, 16, 8, 0).all { shift ->
            kotlin.math.abs(((expectedArgb ushr shift) and 0xff) -
                ((actualArgb ushr shift) and 0xff)) <= 3
        }
    }

    // Sample the middle of empty padding, away from text, borders and rounded corners.
    // Searching the entire popup for a fill could accidentally match the card behind a corner.
    private fun SemanticsNodeInteraction.assertFillColor(
        expected: Color,
        atBottom: Boolean = false,
        popup: Boolean = false,
    ) {
        val pixels = if (popup) drawPopupNode().toPixelMap() else captureToImage().toPixelMap()
        val inset = with(rule.density) { 4.dp.roundToPx() }
        val y = if (atBottom) pixels.height - inset else inset
        val direct = pixels[pixels.width / 2, y].toArgb()
        if (popup && direct != expected.toArgb()) {
            val presented = captureToImage().toPixelMap()
            val presentedArgb = presented[presented.width / 2, inset].toArgb()
            assertEquals(
                "Resolved popup fill: direct=${argb(direct)}, captureToImage=${argb(presentedArgb)}",
                expected.toArgb(), direct,
            )
        } else assertEquals("Resolved surface fill", expected.toArgb(), direct)
    }

    // Interior glyph/fill pixels are exact; edge antialiasing is deliberately not an oracle.
    // Comparing ARGB accounts for the screenshot's 8-bit color quantization.
    private fun SemanticsNodeInteraction.assertContainsColor(expected: Color, popup: Boolean = false) {
        val pixels = if (popup) drawPopupNode().toPixelMap() else captureToImage().toPixelMap()
        val argb = expected.toArgb()
        var found = false
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y].toArgb() == argb) found = true
            }
        }
        assertTrue("Rendered node must contain cockpit color $expected", found)
    }

    private fun argb(color: Int): String = "#%08X".format(color)

    /** Draw the actual Popup window tree, bypassing its last presented SurfaceFlinger frame. */
    private fun SemanticsNodeInteraction.drawPopupNode(): ImageBitmap {
        val node = fetchSemanticsNode()
        val semanticsRoot = node.root ?: error("Popup semantics node has no root")
        return rule.runOnUiThread {
            val composeRoot = semanticsRoot as? View
                ?: error("Popup semantics root is not an Android View: ${semanticsRoot.javaClass.name}")
            val expectedWindowRoot = composeRoot.rootView
            check(expectedWindowRoot !== rule.activity.window.decorView.rootView) {
                "Popup node resolved to the Activity window, not a Popup window"
            }
            val candidates = WindowInspector.getGlobalWindowViews().filter { it === expectedWindowRoot }
            check(candidates.size == 1) {
                "Expected exactly one Popup window root for the node; found ${candidates.size}. " +
                    "Root=${expectedWindowRoot.javaClass.name}, global=" +
                    WindowInspector.getGlobalWindowViews().map { it.javaClass.name }
            }
            val window = candidates.single()
            val bounds = node.boundsInWindow
            val left = bounds.left.roundToInt()
            val top = bounds.top.roundToInt()
            val right = bounds.right.roundToInt()
            val bottom = bounds.bottom.roundToInt()
            check(left >= 0 && top >= 0 && right <= window.width && bottom <= window.height &&
                right > left && bottom > top) {
                "Popup node bounds $bounds outside window ${window.width}x${window.height}"
            }
            val full = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
            window.draw(Canvas(full))
            Bitmap.createBitmap(full, left, top, right - left, bottom - top).asImageBitmap()
        }
    }
}
