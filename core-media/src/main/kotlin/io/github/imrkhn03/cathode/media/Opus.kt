package io.github.imrkhn03.cathode.media

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Android's own Opus codec, used one frame at a time. The encoder's first output is its setup, which the
 * decoder on the other side needs before any sound.
 */
class OpusEncoder(channels: Int, rate: Int = OPUS_RATE, bitrate: Int = DEFAULT_BITRATE) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var presentationUs = 0L
    private val bytesPerUs = rate * channels * 2 / 1_000_000.0

    var setup: ByteArray? = null
        private set

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, rate, channels)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** Packets ready after this PCM went in; often one, sometimes none while the encoder fills. */
    fun encode(pcm: ByteArray): List<ByteArray> {
        val input = codec.dequeueInputBuffer(TIMEOUT_US)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply {
                clear()
                put(pcm, 0, minOf(pcm.size, remaining()))
            }
            codec.queueInputBuffer(input, 0, pcm.size, presentationUs, 0)
            presentationUs += (pcm.size / bytesPerUs).toLong()
        }
        return drain()
    }

    private fun drain(): List<ByteArray> {
        val packets = mutableListOf<ByteArray>()
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            if (output < 0) break
            val bytes = codec.getOutputBuffer(output)!!.copy(info)
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) setup = bytes else if (bytes.isNotEmpty()) packets += bytes
            codec.releaseOutputBuffer(output, false)
        }
        return packets
    }

    override fun close() {
        codec.stop()
        codec.release()
    }

    companion object {
        const val DEFAULT_BITRATE = 96_000
    }
}

/**
 * Turns Opus packets from a remote back into PCM. [setup] is either Android's encoder setup or a plain
 * `OpusHead` as other encoders give it, which MediaCodec takes with the delay and pre-roll beside it.
 */
class OpusDecoder(channels: Int, setup: ByteArray, rate: Int = OPUS_RATE) : AutoCloseable {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var presentationUs = 0L

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, rate, channels)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(setup))
        if (setup.size >= OPUS_HEAD_SIZE && String(setup, 0, OPUS_HEAD.length, Charsets.US_ASCII) == OPUS_HEAD) {
            val preSkip = (setup[PRE_SKIP_AT].toInt() and 0xFF) or ((setup[PRE_SKIP_AT + 1].toInt() and 0xFF) shl 8)
            format.setByteBuffer("csd-1", nanos(preSkip * NANOS_PER_SECOND / OPUS_RATE))
            format.setByteBuffer("csd-2", nanos(SEEK_PRE_ROLL_NS))
        }
        codec.configure(format, null, null, 0)
        codec.start()
    }

    fun decode(packet: ByteArray): List<ByteArray> {
        val input = codec.dequeueInputBuffer(TIMEOUT_US)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply {
                clear()
                put(packet)
            }
            codec.queueInputBuffer(input, 0, packet.size, presentationUs, 0)
            presentationUs += PACKET_US
        }
        val pcm = mutableListOf<ByteArray>()
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            if (output < 0) break
            val bytes = codec.getOutputBuffer(output)!!.copy(info)
            if (bytes.isNotEmpty()) pcm += bytes
            codec.releaseOutputBuffer(output, false)
        }
        return pcm
    }

    override fun close() {
        codec.stop()
        codec.release()
    }

    private fun nanos(value: Long): ByteBuffer = ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

    private companion object {
        const val PACKET_US = 20_000L
        const val OPUS_HEAD = "OpusHead"
        const val OPUS_HEAD_SIZE = 19
        const val PRE_SKIP_AT = 10
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val SEEK_PRE_ROLL_NS = 80_000_000L
    }
}

private fun ByteBuffer.copy(info: MediaCodec.BufferInfo): ByteArray {
    position(info.offset)
    limit(info.offset + info.size)
    return ByteArray(info.size).also { get(it) }
}

private const val TIMEOUT_US = 10_000L

/** Opus always counts its pre-skip at 48 kHz, whatever rate it carries. */
const val OPUS_RATE = 48_000
