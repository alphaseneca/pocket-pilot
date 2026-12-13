package com.pocketpilot.app.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotionTest {
    @Test fun `parses page links and ids`() {
        val id = "0123456789abcdef0123456789abcdef"
        val dashed = "01234567-89ab-cdef-0123-456789abcdef"
        assertEquals(dashed, Notion.parseId("https://www.notion.so/me/Second-Brain-$id?pvs=4"))
        assertEquals(dashed, Notion.parseId(dashed))
        assertNull(Notion.parseId("not a link"))
    }

    @Test fun `bold markdown becomes bold rich text`() {
        val rt = Notion.richText("Ship **the demo** on Friday")
        assertEquals(3, rt.length())
        assertFalse(rt.getJSONObject(0).has("annotations"))
        assertEquals("the demo", rt.getJSONObject(1).getJSONObject("text").getString("content"))
        assertTrue(rt.getJSONObject(1).getJSONObject("annotations").getBoolean("bold"))
        // A ** without its pair is kept as text.
        val open = Notion.richText("a **b")
        assertEquals("a **b", (0 until open.length()).joinToString("") { open.getJSONObject(it).getJSONObject("text").getString("content") })
    }

    @Test fun `block shapes match the API`() {
        val c = Notion.callout("Sum", "💡")
        assertEquals("callout", c.getString("type"))
        assertEquals("emoji", c.getJSONObject("callout").getJSONObject("icon").getString("type"))
        val t = Notion.toggle("English translation", listOf(Notion.paragraph("x")))
        assertEquals(1, t.getJSONObject("toggle").getJSONArray("children").length())
        assertEquals("heading_2", Notion.heading("H").getString("type"))
        assertEquals("bulleted_list_item", Notion.bullet("b").getString("type"))
        assertEquals(2, Notion.paragraphs("one\n\n  two  \n\n").size)
    }

    @Test fun `long text is split under the Notion limit`() {
        val parts = Notion.text("x".repeat(5000))
        assertEquals(3, parts.length())
        assertTrue((0 until parts.length()).all { parts.getJSONObject(it).getJSONObject("text").getString("content").length <= 2000 })
        assertEquals("ok", Notion.plain(org.json.JSONArray().put(JSONObject().put("plain_text", "ok"))))
    }
}
