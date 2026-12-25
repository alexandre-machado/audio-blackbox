package cc.machado.audioblackbox.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareSpareTest {
    @Test
    fun `every spare pixel is handed out by weight`() {
        assertEquals(listOf(25, 0, 75), shareSpare(100, listOf(1f, 0f, 3f)))
        for (spare in 0..500) assertEquals(spare, shareSpare(spare, listOf(1f, 0.6f, 3f, 0.3f, 0.3f)).sum())
    }

    @Test
    fun `nothing is shared without spare height or weights`() {
        assertEquals(listOf(0, 0), shareSpare(-40, listOf(1f, 2f)))
        assertEquals(listOf(0, 0), shareSpare(40, listOf(0f, 0f)))
    }
}
