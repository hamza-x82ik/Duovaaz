package io.github.hamzax82ik.pocketmic.core

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals

/** The messages in protocol/fixtures/speaker.json, which the Windows tests read as well. */
class SpeakerFixtures(private val json: JsonObject) {
    val name = json.getValue("name").jsonPrimitive.content
    val type = json.getValue("type").jsonPrimitive.int
    val bytes = json.getValue("hex").jsonPrimitive.content.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun number(key: String) = json.getValue(key).jsonPrimitive.long

    fun checkMeaning(frame: Frame) = when (frame.type) {
        MessageType.HELLO -> {
            val hello = Messages.decode(SpeakerHello.serializer(), frame)
            assertEquals("Téléphone", hello.deviceName)
            assertEquals(if (name == "hello") null else SESSION, hello.resume)
            assertArrayEquals(name, bytes, Messages.encode(frame.type, SpeakerHello.serializer(), hello))
        }
        MessageType.READY -> assertEquals("Laptop", Messages.decode(SpeakerReady.serializer(), frame).receiverName)
        MessageType.ASK, MessageType.ACCEPT -> assertEquals(SessionName(SESSION), Messages.decode(SessionName.serializer(), frame))
        MessageType.START ->
            assertEquals(StartSound(SESSION, 1, "pcm16", 48000, 2, 10), Messages.decode(StartSound.serializer(), frame))
        MessageType.SOUND -> {
            val sound = SoundFrame.parse(frame.payload)
            assertEquals(listOf(number("stream"), number("sequence"), number("sampleIndex")), listOf(sound.stream, sound.sequence, sound.sampleIndex))
            if (name == "sound") sound.samples.forEachIndexed { i, v -> assertEquals(i * 131 % 65536 - 32768, v.toInt()) }
            Unit
        }
        MessageType.REPORT ->
            assertEquals(
                Report(SESSION, "playing", false, "speaker", 65, 48, 40, 95, 0, 0, 0, 12), Messages.decode(Report.serializer(), frame),
            )
        MessageType.MARK -> assertEquals(Mark(SESSION, 3), Messages.decode(Mark.serializer(), frame))
        MessageType.HOLD -> assertEquals(SessionReason(SESSION, "source_missing"), Messages.decode(SessionReason.serializer(), frame))
        else -> assertEquals(SessionReason(SESSION, "stopped"), Messages.decode(SessionReason.serializer(), frame))
    }

    companion object {
        private const val SESSION = "0123456789abcdef0123456789abcdef"

        fun load() = Json.parseToJsonElement(File(System.getProperty("fixtures")).resolveSibling("speaker.json").readText())
            .jsonObject.getValue("frames").jsonArray.map { SpeakerFixtures(it.jsonObject) }
    }
}
