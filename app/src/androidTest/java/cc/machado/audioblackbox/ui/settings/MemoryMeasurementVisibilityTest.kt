package cc.machado.audioblackbox.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import cc.machado.audioblackbox.ui.settingsFixture
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import org.junit.Rule
import org.junit.Test

class MemoryMeasurementVisibilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun sectionHiddenForFinalVersion() {
        rule.setContent {
            AudioBlackboxTheme {
                SettingsScreen(settingsFixture(), {}, {}, {}, {}, showMeasurement = false)
            }
        }
        rule.onNodeWithTag("memory_measurement_section").assertDoesNotExist()
    }

    @Test fun sectionShownForTestVersion() {
        rule.setContent {
            AudioBlackboxTheme {
                SettingsScreen(settingsFixture(), {}, {}, {}, {}, showMeasurement = true)
            }
        }
        rule.onNodeWithTag("memory_measurement_section").assertExists()
    }
}
