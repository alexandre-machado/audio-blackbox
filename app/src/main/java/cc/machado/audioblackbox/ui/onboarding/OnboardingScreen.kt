package cc.machado.audioblackbox.ui.onboarding

import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.permissions.OnboardingStep
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.SCREEN_GUTTER
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.primaryCtaButtonColors

/**
 * Renders the onboarding step handed to it by [PermissionResolver.resolveNextStep]. This
 * composable itself holds no state and makes no Android permission/settings calls directly --
 * every action is a callback supplied by the caller (the Activity), which is the only layer
 * allowed to touch the real permission/battery APIs.
 *
 * Issue #213: [OnboardingStep.REQUEST_RECORD_AUDIO], [OnboardingStep.REQUEST_NOTIFICATIONS] and
 * [OnboardingStep.REQUEST_BATTERY_OPTIMIZATION] render nothing here -- the caller launches the
 * real OS prompt/Intent as a side effect of the step changing, so the user sees the native
 * dialog directly with no app-drawn page underneath it.
 */
@Composable
fun OnboardingScreen(
    step: OnboardingStep,
    modifier: Modifier = Modifier,
    onAcceptConsent: () -> Unit = {},
    onDeclineConsent: () -> Unit = {},
    onOpenPrivacyPolicy: () -> Unit = {},
    onRequestRecordAudio: () -> Unit = {},
    onRequestNotifications: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
) {
    when (step) {
        OnboardingStep.CONSENT -> ConsentStepContent(
            modifier = modifier,
            onAccept = onAcceptConsent,
            onDecline = onDeclineConsent,
            onOpenPrivacyPolicy = onOpenPrivacyPolicy,
        )

        OnboardingStep.AUDIO_RATIONALE -> OnboardingStepContent(
            modifier = modifier,
            headerLabel = stringResource(R.string.onboarding_card_permissions_label),
            title = stringResource(R.string.onboarding_audio_title),
            body = stringResource(R.string.onboarding_audio_body),
            primaryLabel = stringResource(R.string.onboarding_audio_grant),
            onPrimaryClick = onRequestRecordAudio,
        )

        OnboardingStep.AUDIO_PERMANENTLY_DENIED -> OnboardingStepContent(
            modifier = modifier,
            headerLabel = stringResource(R.string.onboarding_card_permissions_label),
            title = stringResource(R.string.onboarding_audio_denied_title),
            body = stringResource(R.string.onboarding_audio_denied_body),
            primaryLabel = stringResource(R.string.onboarding_open_settings),
            onPrimaryClick = onOpenAppSettings,
        )

        OnboardingStep.NOTIFICATIONS_RATIONALE -> OnboardingStepContent(
            modifier = modifier,
            headerLabel = stringResource(R.string.onboarding_card_permissions_label),
            title = stringResource(R.string.onboarding_notifications_title),
            body = stringResource(R.string.onboarding_notifications_body),
            primaryLabel = stringResource(R.string.onboarding_notifications_grant),
            onPrimaryClick = onRequestNotifications,
        )

        OnboardingStep.NOTIFICATIONS_PERMANENTLY_DENIED -> OnboardingStepContent(
            modifier = modifier,
            headerLabel = stringResource(R.string.onboarding_card_permissions_label),
            title = stringResource(R.string.onboarding_notifications_denied_title),
            body = stringResource(R.string.onboarding_notifications_denied_body),
            primaryLabel = stringResource(R.string.onboarding_open_settings),
            onPrimaryClick = onOpenAppSettings,
        )

        OnboardingStep.REQUEST_RECORD_AUDIO,
        OnboardingStep.REQUEST_NOTIFICATIONS,
        OnboardingStep.REQUEST_BATTERY_OPTIMIZATION,
        OnboardingStep.DONE -> Unit
    }
}

/**
 * The single consent screen (issue #213). Combines what used to be three full-screen steps
 * (legal notice, audio rationale, notifications rationale) into one prominent disclosure that
 * covers why (continuous background capture), what (rolling in-memory buffer) and how (never
 * transmitted, written to disk only on explicit Save) before any permission is requested --
 * Play's prominent-disclosure policy, see `docs/release/play-store.md`. The decline action is
 * the compliance-critical part: it must be as visible as accept, and it must exit without
 * recording consent.
 */
@Composable
private fun ConsentStepContent(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(SCREEN_GUTTER),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AvionicsCard(
            modifier = Modifier.fillMaxWidth().testTag("onboarding_card"),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AvionicsCardHeaderBar(
                    label = stringResource(R.string.onboarding_card_consent_label),
                )
                Text(
                    text = stringResource(R.string.onboarding_consent_title),
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                )
                Text(
                    text = stringResource(R.string.onboarding_consent_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted,
                )
                TextButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = onOpenPrivacyPolicy,
                    modifier = Modifier.align(Alignment.Start).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_consent_privacy_link),
                        color = FlightOrange,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = onAccept,
                        colors = primaryCtaButtonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.onboarding_consent_accept),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = onDecline,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.onboarding_consent_decline))
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStepContent(
    headerLabel: String,
    title: String,
    body: String,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryLabel: String? = null,
    onSecondaryClick: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(SCREEN_GUTTER),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AvionicsCard(
            modifier = Modifier.fillMaxWidth().testTag("onboarding_card"),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AvionicsCardHeaderBar(
                    label = headerLabel,
                )
                Text(
                    text = title,
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = onPrimaryClick,
                        colors = primaryCtaButtonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = primaryLabel,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (secondaryLabel != null) {
                        OutlinedButton(
                            shape = RoundedCornerShape(RADIUS_SM),
                            onClick = onSecondaryClick,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(text = secondaryLabel)
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingScreenConsentPreview() {
    AudioBlackboxTheme {
        OnboardingScreen(step = OnboardingStep.CONSENT)
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingScreenAudioRationalePreview() {
    AudioBlackboxTheme {
        OnboardingScreen(step = OnboardingStep.AUDIO_RATIONALE)
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingScreenAudioPermanentlyDeniedPreview() {
    AudioBlackboxTheme {
        OnboardingScreen(step = OnboardingStep.AUDIO_PERMANENTLY_DENIED)
    }
}
