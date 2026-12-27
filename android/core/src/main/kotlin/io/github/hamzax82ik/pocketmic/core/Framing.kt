package io.github.hamzax82ik.pocketmic.core

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Message types from protocol/v1.md, section 3, and from 8 on protocol/v2.md, section 2. */
object MessageType {
    const val HELLO = 1
    const val READY = 2
    const val AUDIO = 3
    const val MUTE = 4
    const val STOP = 5
    const val PING = 6
    const val ERROR = 7

    // Only on connections for Speaker mode.
    const val ASK = 8
    const val ACCEPT = 9
    const val START = 10
    const val SOUND = 11
    const val REPORT = 12
    const val MARK = 13
    const val HOLD = 14
    const val END = 15
}

class ProtocolException(message: String) : IOException(message)

class Frame(val type: Int, val payload: ByteArray)

const val MAX_FRAME_LENGTH = 8192

/**
 * Reads length-prefixed frames. Handles frames that arrive in pieces or joined together.
 * The messages for Speaker mode are errors unless [speakerMode] is set.
 */
class FrameReader(input: InputStream, speakerMode: Boolean = false) {
    private val highestType = if (speakerMode) MessageType.END else MessageType.ERROR
    private val data = DataInputStream(input)

    /** Returns null when the peer closed the connection between two frames. */
    fun read(): Frame? {
        val first = data.read()
        if (first < 0) return null
        // The length is unsigned, so it is checked as a Long before anything is allocated.
        val length = (first.toLong() shl 24) or
            (data.readUnsignedByte().toLong() shl 16) or
            data.readUnsignedShort().toLong()
        if (length !in 1..MAX_FRAME_LENGTH) throw ProtocolException("Invalid frame length $length")
        val type = data.readUnsignedByte()
        if (type !in 1..highestType) throw ProtocolException("Unknown message type $type")
        val payload = ByteArray(length.toInt() - 1)
        try {
            data.readFully(payload)
        } catch (_: EOFException) {
            throw EOFException("Connection closed inside a frame")
        }
        return Frame(type, payload)
    }
}

fun encodeFrame(type: Int, payload: ByteArray): ByteArray {
    require(payload.size < MAX_FRAME_LENGTH) { "Payload is too large" }
    return ByteBuffer.allocate(5 + payload.size).putInt(payload.size + 1).put(type.toByte()).put(payload).array()
}

/** Builds a complete AUDIO frame: header in big-endian, samples in little-endian. */
fun encodeAudioFrame(sequence: Int, sampleIndex: Long, samples: ShortArray): ByteArray {
    val buffer = ByteBuffer.allocate(5 + 12 + samples.size * 2)
    buffer.putInt(1 + 12 + samples.size * 2).put(MessageType.AUDIO.toByte())
    buffer.putInt(sequence).putLong(sampleIndex)
    buffer.order(ByteOrder.LITTLE_ENDIAN)
    for (sample in samples) buffer.putShort(sample)
    return buffer.array()
}

/** One SOUND message: 10 ms from the laptop. The samples are left and right in turn. */
class SoundFrame(val stream: Long, val sequence: Long, val sampleIndex: Long, val samples: ShortArray) {
    companion object {
        const val RATE = 48000
        const val PAIRS = 480
        private const val HEADER = 16

        fun parse(payload: ByteArray): SoundFrame {
            if (payload.size != HEADER + PAIRS * 4) throw ProtocolException("SOUND has ${payload.size} bytes")
            val buffer = ByteBuffer.wrap(payload)
            val stream = buffer.getInt().toLong() and 0xFFFFFFFF
            val sequence = buffer.getInt().toLong() and 0xFFFFFFFF
            val index = buffer.getLong()
            val samples = ShortArray(PAIRS * 2)
            buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            return SoundFrame(stream, sequence, index, samples)
        }
    }
}
