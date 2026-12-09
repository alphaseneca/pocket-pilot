package com.ideastick.ideastick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.log10

class AudioAndNotesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Shared with the firmware's encoder test (firmware/test/vectors). */
    private fun vector(name: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, "firmware/test/vectors/$name")
            if (f.exists()) return f
            dir = dir.parentFile
        }
        error("firmware/test/vectors/$name not found")
    }

    @Test fun `decodes what the stick encodes`() {
        val pcmBytes = vector("tone.pcm").readBytes()
        val pcm = ShortArray(pcmBytes.size / 2) { ((pcmBytes[2 * it].toInt() and 0xFF) or (pcmBytes[2 * it + 1].toInt() shl 8)).toShort() }
        val decoded = Audio.decodeAdpcm(vector("tone.adpcm").readBytes())
        assertEquals(pcm.size, decoded.size)
        var sig = 0.0
        var err = 0.0
        for (i in 400 until pcm.size) {
            sig += pcm[i].toDouble() * pcm[i]
            err += (pcm[i] - decoded[i]).toDouble().let { it * it }
        }
        val snr = 10 * log10(sig / err)
        assertTrue("SNR was $snr dB", snr > 20)
    }

    @Test fun `normalize boosts quiet audio without clipping`() {
        val quiet = ShortArray(1000) { (if (it % 2 == 0) 1000 else -1000).toShort() }
        val out = Audio.normalize(quiet)
        val peak = out.maxOf { kotlin.math.abs(it) }
        assertTrue("peak $peak", peak > 0.2f && peak <= 1.0f)
    }

    @Test fun `wav files round trip`() {
        val f = tmp.newFile("a.wav")
        val samples = FloatArray(1600) { (it % 100) / 100f - 0.5f }
        Audio.writeWav(f, samples, 16000)
        val (back, rate) = Audio.readWav(f)
        assertEquals(16000, rate)
        assertEquals(samples.size, back.size)
        for (i in samples.indices) assertEquals(samples[i], back[i], 1e-3f)
    }

    @Test fun `notes are saved and loaded with Notion fields`() {
        val dir = tmp.newFolder()
        val store = NotesStore(dir)
        store.add(
            Note(id = "1", createdAt = 5, stickClipId = 77, transcript = "hi", title = "Hi", category = "Bug",
                project = "Website", notionUrl = "https://notion.so/x", notionValues = "{\"Kind\":\"Bug\"}", stage = Stage.READY),
        )
        val again = NotesStore(dir)
        val n = again.find("1")!!
        assertEquals("Website", n.project)
        assertEquals("https://notion.so/x", n.notionUrl)
        assertEquals("{\"Kind\":\"Bug\"}", n.notionValues)
        assertTrue(again.hasStickClip(77))
        again.remove(n)
        assertEquals(null, NotesStore(dir).find("1"))
    }
}
