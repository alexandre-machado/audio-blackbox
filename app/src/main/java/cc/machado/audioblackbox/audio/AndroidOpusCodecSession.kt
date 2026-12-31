package cc.machado.audioblackbox.audio

import android.media.MediaCodec
import android.media.MediaFormat
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.OpusPacket
import cc.machado.audioblackbox.export.OpusResampler
import cc.machado.audioblackbox.export.OpusUnavailableException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/** MediaCodec is created, pumped and released solely on the Opus memory worker. */
internal class AndroidOpusCodecSession(private val config: AudioConfig) : OpusCodecSession {
    private val codec: MediaCodec
    private val outputRate = OpusEncoding.outputRate(config)
    private val info = MediaCodec.BufferInfo()
    private val headers = ArrayList<ByteBuffer>()
    private var delay: ByteBuffer? = null
    private var fedBytes = 0L
    private var closed = false
    private var eosQueued = false
    private var eosSeen = false
    private var packetSink: (ByteArray) -> Unit = {}
    private var readerWaitNanos = 0L
    private val resampler = if (outputRate != config.sampleRateHz)
        OpusResampler(config.sampleRateHz, config.channelCount) { bytes, count -> feedRaw(bytes, 0, count) }
    else null

    override var preSkipSamples48k = 312
        private set
    override var outputChannels = config.channelCount
        private set

    init {
        val name = OpusEncoding.encoderName(config) ?: throw OpusUnavailableException()
        val created = MediaCodec.createByCodecName(name)
        try {
            created.configure(OpusEncoding.format(config), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            created.start()
            codec = created
        } catch (t: Throwable) {
            runCatching { created.stop() }
            runCatching { created.release() }
            throw t
        }
    }

    override fun feed(pcm: ByteArray, offset: Int, length: Int, packet: (ByteArray) -> Unit) {
        check(!closed)
        require(length % config.bytesPerFrame == 0)
        packetSink = packet
        if (resampler == null) feedRaw(pcm, offset, length)
        else resampler.write(pcm, offset, length)
        drain(false, System.nanoTime() + FEED_DEADLINE_NANOS, readerWaitNanos)
    }

    private fun feedRaw(pcm: ByteArray, offset: Int, length: Int) {
        var position = offset
        val end = offset + length
        val deadline = System.nanoTime() + FEED_DEADLINE_NANOS
        val waitAtStart = readerWaitNanos
        while (position < end) {
            checkDeadline(deadline, waitAtStart)
            drain(false, deadline, waitAtStart)
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) continue
            val input = checkNotNull(codec.getInputBuffer(index)).apply { clear() }
            val size = minOf(input.remaining(), end - position).let { it - it % config.bytesPerFrame }
            check(size > 0) { "Opus codec input cannot hold a PCM frame" }
            input.put(pcm, position, size)
            codec.queueInputBuffer(index, 0, size, timestamp(), 0)
            fedBytes += size
            position += size
        }
    }

    override fun poll(packet: (ByteArray) -> Unit) {
        check(!closed)
        packetSink = packet
        drain(false, System.nanoTime() + FEED_DEADLINE_NANOS, readerWaitNanos)
    }

    override fun finish(packet: (ByteArray) -> Unit) {
        check(!closed)
        packetSink = packet
        if (eosSeen) return
        val deadline = System.nanoTime() + EOS_DEADLINE_NANOS
        val waitAtStart = readerWaitNanos
        if (!eosQueued) {
            resampler?.finish()
            while (true) {
                checkDeadline(deadline, waitAtStart)
                drain(false, deadline, waitAtStart)
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, timestamp(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eosQueued = true
                    break
                }
            }
        }
        drain(true, deadline, waitAtStart)
    }

    private fun drain(untilEos: Boolean, deadline: Long, waitAtStart: Long) {
        while (true) {
            checkDeadline(deadline, waitAtStart)
            when (val index = codec.dequeueOutputBuffer(info, if (untilEos) 10_000 else 0)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readFormat(codec.outputFormat)
                MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEos) return
                else -> if (index >= 0) {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (eos) eosSeen = true
                    try {
                        if (info.size > 0) {
                            val buffer = checkNotNull(codec.getOutputBuffer(index)).duplicate()
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            buffer.get(bytes)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0)
                                headers.add(ByteBuffer.wrap(bytes))
                            else packetSink(bytes)
                        }
                    } finally { codec.releaseOutputBuffer(index, false) }
                    if (eos) return
                }
            }
        }
    }

    private fun readFormat(format: MediaFormat) {
        outputChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        delay = format.getByteBuffer("csd-1")?.duplicate()
        for (key in listOf("csd-0", "csd-1", "csd-2"))
            format.getByteBuffer(key)?.let { headers.add(it.duplicate()) }
        val header = OpusPacket.header(*headers.toTypedArray(), fallbackChannels = outputChannels)
        preSkipSamples48k = header?.preSkip ?: OpusPacket.preSkip(headers.firstOrNull(), delay)
    }

    private fun timestamp(): Long = fedBytes * 1_000_000L / (outputRate * config.bytesPerFrame)
    override fun excludeReaderWait(nanos: Long) {
        readerWaitNanos += nanos.coerceAtLeast(0)
    }

    private fun checkDeadline(deadline: Long, waitAtStart: Long) {
        val paused = (readerWaitNanos - waitAtStart).coerceAtLeast(0)
        if (System.nanoTime() - paused >= deadline || Thread.currentThread().isInterrupted)
            throw CodecDeadlineExceeded()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { codec.stop() }
        codec.release()
    }

    companion object {
        private val FEED_DEADLINE_NANOS = TimeUnit.SECONDS.toNanos(5)
        private val EOS_DEADLINE_NANOS = TimeUnit.SECONDS.toNanos(10)
    }
}
