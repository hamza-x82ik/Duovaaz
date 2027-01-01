package io.github.hamzax82ik.pocketmic.core

import kotlin.math.abs
import kotlin.math.log10
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Volume Boost and Movie, measured with made-up sound. docs/audio/AUDIO_ENHANCEMENT_REPORT.md explains the numbers. */
class SoundShaperTest {
    private val original = SoundSetting()
    private val movie = SoundSetting(SoundPreset.MOVIE)
    private fun boost(db: Int, headphones: Boolean = false) = SoundSetting(SoundPreset.BOOST, db, headphones)
    private val everything = listOf(movie, boost(3), boost(6), boost(12))

    private fun level(sound: FloatArray, side: Int, fromSecond: Int): Double {
        var sum = 0.0
        var count = 0
        for (i in fromSecond * 96000 + side until sound.size step 2) { sum += sound[i].toDouble() * sound[i]; count++ }
        return 10 * log10(sum / count)
    }

    @Test fun `Original changes not a single bit`() {
        val film = Scenes.film()
        assertArrayEquals(film, Measure.shaped(film, original), 0f)
    }

    @Test fun `no sample is ever above the ceiling`() {
        val hard = listOf(
            "film" to Scenes.film(), "explosion" to Scenes.explosion(3, 1f), "noise" to Scenes.noise(3, -3f),
            "square" to FloatArray(288_000) { if (it / 2 / 300 % 2 == 0) 1f else -1f },
            "single peaks" to FloatArray(288_000) { if (it / 2 % 4801 == 0) 1f else 0f },
        )
        for ((name, sound) in hard) for (setting in everything) {
            val peak = Measure.peak(Measure.shaped(sound, setting).drop(3840).toFloatArray())
            assertTrue("$name, $setting: $peak", peak <= Limiter.CEILING + 1e-4f)
        }
        // While it is switched on or off, the original is mixed in, and that may use the whole range.
        for (setting in everything) assertTrue(Measure.peak(Measure.shaped(Scenes.tone(1, 50.0, 1f), setting)) <= 1f)
    }

    @Test fun `quiet sound gets exactly the chosen boost`() {
        val talk = Scenes.both(Scenes.voice(8, -36f))
        for (db in listOf(3, 6, 12)) {
            val louder = Measure.loudness(Measure.shaped(talk, boost(db)), 2.0) - Measure.loudness(talk, 2.0)
            assertEquals(db.toDouble(), louder, 0.1)
        }
    }

    @Test fun `headphones get less boost, whatever was stored`() {
        val talk = Scenes.both(Scenes.voice(8, -36f))
        val louder = Measure.loudness(Measure.shaped(talk, boost(12, headphones = true)), 2.0) - Measure.loudness(talk, 2.0)
        assertEquals(SoundSetting.MAX_HEADPHONE_BOOST_DB.toDouble(), louder, 0.1)
        assertEquals(12, boost(99).usedBoostDb)
        assertEquals(0, boost(-5).usedBoostDb)
    }

    @Test fun `a steady tone stays clean at full boost`() {
        for (hz in listOf(100.0, 1000.0, 5000.0)) for (peak in listOf(0.1f, 0.5f, 0.9f)) for (setting in everything) {
            val percent = Measure.distortion(Measure.shaped(Scenes.tone(5, hz, peak), setting), hz, 3)
            assertTrue("$hz Hz at $peak, $setting: $percent %", percent < 0.5)
        }
    }

    @Test fun `the gain never jumps`() {
        val tone = Scenes.tone(4, 200.0, 0.2f)
        val shaper = SoundShaper()
        val block = FloatArray(960)
        val out = FloatArray(tone.size)
        val settings = listOf(original, boost(12), movie, boost(2), original)
        for (at in tone.indices step 960) {
            tone.copyInto(block, 0, at, at + 960)
            shaper.process(block, settings[at * settings.size / tone.size])
            block.copyInto(out, at)
        }
        // This tone at the loudest possible level changes by at most 0.024 per sample. A click is more.
        val jump = (2 until out.size).maxOf { abs(out[it] - out[it - 2]) }
        assertTrue("$jump", jump < 0.03f)
        // 12 dB more need half a second, so nobody is startled. The same way back is quick.
        val start = tone.size / settings.size / 960 * 960
        fun peak(ms: Int) = (start + ms * 96 until start + ms * 96 + 960).maxOf { abs(out[it]) }
        assertTrue("after 100 ms: ${peak(100)}", peak(100) < 0.2f * 1.6f)
        assertTrue("after 700 ms: ${peak(700)}", peak(700) > 0.2f * 3.5f)
    }

    @Test fun `left stays left and right stays right`() {
        val music = Scenes.music(10, -20f)
        val leaning = FloatArray(music.size) { if (it % 2 == 0) music[it] else music[it] * 0.5f }
        val before = level(leaning, 0, 2) - level(leaning, 1, 2)
        for (setting in everything) {
            val out = Measure.shaped(leaning, setting)
            assertEquals("$setting", before, level(out, 0, 2) - level(out, 1, 2), 1.0)
        }
        // A boost alone moves nothing at all.
        val out = Measure.shaped(leaning, boost(12))
        assertEquals(before, level(out, 0, 2) - level(out, 1, 2), 0.01)
    }

    @Test fun `in a film, speech comes up and the distance to loud parts shrinks`() {
        val film = Scenes.film()
        val shaped = Measure.shaped(film, movie)
        fun talk(s: FloatArray) = Measure.loudness(s, 2.0, 12.0)
        fun laterTalk(s: FloatArray) = Measure.loudness(s, 31.0, 40.0)
        fun bang(s: FloatArray) = Measure.loudness(s, 12.0, 14.0)
        fun music(s: FloatArray) = Measure.loudness(s, 17.0, 28.0)
        for ((name, s) in listOf("original" to film, "movie" to shaped)) {
            println("FILM %-8s talk %.1f, explosion %.1f, music %.1f, talk again %.1f LUFS".format(name, talk(s), bang(s), music(s), laterTalk(s)))
        }
        assertTrue(talk(shaped) - talk(film) > 10)
        assertTrue(laterTalk(shaped) - laterTalk(film) > 10)
        assertTrue("loud parts must not get louder", bang(shaped) <= bang(film) && music(shaped) <= music(film))
        assertTrue(bang(shaped) - talk(shaped) < 6 && music(shaped) - talk(shaped) < 8)
    }

    /**
     * What happens to the voice alone? The film is played twice, the second time with the voice upside down.
     * The explosion is the same in both, so half of the difference is exactly the voice.
     */
    @Test fun `an explosion does not push the voice down`() {
        val voice = Scenes.both(Scenes.voice(4, -32f, 2))
        val bang = Scenes.explosion(4, 0.95f)
        val a = Measure.shaped(Scenes.mix(bang, voice), movie)
        val b = Measure.shaped(Scenes.mix(bang, FloatArray(voice.size) { -voice[it] }), movie)
        val alone = FloatArray(voice.size) { (a[it] - b[it]) / 2 }
        val before = Measure.loudness(voice, 0.25, 2.0)
        val change = Measure.loudness(alone, 0.25, 2.0) - before
        println("FILM voice in the first 2 s of an explosion: %+.1f dB".format(change))
        assertTrue("$change dB", change > 0)
    }

    @Test fun `noise in silence is not pulled up`() {
        val quiet = Scenes.noise(8, -70f)
        val louder = level(Measure.shaped(quiet, movie), 0, 3) - level(quiet, 0, 3)
        assertTrue("$louder dB", louder < 1.5)
    }

    /** The privacy rule: after a reset, silence in means silence out, exactly. */
    @Test fun `reset leaves nothing of the old sound`() {
        for (setting in everything) {
            val shaper = SoundShaper()
            Measure.shaped(Scenes.noise(1, -6f), setting, shaper)
            shaper.reset()
            assertTrue("$setting", Measure.shaped(FloatArray(96000), setting, shaper).all { it == 0f })
            // And everything that follows is the same as if the old sound had never existed.
            val next = Scenes.music(1, -20f)
            Measure.shaped(Scenes.noise(1, -6f), setting, shaper)
            shaper.reset()
            assertArrayEquals(Measure.shaped(next, setting), Measure.shaped(next, setting, shaper), 0f)
        }
    }

    @Test fun `going back to Original leaves nothing in the filters`() {
        for (setting in everything) {
            val shaper = SoundShaper()
            Measure.shaped(Scenes.noise(1, -6f), setting, shaper)
            Measure.shaped(FloatArray(9600), original, shaper)
            val next = Scenes.music(1, -20f)
            assertArrayEquals(next, Measure.shaped(next, original, shaper), 0f)
            assertArrayEquals(Measure.shaped(next, setting), Measure.shaped(next, setting, shaper), 0f)
        }
    }

    @Test fun `it adds 5 ms and costs little`() {
        val click = FloatArray(96000).also { for (i in 48000 until 48002) it[i] = 0.5f }
        for (setting in listOf(movie, boost(6))) {
            val out = Measure.shaped(click, setting)
            val at = out.indices.maxByOrNull { abs(out[it]) }!! / 2 - 24000
            assertTrue("$setting: $at samples", at in 230..250)
        }
        val film = Scenes.film()
        for (setting in listOf(movie, boost(12))) {
            val times = List(5) { System.nanoTime().let { start -> Measure.shaped(film, setting); System.nanoTime() - start } }
            val share = times.min() / 1e9 / 40 * 100
            println("FILM %s needs %.2f %% of one processor core of this computer".format(setting.preset, share))
            assertTrue("$share %", share < 5)
        }
    }

}
