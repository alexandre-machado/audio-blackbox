package cc.machado.audioblackbox.export

import android.net.Uri
import android.content.ContentUris
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.RingBuffer
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaStoreSinkBoundedCommitTest {
    @Test fun repeatedProviderExceptionRetainsCompletePendingRecording() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(16_000, 1)
        val ring = RingBuffer(config.bytesPerSecond * 2, initialConfig = config)
        ring.write(ByteArray(config.bytesPerSecond) { 1 })
        val providerFailure = IOException("provider connection lost")
        var uri: Uri? = null
        val sink = MediaStoreSink(context, publishBounded = { _, target, _ ->
            uri = target
            throw providerFailure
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
            val error = result as ExportState.Error
            assertEquals(ExportFailureReason.WRITE_FAILED, error.reason)
            assertTrue(error.exception is PublicationUncertainException)
            assertEquals(0L, ring.exportFloor())
            assertEquals(1, rowState(context, checkNotNull(uri))?.first)
            assertEquals(WavWriter.HEADER_SIZE_BYTES + config.bytesPerSecond.toLong(),
                fileSize(context, checkNotNull(uri)))
        } finally {
            uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
    }

    @Test fun earlyAbortClosesDestinationStream() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val target = MediaStoreSink(context).open(
            "blackbox_abort_close_${System.nanoTime()}.wav", "audio/wav")
        val stream = target.outputStream

        target.abort()

        try {
            stream.write(1)
            fail("aborted destination stream remained writable")
        } catch (_: IOException) {
            // The source of this failure is the stream close, not the row deletion.
        }
    }

    /** A rejected final name must not cost a complete recording. */
    @Test fun refusedNamePublishesUnderPreliminaryName() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preliminary = "blackbox_name_fallback_${System.nanoTime()}.wav"
        val requested = "blackbox_name_final_${System.nanoTime()}.wav"
        var uri: Uri? = null
        val sink = MediaStoreSink(context, publishBounded = { resolver, target, values ->
            uri = target
            if (values.containsKey(MediaStore.Audio.Media.DISPLAY_NAME)) 0
            else resolver.update(target, values, null, null)
        })
        try {
            val target = sink.open(preliminary, "audio/wav")
            target.outputStream.use { it.write(ByteArray(128) { 7 }) }

            assertEquals(preliminary, target.publish(requested))
            val row = checkNotNull(uri)
            assertEquals(0, rowState(context, row)?.first)
            assertEquals(128L, fileSize(context, row))
            assertEquals(preliminary, rowName(context, row))
        } finally {
            uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
    }

    /** A complete file stays on disk when publication cannot be confirmed. */
    @Test fun refusedPublicationRetainsCompletePendingRecording() {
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
            assertEquals(1, rowState(context, uri)?.first)
            assertEquals(WavWriter.HEADER_SIZE_BYTES + config.bytesPerSecond.toLong(),
                fileSize(context, uri))
        } finally {
            pendingUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
    }

    /** MediaStore may apply publication then lose its reply; the complete row is success. */
    @Test fun lostPublicationReplyKeepsCompleteFileAndAdvancesFloor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(16_000, 1)
        val ring = RingBuffer(config.bytesPerSecond * 2, initialConfig = config)
        ring.write(ByteArray(config.bytesPerSecond) { 1 })
        var uri: Uri? = null
        val sink = MediaStoreSink(context, publishBounded = { resolver, target, values ->
            uri = target
            resolver.update(target, values, null, null)
            -1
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

            assertTrue("$result", result is ExportState.Success)
            assertEquals(config.bytesPerSecond.toLong(), ring.exportFloor())
            assertEquals(0, rowState(context, checkNotNull(uri))?.first)
            assertEquals(WavWriter.HEADER_SIZE_BYTES + config.bytesPerSecond.toLong(),
                fileSize(context, checkNotNull(uri)))
        } finally {
            uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
    }

    private fun rowState(context: android.content.Context, uri: Uri): Pair<Int, Long>? {
        val collection = MediaStore.setIncludePending(MediaStore.Audio.Media.getContentUri(
            MediaStore.VOLUME_EXTERNAL_PRIMARY))
        return context.contentResolver.query(collection,
            arrayOf(MediaStore.Audio.Media.IS_PENDING, MediaStore.Audio.Media.SIZE),
            "${MediaStore.Audio.Media._ID} = ?",
            arrayOf(ContentUris.parseId(uri).toString()), null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getInt(0) to cursor.getLong(1)
        }
    }

    private fun fileSize(context: android.content.Context, uri: Uri): Long? =
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }

    private fun rowName(context: android.content.Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getString(0)
        }
}
