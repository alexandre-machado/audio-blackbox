package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.ui.dashboard.SegmentRow
import cc.machado.audioblackbox.ui.dashboard.VuRack
import cc.machado.audioblackbox.ui.settings.QualityPresetOption
import cc.machado.audioblackbox.ui.settings.QualityPresetSection
import cc.machado.audioblackbox.ui.settings.SettingsHeader
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CautionAmberDim
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import cc.machado.audioblackbox.ui.theme.SCREEN_GUTTER
import cc.machado.audioblackbox.ui.theme.SECTION_SPACING
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextStencil
import java.io.File
import java.util.Locale
import org.junit.Rule
import org.junit.Test

/** Local design capture only. Nothing in the app routes audio or persists a choice here. */
class AudioInputPreviewCaptureTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private enum class State(val file: String) {
        HEADSET_IN_USE("fone-em-uso"),
        FALLBACK("retorno-ao-padrao"),
        NO_SAMPLE_STOPPED("fone-sem-medicao-parado"),
    }

    @Test fun captureThreeSettingsStatesAtBothWidthsAndLargeFont() {
        val configuration = Configuration(rule.activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("pt-BR"))
        }
        val context = rule.activity.createConfigurationContext(configuration)
        var width by mutableIntStateOf(360)
        var state by mutableStateOf(State.HEADSET_IN_USE)
        rule.setContent {
            val viewportConfiguration = Configuration(configuration).apply {
                screenWidthDp = width
                screenHeightDp = 800
            }
            CompositionLocalProvider(LocalConfiguration provides viewportConfiguration,
                LocalContext provides context,
                LocalDensity provides Density(2f, 1.3f)) {
                AudioBlackboxTheme {
                    Box(Modifier.requiredSize(width.dp, 800.dp).testTag("audioInputViewport")) {
                        AppScaffold(Destination.SETTINGS, {}, true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(SCREEN_GUTTER),
                                verticalArrangement = Arrangement.spacedBy(SECTION_SPACING)) {
                                SettingsHeader()
                                QualityPresetSection(listOf(
                                    QualityPresetOption(QualityPreset.VOICE, 90, true),
                                    QualityPresetOption(QualityPreset.BALANCED, 45, false),
                                    QualityPresetOption(QualityPreset.HIGH_FIDELITY, 20, false),
                                ), {})
                                AudioInputPreviewCard(state)
                            }
                        }
                    }
                }
            }
        }
        val output = File(rule.activity.filesDir, "screenshots").apply { mkdirs() }
        for (screenWidth in listOf(360, 412)) for (sampleState in State.entries) {
            rule.runOnIdle { width = screenWidth; state = sampleState }
            rule.onNodeWithTag("audioInputCard").performScrollTo()
            rule.waitForIdle()
            val bitmap = rule.onNodeWithTag("audioInputViewport").captureToImage().asAndroidBitmap()
            File(output, "origem-${screenWidth}-${sampleState.file}.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Composable private fun AudioInputPreviewCard(state: State) {
        AvionicsCard(Modifier.fillMaxWidth().testTag("audioInputCard")) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AvionicsCardHeaderBar("Origem do áudio")
                Text("Vale na hora, mesmo gravando.",
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Text("PRÉVIA · NÍVEIS ILUSTRATIVOS",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = CautionAmber)
                SourceRow("Automático", "Usa o microfone escolhido pelo aparelho",
                    selected = false)
                SourceRow("Microfone do aparelho", when (state) {
                    State.HEADSET_IN_USE -> "Conectado · não está em uso"
                    State.FALLBACK -> "Em uso"
                    State.NO_SAMPLE_STOPPED -> "Disponível · gravação desligada"
                }, selected = false, live = state == State.FALLBACK,
                    history = if (state == State.FALLBACK) null else "-34 dBFS · há 12 min")
                SourceRow("Fone Bluetooth", when (state) {
                    State.HEADSET_IN_USE -> "Em uso"
                    State.FALLBACK -> "Desconectado · volta quando reconectar"
                    State.NO_SAMPLE_STOPPED -> "Conectado · não está em uso"
                }, selected = true,
                    live = state == State.HEADSET_IN_USE,
                    history = if (state == State.FALLBACK) "-26 dBFS · há 5 min" else null,
                    showTest = state == State.NO_SAMPLE_STOPPED)
                if (state == State.FALLBACK) {
                    Surface(color = CautionAmberDim, shape = MaterialTheme.shapes.small) {
                        Text("O microfone escolhido ficou indisponível. Voltamos ao microfone do aparelho.",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                            color = TextStencil)
                    }
                }
                if (state == State.HEADSET_IN_USE) {
                    Text("O microfone Bluetooth pode limitar a gravação a 16 kHz e reduzir a qualidade da música no fone.",
                        style = MaterialTheme.typography.bodySmall, color = CautionAmber)
                }
            }
        }
    }

    @Composable private fun SourceRow(title: String, status: String, selected: Boolean,
        live: Boolean = false, history: String? = null, showTest: Boolean = false) {
        InstrumentWell(selected = selected, spacing = 4.dp, verticalPadding = 6.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = {},
                    colors = RadioButtonDefaults.colors(selectedColor = FlightOrange))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold, color = TextStencil)
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (live) AvionicsGreen else TextMuted)
                }
            }
            if (live) VuRack(0.65f)
            else if (history != null) {
                Text("MÉDIA ANTERIOR · $history",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = TextMuted)
                SegmentRow(20, 8, { TextDim }, CockpitRivetBorder, 16.dp, 3.dp)
            } else if (showTest) {
                Text("Sem medição anterior", style = MaterialTheme.typography.bodySmall,
                    color = TextMuted)
                TextButton(onClick = {}) { Text("Toque para testar", color = FlightOrange) }
            }
        }
    }
}
