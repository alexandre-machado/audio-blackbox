package cc.machado.audioblackbox.export

import android.net.Uri
import java.io.Closeable
import java.io.FileDescriptor
import java.io.IOException
import java.io.OutputStream

/**
 * Seam over the concrete export destination (MediaStore in production, see [MediaStoreSink]) so
 * [ExportEngine] and its orchestration logic are unit-testable without Android (issue #5).
 */
interface ExportSink {

    /**
     * Opens a new pending destination named [displayName], declared as [mimeType] (issue #32:
     * this varies by [PayloadEncoder], so it is no longer a sink-level constant). The returned
     * [ExportTarget] must be created in a "pending"/not-yet-visible state if the underlying store
     * supports one, so a reader never observes a half-written file.
     *
     * @throws IOException if the destination cannot be created (store rejected the insert, no
     *   space, permission denied).
     */
    fun open(displayName: String, mimeType: String): ExportTarget
}

/**
 * One in-flight export destination. After [outputStream] is closed, publish a complete file or
 * abort an incomplete one. A publication whose outcome is uncertain retains the completed file.
 */
interface ExportTarget {
    val outputStream: OutputStream

    /** Legacy hook for targets without an atomic publish operation. Called after the drain. */
    fun rename(displayName: String) {}

    /** Publishes the completed file and returns the name actually stored. The default supports
     * test/local targets; MediaStore performs name and pending-state changes in one update. */
    fun publish(displayName: String): String {
        rename(displayName)
        commit()
        return displayName
    }

    /** Marks the destination visible/complete (e.g. clears `IS_PENDING`). Call only after every
     * byte has been written successfully. */
    fun commit()

    /** Deletes an incomplete destination. Call on write failure or cancellation, never when
     * publication may already have exposed a complete file. */
    fun abort()
}

/** A complete destination may already be published; callers must retain it and report the error. */
class PublicationUncertainException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Seam over live streaming export destinations for long-running forward recordings (issue #53).
 */
interface StreamingExportSink {

    /**
     * Opens a new live streaming destination named [displayName], declared as [mimeType],
     * with early commit (`IS_PENDING = 0`) so that in-progress recordings are immediately
     * visible in MediaStore and Gallery while still being written.
     *
     * @throws IOException if the destination cannot be created (insert rejected, disk full, permission denied).
     */
    fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget
}

/**
 * An active destination for long-running streaming recordings (issue #53).
 *
 * Unlike [ExportTarget] (which stays `IS_PENDING = 1` until committed at the very end of a bounded
 * snapshot export), a [StreamingExportTarget] commits the row early to MediaStore during [prepare] so
 * the file is immediately visible in MediaStore and the Gallery while audio continues to be appended.
 *
 * ## Lifecycle & Failure Discipline (issue #53)
 * - On normal completion, [finish] finalizes the container, flushes underlying file descriptors/streams,
 *   and releases all resources while preserving the committed row.
 * - On cancellation, error, or unexpected termination (e.g. process death, mid-stream exception,
 *   storage exhaustion), [close] safely releases open file handles without deleting the row:
 *   partial recorded audio is preserved on disk for the black box recording.
 */
interface StreamingExportTarget : Closeable, AutoCloseable {
    /** Journal then publish on the start worker, before reporting Recording, constructing the
     * writer or accessing descriptors. The caller of start() must run off the main thread. */
    fun prepare() {}

    /** Only before the first audio write: delete the unusable published row. */
    fun abortUnstarted() { close() }

    /** Delete a partial save after a handled failure; process death remains journal-recoverable. */
    fun abortAndDelete() { abortUnstarted() }

    /** The content URI of the MediaStore row. */
    val uri: Uri

    /** The seekable file descriptor backing the early-committed destination. */
    val fileDescriptor: FileDescriptor

    /** An output stream to write directly to the target destination if needed. */
    val outputStream: OutputStream

    /**
     * Finalizes the streaming export target.
     */
    fun finish()

    /**
     * Re-finalizes this row's `SIZE`/`DURATION` metadata to reflect what has actually been written
     * so far (issue #140). Issue #53's early commit clears `IS_PENDING` as soon as the row is
     * created, before any audio is written, so the platform derives `SIZE`/`DURATION` from an
     * almost-empty file at that point and never revisits them on its own -- nothing else in this
     * codebase called `scanFile`/`MediaScannerConnection`/`ContentResolver.notifyChange` for this
     * row before this method existed. `SIZE`/`DURATION` are platform-computed columns for audio
     * rows: writing them directly via `ContentValues` is silently dropped (confirmed empirically),
     * so implementations must trigger the platform's own recompute rather than set the values
     * themselves. Safe to call repeatedly while still writing (mid-recording progress -- `DURATION`
     * will read back as stale or 0 until [finish] writes the container's duration atom, but `SIZE`
     * still reflects real bytes on disk) and once more after [finish] (the authoritative, final
     * value for both). Must never throw -- a metadata refresh failing is not a reason to fail or
     * abort an otherwise-successful recording; implementations swallow their own errors and leave
     * the row as it was on failure.
     */
    fun refinalizeMetadata()

    /**
     * Closes underlying descriptors and streams safely without deleting the committed destination.
     */
    override fun close()
}
