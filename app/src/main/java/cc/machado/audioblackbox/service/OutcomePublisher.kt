package cc.machado.audioblackbox.service

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/**
 * Publishes every engine state at once and acknowledges a short-lived outcome after
 * [visibleMillis]. A newer state cancels that wait: with a plain `collect`, a Save or Live started
 * inside the window stayed unpublished until it ended, and the late acknowledgement then erased
 * the second result before anyone saw it.
 */
internal suspend fun <T> publishOutcomes(
    states: Flow<T>,
    visibleMillis: Long,
    expires: (T) -> Boolean,
    publish: (T) -> Unit,
    acknowledge: (T) -> Unit,
) = states.collectLatest { state ->
    publish(state)
    if (expires(state)) {
        delay(visibleMillis)
        acknowledge(state)
    }
}
