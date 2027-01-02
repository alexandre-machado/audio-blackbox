package cc.machado.audioblackbox.notice

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoticePersistenceInstrumentedTest {
    @Test fun wrongStoredValueTypeIsClearedBeforeNoticeCenterStarts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("cockpit_notices", Context.MODE_PRIVATE)
        try {
            assertTrue(prefs.edit().clear().putString("item_SAVE_FAILED", "wrong type").commit())
            val center = NoticeCenter(SharedPrefsNoticePersistence(context))
            assertEquals(emptyList<NoticeEntry>(), center.state.value.entries)
            assertTrue(prefs.all.isEmpty())
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
