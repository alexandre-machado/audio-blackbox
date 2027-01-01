package cc.machado.audioblackbox.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartedResourceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun callbackIsRegisteredOnlyAfterEntryAndReleasedOnStopAndExit() {
        lateinit var registry: LifecycleRegistry
        val owner = object : LifecycleOwner { override val lifecycle: Lifecycle get() = registry }
        registry = LifecycleRegistry(owner)
        var show by mutableStateOf(false)
        var acquisitions = 0
        var releases = 0
        rule.setContent {
            if (show) rememberStartedResource(registry, "input-monitor",
                acquire = { acquisitions++; Any() },
                release = { releases++ })
        }
        rule.runOnIdle { registry.currentState = Lifecycle.State.STARTED }
        assertEquals(0, acquisitions)
        rule.runOnIdle { show = true }
        rule.waitForIdle()
        assertEquals(1, acquisitions)
        rule.runOnIdle { registry.currentState = Lifecycle.State.CREATED }
        rule.waitForIdle()
        assertEquals(1, releases)
        rule.runOnIdle { registry.currentState = Lifecycle.State.STARTED }
        rule.waitForIdle()
        assertEquals(2, acquisitions)
        rule.runOnIdle { show = false }
        rule.waitForIdle()
        assertEquals(2, releases)
    }
}
