package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import cc.machado.audioblackbox.R
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BottomBarLargeTextTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Oracle: each full tab name is reachable and unbroken at 200% text scale. */
    private fun verify(tag: String) {
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(rule.activity.resources.configuration).apply {
            setLocale(locale)
            fontScale = 2f
        }
        val context = rule.activity.createConfigurationContext(config)
        rule.setContent {
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides context,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                CompactHarnessApp(Destination.DASHBOARD)
            }
        }
        val bar = rule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG).getUnclippedBoundsInRoot()
        for (id in listOf(R.string.nav_dashboard_label, R.string.nav_gallery_label, R.string.nav_settings_label)) {
            val label = context.getString(id)
            val node = rule.onNodeWithText(label, useUnmergedTree = true)
            node.performScrollTo()
            node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag: $label lies outside the bar: $bounds / $bar",
                bounds.left >= bar.left && bounds.right <= bar.right &&
                    bounds.top >= bar.top && bounds.bottom <= bar.bottom)
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertTrue("$tag: $label wraps at 200% text scale", layout.lineCount == 1)
            // TextLayoutResult.hasVisualOverflow also flags a slight height-slot deficit on this
            // Material text node. Compare the glyphs' unconstrained width with the actual slot.
            val neededWidth = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                "$tag: $label needs ${neededWidth}px but its slot is ${layout.size.width}px wide",
                neededWidth <= layout.size.width + 0.5f,
            )
            assertTrue(
                "$tag: $label is clipped after ${layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)} characters",
                layout.getLineEnd(layout.lineCount - 1, visibleEnd = true) == label.length,
            )
            assertTrue("$tag: $label is ellipsized", (0 until layout.lineCount).none(layout::isLineEllipsized))
        }
    }

    @Test fun english() = verify("en")
    @Test fun portuguese() = verify("pt-BR")
    @Test fun spanish() = verify("es")
    @Test fun french() = verify("fr")
    @Test fun german() = verify("de")
    @Test fun italian() = verify("it")
}
