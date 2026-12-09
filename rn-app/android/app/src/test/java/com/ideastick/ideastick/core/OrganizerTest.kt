package com.ideastick.ideastick.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganizerTest {
    private val schema = NotionSchema(
        "ds", "Second brain",
        listOf(
            NotionProp("Name", "title", "", id = "title"),
            NotionProp("Kind", "select", "What the note is", listOf("Idea", "Bug", "Errand"), listOf("New things", "", "Out of the house"), id = "k"),
            NotionProp("Priority", "select", "", listOf("Urgent", "Normal", "Someday"), id = "p"),
            NotionProp("Labels", "multi_select", "", listOf("home", "work"), id = "l"),
            NotionProp("Project", "relation", "", listOf("Website", "Garden"), relationIds = mapOf("Website" to "w", "Garden" to "g"), relationTarget = "Projects", id = "r"),
            NotionProp("Due", "date", "", id = "d"),
        ),
        0,
        examples = listOf("\"Order seeds\" | Kind: Errand | Project: Garden"),
    )

    @Suppress("UNCHECKED_CAST")
    private fun propsOf(s: Map<String, Any>) = s["properties"] as Map<String, Map<String, Any>>

    @Test fun `without Notion the AI picks from the app categories and invents no tags`() {
        val (s, keys) = Organizer(Providers.CLAUDE, "k", defaultCategories, null).buildSchema()
        val props = propsOf(s)
        assertEquals(defaultCategories, props.getValue("category")["enum"])
        assertFalse("free-form tags must not be generated", props.containsKey("tags"))
        assertTrue(keys.isEmpty())
        assertEquals(props.keys.toList(), s["required"])
        assertEquals(false, s["additionalProperties"])
    }

    @Test fun `with Notion every column becomes a field limited to its options`() {
        val (s, keys) = Organizer(Providers.GEMINI, "k", defaultCategories, schema).buildSchema()
        val props = propsOf(s)
        assertEquals(schema.props.size, keys.size)
        val kindKey = keys.entries.first { it.value.name == "Kind" }.key
        @Suppress("UNCHECKED_CAST")
        val anyOf = props.getValue(kindKey)["anyOf"] as List<Map<String, Any>>
        assertEquals(listOf("Idea", "Bug", "Errand"), anyOf[0]["enum"])
        val desc = props.getValue(kindKey)["description"] as String
        assertTrue(desc.contains("Idea = New things") && desc.contains("What the note is"))
        val labelsKey = keys.entries.first { it.value.name == "Labels" }.key
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf("home", "work"), (props.getValue(labelsKey)["items"] as Map<String, Any>)["enum"])
        assertFalse(props.containsKey("category"))
        assertTrue(props.containsKey("action_items") && props.containsKey("clean_text"))
    }

    @Test fun `prompt explains intent, project separation and the user's filing habits`() {
        val p = Organizer(Providers.CLAUDE, "k", defaultCategories, schema).systemPrompt()
        assertTrue(p.contains("Second brain"))
        assertTrue(p.contains("never invent new categories, tags or projects"))
        assertTrue(p.contains("Order seeds"))
        assertTrue(p.contains("intent"))
    }

    @Test fun `answers map back to Notion columns and app fields`() {
        val organizer = Organizer(Providers.CLAUDE, "k", defaultCategories, schema)
        val (_, keys) = organizer.buildSchema()
        fun key(name: String) = keys.entries.first { it.value.name == name }.key
        val answer = JSONObject()
            .put(key("Name"), "Fix checkout button")
            .put(key("Kind"), "Bug")
            .put(key("Priority"), "Urgent")
            .put(key("Labels"), org.json.JSONArray(listOf("work")))
            .put(key("Project"), org.json.JSONArray(listOf("Website")))
            .put(key("Due"), JSONObject.NULL)
            .put("action_items", org.json.JSONArray(listOf("Check Stripe logs")))
            .put("clean_text", "The checkout button is broken on mobile.")
        val o = organizer.toOrganized(answer, keys)
        assertEquals("Fix checkout button", o.title)
        assertEquals("Bug", o.category)
        assertEquals("Website", o.project)
        assertEquals("high", o.priority)
        assertEquals(listOf("work"), o.tags)
        assertNull(o.due)
        assertEquals(listOf("Check Stripe logs"), o.actionItems)
        val v = o.notionValues!!
        assertEquals("Bug", v["Kind"])
        assertEquals(listOf("Website"), v["Project"])
        assertNull(v["Due"])
    }

    @Test fun `offline notes keep the transcript and land in Inbox`() {
        val o = Organizer.offline("remember to buy milk and eggs on the way home tonight please")
        assertEquals("Inbox", o.category)
        assertEquals("remember to buy milk and eggs on...", o.title)
        val n = Organizer.offlineForNotion("hello there", schema)
        assertEquals(mapOf("Name" to "hello there"), n.notionValues)
    }
}
