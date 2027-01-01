package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.AudioConfig
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/** Bounded lookback encode; the existing ExportEngine transaction owns commit/floor/abort. */
class OpusPayloadEncoder(private val tempDir: File) : PayloadEncoder {
    override val mimeType = StreamingOpusWriter.MIME_TYPE
    override val fileExtension = StreamingOpusWriter.FILE_EXTENSION

    override fun encode(config: AudioConfig, totalPayloadBytes: Long, chunks: PayloadChunkSource,
        out: OutputStream, isCancelled: () -> Boolean) =
        prepare(config).use { it.encode(totalPayloadBytes, chunks, out, isCancelled) }

    override fun prepare(config: AudioConfig): PreparedPayloadEncoder {
        val file = File.createTempFile("blackbox-opus-", ".ogg", tempDir)
        val output = try { RandomAccessFile(file, "rw") }
            catch (failure: Throwable) { file.delete(); throw failure }
        val writer = try { StreamingOpusWriter(output.fd, config) }
            catch (failure: Throwable) {
                runCatching { output.close() }
                file.delete()
                throw failure
            }
        return object : PreparedPayloadEncoder {
            private var closed = false
            private var consumed = false

            override fun encode(totalPayloadBytes: Long, chunks: PayloadChunkSource,
                out: OutputStream, isCancelled: () -> Boolean) {
                check(!closed && !consumed)
                consumed = true
                output.use {
                    writer.use {
                        var count = 0L
                        while (true) {
                            if (isCancelled()) return
                            val chunk = chunks.nextChunk() ?: break
                            writer.write(chunk)
                            count += chunk.size
                        }
                        if (chunks is PlannedPayloadChunkSource) {
                            chunks.verifySourceComplete()
                        } else {
                            check(count == totalPayloadBytes) { "Incomplete Opus PCM payload" }
                        }
                        if (isCancelled()) return
                        writer.finish()
                    }
                }
                file.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        if (isCancelled()) return
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                if (!consumed) {
                    runCatching { writer.close() }
                    runCatching { output.close() }
                }
                file.delete()
            }
        }
    }
}
