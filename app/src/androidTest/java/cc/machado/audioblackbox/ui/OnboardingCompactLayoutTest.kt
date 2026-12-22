package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.permissions.OnboardingStep
import cc.machado.audioblackbox.ui.onboarding.OnboardingScreen
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A 360x320dp viewport and 200% text expose consent actions hidden by a non-scrolling card. */
class OnboardingCompactLayoutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun consentActionsRemainReachableInCompactFrenchAtTwoHundredPercentFontScale() {
        val french = Locale.FRENCH
        val config = Configuration(rule.activity.resources.configuration).apply {
            setLocale(french)
            fontScale = 2f
        }
        val context = rule.activity.createConfigurationContext(config)
        var accepted = 0
        var declined = 0
        rule.setContent {
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides context,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                Box(androidx.compose.ui.Modifier.requiredSize(COMPACT_WINDOW_WIDTH, COMPACT_WINDOW_HEIGHT)) {
                    OnboardingScreen(
                        step = OnboardingStep.CONSENT,
                        onAcceptConsent = { accepted++ },
                        onDeclineConsent = { declined++ },
                    )
                }
            }
        }
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        for ((label, isAccept) in listOf(
            context.getString(R.string.onboarding_consent_accept) to true,
            context.getString(R.string.onboarding_consent_decline) to false,
        )) {
            val action = rule.onNodeWithText(label)
            action.performScrollTo()
            action.assertIsDisplayed()
            val bounds = action.getUnclippedBoundsInRoot()
            assertTrue(
                "$label is outside the compact viewport: $bounds",
                bounds.top >= root.top && bounds.bottom <= root.top + COMPACT_WINDOW_HEIGHT,
            )
            action.performClick()
            if (isAccept) assertEquals(1, accepted) else assertEquals(1, declined)
        }
    }
}
