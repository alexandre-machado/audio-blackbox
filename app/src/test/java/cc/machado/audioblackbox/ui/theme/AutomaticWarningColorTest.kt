package cc.machado.audioblackbox.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticWarningColorTest {
    @Test fun warningMeetsTextContrastOnLightCanvasAndDarkSettingsCard() {
        val light = automaticMemoryDashboardWarningColor(darkSystem = false)
        assertEquals(CautionAmberDim, light)
        assertTrue("light dashboard warning contrast", contrast(light, Color.White) >= 4.5f)
        assertEquals(CautionAmber, automaticMemoryDashboardWarningColor(darkSystem = true))
        assertTrue("dark dashboard warning contrast", contrast(CautionAmber, CockpitSlate) >= 4.5f)
        assertTrue("Settings warning contrast", contrast(CautionAmber, CockpitPanel) >= 4.5f)
    }

    private fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
