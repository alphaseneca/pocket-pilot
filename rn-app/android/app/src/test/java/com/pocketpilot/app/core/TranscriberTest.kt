package com.pocketpilot.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriberTest {
    @Test fun `keeps Devanagari, English and punctuation, drops stray symbols`() {
        assertEquals("मेरो meeting भोलि 3 बजे।", cleanTranscript("  मेरो ♪ meeting   भोलि 3 बजे। ⁇ "))
    }

    @Test fun `the Nepali model is pinned and checked`() {
        val ne = speechModels.single { it.language == "ne" }
        assertEquals(ModelKind.NEMO_CTC, ne.kind)
        assertEquals(ne.files.values.toSet(), ne.direct.keys)
        assertTrue(ne.direct.values.all { it.url.contains("/resolve/6f4fd4a") && it.sha256.length == 64 })
        assertTrue(speechModels.filter { it.direct.isEmpty() }.all { it.archiveUrl != null })
    }

    @Test fun `empty or filler transcripts count as nothing said`() {
        org.junit.Assert.assertTrue(saidNothing(""))
        org.junit.Assert.assertTrue(saidNothing(" . , "))
        org.junit.Assert.assertTrue(saidNothing("Um, uh..."))
        org.junit.Assert.assertFalse(saidNothing("Buy milk"))
        org.junit.Assert.assertFalse(saidNothing("दूध किन्नु"))
    }

    @Test fun `silence has no speech, a voice does`() {
        val rate = 16_000
        val rnd = java.util.Random(1)
        val hiss = ShortArray(rate * 2) { (rnd.nextGaussian() * 40).toInt().toShort() }
        org.junit.Assert.assertFalse(Audio.hasSpeech(hiss, rate, 400.0))
        val voice = hiss.copyOf()
        for (i in rate / 2 until rate) voice[i] = (kotlin.math.sin(i * 0.12) * 6000).toInt().toShort()
        org.junit.Assert.assertTrue(Audio.hasSpeech(voice, rate, 400.0))
        org.junit.Assert.assertFalse(Audio.hasSpeech(ShortArray(0), rate, 400.0))
    }
}
