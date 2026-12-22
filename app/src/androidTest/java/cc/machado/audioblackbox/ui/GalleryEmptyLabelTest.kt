package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import cc.machado.audioblackbox.R
import java.util.Locale
import org.junit.Rule
import org.junit.Test

/** Oracle: the rendered empty state must name the actual visible Save button in every locale. */
class GalleryEmptyLabelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun verify(tag: String) {
        val config = Configuration(rule.activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        }
        val context = rule.activity.createConfigurationContext(config)
        rule.setContent {
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides context,
            ) {
                CompactHarnessApp(Destination.GALLERY)
            }
        }
        val expected = context.getString(
            R.string.gallery_empty_body,
            context.getString(R.string.dashboard_panel_save_label),
        )
        rule.onNodeWithText(expected).assertExists()
    }

    @Test fun english() = verify("en")
    @Test fun portuguese() = verify("pt-BR")
    @Test fun spanish() = verify("es")
    @Test fun french() = verify("fr")
    @Test fun german() = verify("de")
    @Test fun italian() = verify("it")
}
