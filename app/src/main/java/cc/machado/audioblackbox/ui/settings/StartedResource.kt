package cc.machado.audioblackbox.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Acquires only after the composition is applied and the screen is started. */
@Composable
internal fun <T : Any> rememberStartedResource(
    lifecycle: Lifecycle,
    key: Any,
    acquire: () -> T?,
    release: (T) -> Unit,
): T? {
    var resource by remember(lifecycle, key) { mutableStateOf<T?>(null) }
    DisposableEffect(lifecycle, key) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (resource == null) resource = acquire()
                Lifecycle.Event.ON_STOP -> {
                    resource?.let(release)
                    resource = null
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && resource == null)
            resource = acquire()
        onDispose {
            lifecycle.removeObserver(observer)
            resource?.let(release)
            resource = null
        }
    }
    return resource
}
