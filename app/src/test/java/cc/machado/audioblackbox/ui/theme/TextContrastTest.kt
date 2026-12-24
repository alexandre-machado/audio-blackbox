package cc.machado.audioblackbox.ui.theme

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TextContrastTest {
    private fun luminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val value = channel.toDouble()
            return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(color.red) +
            0.7152 * linear(color.green) +
            0.0722 * linear(color.blue)
    }

    private fun contrast(first: Color, second: Color): Double {
        val brighter = maxOf(luminance(first), luminance(second))
        val darker = minOf(luminance(first), luminance(second))
        return (brighter + 0.05) / (darker + 0.05)
    }

    /** Oracle: reverting TextDim to #64748B makes the raised-panel assertion fail (~3.34:1). */
    @Test
    fun informativeDimTextMeetsAaOnBothPanelSurfaces() {
        for (background in listOf(CockpitPanel, CockpitPanelRaised)) {
            assertTrue(
                "TextDim contrast must reach 4.5:1",
                contrast(TextDim, background) >= 4.5,
            )
        }
    }

    /** Oracle: the actual common text roles, notice and orange-key ink all reach 4.5:1. */
    @Test
    fun v3TextAndActionInkMeetAaOnTheirRealSurfaces() {
        for (background in listOf(CockpitSlate, CockpitPanel, CockpitWell, CockpitPanelRaised)) {
            for (foreground in listOf(TextStencil, TextMuted, TextDim, TextSoft)) {
                assertTrue("$foreground on $background", contrast(foreground, background) >= 4.5)
            }
        }
        for ((hue, fill) in listOf(FlightOrange to FlightOrangeContainer, WarningRed to WarningRedGlow)) {
            assertTrue("tag text over its actual tinted fill",
                contrast(avionicsTagTextColor(hue), fill.compositeOver(CockpitPanel)) >= 4.5)
        }
        assertTrue("theme CTA ink on its actual fill",
            contrast(CockpitColorScheme.onPrimary, CockpitColorScheme.primary) >= 4.5)
        assertTrue("orange header on cockpit ground", contrast(FlightOrange, CockpitSlate) >= 4.5)
        assertTrue("orange option on recessed well", contrast(FlightOrange, CockpitWell) >= 4.5)
        assertTrue("error title on chassis", contrast(WarningRed, CockpitPanel) >= 4.5)
    }

    @Test
    fun composeDimTokenMatchesDesignSpec() {
        val css = File("../docs/design/index.html").readText()
        val hex = Regex("--color-text-dim:\\s*#([0-9A-Fa-f]{6})")
            .find(css)?.groupValues?.get(1)
        assertTrue("missing design-system dim token", hex != null)
        val expected = Color((0xFF000000L or hex!!.toLong(16)).toInt())
        assertTrue("Compose TextDim differs from design spec", TextDim == expected)
    }
}
