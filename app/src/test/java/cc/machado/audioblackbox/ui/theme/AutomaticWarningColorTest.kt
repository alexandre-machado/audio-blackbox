package cc.machado.audioblackbox.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticWarningColorTest {
    @Test fun amberContrastsWithTheActualCockpitBackgrounds() {
        assertTrue("dashboard warning contrast", contrast(CautionAmber, CockpitSlate) >= 4.5f)
        assertTrue("Settings warning contrast", contrast(CautionAmber, CockpitPanel) >= 4.5f)
    }

    private fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
