package cc.machado.audioblackbox.export

import android.net.Uri
import android.content.ContentUris
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.RingBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaStoreSinkBoundedCommitTest {
    /** A refused IS_PENDING clear must surface an error, preserve the Save floor and delete the
     * pending row. Deleting the same URI afterward must find nothing left. */
    @Test fun refusedPublicationLeavesNoPartialRecording() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(16_000, 1)
        val ring = RingBuffer(config.bytesPerSecond * 2, initialConfig = config)
        ring.write(ByteArray(config.bytesPerSecond) { 1 })
        var pendingUri: Uri? = null
        val sink = MediaStoreSink(context, publishBounded = { _, uri, _ ->
            pendingUri = uri
            0
        })
        try {
            val engine = ExportEngine(config = config, readSinceProvider = ring::readSince,
                writeCursorProvider = ring::writeCursor,
                oldestCursorProvider = ring::oldestCursor,
                capacityBytesProvider = { ring.capacityBytes },
                exportFloorAdvancerProvider = { ring::advanceExportFloor },
                estimateTimestampProvider = ring::estimateTimestamp,
                gapsProvider = { emptyList() }, sink = sink, payloadEncoder = WavPayloadEncoder)

            val result = engine.export(1_000, 1)

            assertTrue("$result", result is ExportState.Error)
            assertEquals(ExportFailureReason.WRITE_FAILED, (result as ExportState.Error).reason)
            assertEquals(0L, ring.exportFloor())
            val uri = checkNotNull(pendingUri)
            // Query the collection with pending rows included: a second delete on an already
            // removed direct URI throws SecurityException on API 30 instead of returning zero.
            val collection = MediaStore.setIncludePending(MediaStore.Audio.Media.getContentUri(
                MediaStore.VOLUME_EXTERNAL_PRIMARY))
            context.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media._ID} = ?",
                arrayOf(ContentUris.parseId(uri).toString()), null).use { cursor ->
                assertTrue("partial pending row survived abort", cursor != null && !cursor.moveToFirst())
            }
        } finally {
            pendingUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
    }
}
