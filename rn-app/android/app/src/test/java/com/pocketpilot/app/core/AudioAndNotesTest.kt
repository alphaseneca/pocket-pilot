package com.pocketpilot.app.core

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

    @Test fun `notes are saved and loaded with their place, summary and Notion page`() {
        val dir = tmp.newFolder()
        val store = NotesStore(dir)
        store.add(
            Note(
                id = "1", createdAt = 5, stickClipId = 77, transcript = "म भोलि", title = "Call the bank tomorrow",
                kind = "Action", summary = "s", keyPoints = listOf("a"), body = "**b**", translation = "I tomorrow",
                language = "ne", placeId = "p1", placedBy = "ai", relatedIds = listOf("9"),
                notionPageId = "page", notionUrl = "https://notion.so/x", stage = Stage.READY,
            ),
        )
        val again = NotesStore(dir)
        val n = again.find("1")!!
        assertEquals("p1", n.placeId)
        assertEquals("I tomorrow", n.translation)
        assertEquals(listOf("9"), n.relatedIds)
        assertEquals("page", n.notionPageId)
        assertTrue(again.hasStickClip(77))
        again.remove(n)
        assertEquals(null, NotesStore(dir).find("1"))
    }

    @Test fun `notes saved by 0_1 are read without their tags and categories`() {
        val old = org.json.JSONObject(
            """{"id":"1","createdAt":5,"transcript":"Clean.\n\n--- original ---\nuh clean","title":"T","category":"Fix",
               "priority":"high","tags":["x"],"done":true,"stage":"syncing","project":"Website"}""",
        )
        val n = Note.fromJson(old)
        assertEquals("Clean.", n.body)
        assertEquals("uh clean", n.transcript)
        assertTrue(n.archived)
        assertEquals(Stage.READY, n.stage)
        assertEquals("Project: Website", n.suggestedPlace)
        assertTrue(n.inInbox)
    }
}
