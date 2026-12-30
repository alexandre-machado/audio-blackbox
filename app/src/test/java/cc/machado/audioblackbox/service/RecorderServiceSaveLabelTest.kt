package cc.machado.audioblackbox.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The mandatory regression test issue #121 requires: [RecorderService.resolveSavedMinutes] is the
 * single oracle both [RecorderService.handleSave] (the exported file's `_Nmin` name) and
 * [RecorderNotification.build] (the notification's "Save last N min" action label) now use to
 * decide what "N" means, replacing the 5/15/30-minute selector that used to make this trivially
 * true (an option could only ever be tapped once the buffer held that much audio in full).
 *
 * Lifted from the closed PR #124 (`feat/121-retire-window-selector`), adapted to current `main`
 * (issue #129).
 *
 * Pinned here against real arithmetic, not a re-derivation of the production formula: each
 * expected value is computed independently (buffered milliseconds divided by 60,000, floored) so
 * a regression that silently swaps in [RecorderService.handleSave]'s configured capacity instead
 * of the actually-buffered amount -- exactly the "N min promised, less delivered" bug class this
 * issue closes -- fails this test.
 */
class RecorderServiceSaveLabelTest {
    @Test fun automaticSaveRequestsEveryRetainedMillisecondIncludingPauseGaps() {
        assertEquals(5 * 60_000L + 37_123L + 8_000L,
            RecorderService.requestedSaveDurationMillis(true, 5, 5 * 60_000L + 37_123L, 8_000L))
        assertEquals(5 * 60_000L,
            RecorderService.requestedSaveDurationMillis(false, 5, 5 * 60_000L + 37_123L, 8_000L))
    }

    @Test
    fun `an empty buffer resolves to 0 saved minutes, never the configured capacity`() {
        assertEquals(0, RecorderService.resolveSavedMinutes(bufferedMillis = 0L, capacityMinutes = 30))
    }

    @Test
    fun `a partially-filled buffer resolves to its own floored minute count, not the configured capacity`() {
        // 4:32 buffered, of a 30 min configured capacity -- must resolve to 4, never 30.
        val bufferedMillis = 4 * 60_000L + 32_000L
        assertEquals(
            "a partial buffer must be labeled by what is actually buffered -- labeling it with " +
                "the configured capacity instead would name a file _30min.m4a that actually " +
                "holds 4:32 of audio",
            4,
            RecorderService.resolveSavedMinutes(bufferedMillis, capacityMinutes = 30),
        )
    }

    @Test
    fun `a partial buffer that has not yet reached one full minute resolves to 0, not 1`() {
        // 45 seconds buffered must floor to 0 min, not round up to 1 -- rounding up would still
        // be a promise ("1 min") the file does not keep.
        assertEquals(0, RecorderService.resolveSavedMinutes(bufferedMillis = 45_000L, capacityMinutes = 30))
    }

    @Test
    fun `a full buffer resolves to exactly the configured capacity`() {
        assertEquals(30, RecorderService.resolveSavedMinutes(bufferedMillis = 30 * 60_000L, capacityMinutes = 30))
    }

    @Test
    fun `a buffered reading above capacity is clamped down, never reported as more than what was requested`() {
        // Defensive: a momentarily stale reading (e.g. racing a capacity shrink) must not resolve
        // to more minutes than the export itself will ever actually request.
        assertEquals(30, RecorderService.resolveSavedMinutes(bufferedMillis = 45 * 60_000L, capacityMinutes = 30))
    }

    // ---- resolveSavedSeconds (issue #129 follow-up: the sub-minute filename/label oracle) ----

    @Test
    fun `resolveSavedSeconds floors an empty buffer to 0`() {
        assertEquals(0, RecorderService.resolveSavedSeconds(bufferedMillis = 0L))
    }

    @Test
    fun `resolveSavedSeconds floors a sub-minute buffer to whole seconds, never rounding up`() {
        // 45.9s buffered must floor to 45, not round to 46.
        assertEquals(45, RecorderService.resolveSavedSeconds(bufferedMillis = 45_900L))
    }

    @Test
    fun `resolveSavedSeconds clamps a full-minute-or-more reading to 59, never to 60`() {
        // 60s must never render as "60s" (that would just be the 1min case misrepresented as
        // seconds); this is a defensive clamp -- callers are only expected to invoke this once
        // resolveSavedMinutes has already resolved to 0.
        assertEquals(59, RecorderService.resolveSavedSeconds(bufferedMillis = 60_000L))
    }
}
