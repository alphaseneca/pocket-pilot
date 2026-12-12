package com.pocketpilot.app.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActivityLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `entries list newest first without the big details`() {
        val log = ActivityLog(tmp.newFolder())
        log.add(Step.TRANSCRIBE, "n1", true, "12 characters")
        val id = log.add(Step.ORGANIZE, "n1", true, "AI: Inbox", JSONObject().put("system", "line1\nline2").put("promptVersion", 3))
        log.add(Step.SYNC, "n2", false, "Notion: offline")
        val list = log.list()
        assertEquals(3, list.length())
        assertEquals(Step.SYNC, list.getJSONObject(0).getString("step"))
        assertFalse(list.getJSONObject(1).has("detail"))
        assertTrue(list.getJSONObject(1).getBoolean("hasDetail"))
        assertEquals(2, log.list(noteId = "n1").length())
        val full = log.get(id)!!
        assertEquals("line1\nline2", full.getJSONObject("detail").getString("system"))
        assertEquals(3, log.lastOrganize("n1")!!.getJSONObject("detail").getInt("promptVersion"))
    }

    @Test fun `only the newest entries are kept`() {
        val log = ActivityLog(tmp.newFolder(), keep = 20)
        repeat(100) { log.add(Step.MOVE, "n", true, "m$it") }
        assertTrue(log.size() <= 40)
        assertEquals("m99", log.list().getJSONObject(0).getString("message"))
    }
}
