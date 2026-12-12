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
}
