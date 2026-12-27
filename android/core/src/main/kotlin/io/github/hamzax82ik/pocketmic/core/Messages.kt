package io.github.hamzax82ik.pocketmic.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// The JSON messages from protocol/v1.md, sections 3 and 6.

@Serializable
class AuthInfo(val kind: String, val value: String) {
    /** Hides the secret if a message is ever printed. */
    override fun toString() = "AuthInfo(kind=$kind)"
}

@Serializable
data class Hello(
    val version: Int,
    val deviceId: String,
    val deviceName: String,
    val auth: AuthInfo,
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val frameMs: Int,
    val muted: Boolean,
)

@Serializable
class Ready(
    val version: Int,
    val receiverName: String,
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val frameMs: Int,
    val credential: String? = null,
)

@Serializable
data class Mute(val muted: Boolean)

@Serializable
data class Stop(val reason: String? = null)

@Serializable
data class Ping(val id: Long, val reply: Boolean)

@Serializable
data class ErrorInfo(val code: String, val message: String, val retry: Boolean)

// Speaker mode, protocol/v2.md.

@Serializable
class SpeakerHello(
    val version: Int,
    val mode: String,
    val deviceId: String,
    val deviceName: String,
    val auth: AuthInfo,
    val resume: String? = null,
)

@Serializable
class SpeakerReady(val version: Int, val mode: String, val receiverName: String)

/** ASK and ACCEPT. */
@Serializable
data class SessionName(val session: String)

@Serializable
data class StartSound(
    val session: String, val stream: Long, val codec: String, val sampleRate: Int, val channels: Int, val frameMs: Int,
)

@Serializable
data class Mark(val session: String, val mark: Long)

/** HOLD and END. */
@Serializable
data class SessionReason(val session: String, val reason: String)

/** What the phone does with the sound. The numbers are only for the diagnostics. */
@Serializable
data class Report(
    val session: String,
    val state: String,
    val muted: Boolean,
    val output: String,
    val volume: Int,
    val bufferMs: Int = 0,
    val outputMs: Int = 0,
    val firstSoundMs: Int = 0,
    val lost: Long = 0,
    val underflows: Long = 0,
    val droppedMs: Int = 0,
    val ppm: Int = 0,
)

object Messages {
    private val json = Json { ignoreUnknownKeys = true }

    fun <T> encode(type: Int, serializer: KSerializer<T>, message: T): ByteArray =
        encodeFrame(type, json.encodeToString(serializer, message).encodeToByteArray())

    fun <T> decode(serializer: KSerializer<T>, frame: Frame): T = try {
        json.decodeFromString(serializer, frame.payload.decodeToString())
    } catch (_: SerializationException) {
        // The original error text can quote the message, so it is not passed on.
        throw ProtocolException("Message ${frame.type} is not valid JSON")
    }
}
