package com.ideastick.ideastick.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotionTest {
    /** A data source "properties" object shaped like Notion API 2026-12-01. */
    private val propsJson = JSONObject(
        """
        {
          "Name": {"id": "title", "name": "Name", "type": "title", "title": {}},
          "Type": {"id": "a1", "name": "Type", "type": "select", "description": "What kind of note",
                   "select": {"options": [
                     {"id": "o1", "name": "Idea", "color": "blue", "description": "Something to build or explore"},
                     {"id": "o2", "name": "Bug", "color": "red", "description": ""},
                     {"id": "o3", "name": "Task", "color": "green"}]}},
          "Priority": {"id": "a2", "name": "Priority", "type": "select",
                   "select": {"options": [{"id": "p1", "name": "P1"}, {"id": "p2", "name": "P3"}]}},
          "Status": {"id": "a3", "name": "Status", "type": "status",
                   "status": {"options": [{"id": "s1", "name": "Inbox"}, {"id": "s2", "name": "Done"}], "groups": []}},
          "Tags": {"id": "a4", "name": "Tags", "type": "multi_select",
                   "multi_select": {"options": [{"id": "t1", "name": "home"}, {"id": "t2", "name": "work"}]}},
          "Project": {"id": "a5", "name": "Project", "type": "relation",
                   "relation": {"database_id": "db", "data_source_id": "ds-projects", "type": "single_property", "single_property": {}}},
          "Due": {"id": "a6", "name": "Due", "type": "date", "date": {}},
          "Urgent": {"id": "a7", "name": "Urgent", "type": "checkbox", "checkbox": {}},
          "Created": {"id": "a8", "name": "Created", "type": "created_time", "created_time": {}},
          "Score": {"id": "a9", "name": "Score", "type": "formula", "formula": {"expression": "1"}}
        }
        """,
    )

    private fun schema(): NotionSchema {
        val props = NotionSchema.parseProperties(propsJson).map {
            if (it.type == "relation") it.withRelation("Projects", linkedMapOf("Website" to "page-web", "Garden app" to "page-garden")) else it
        }
        return NotionSchema("ds-notes", "Notes", props, 0)
    }

    @Test fun `parses database links and ids`() {
        val want = "1a2b3c4d-5e6f-7a8b-9c0d-1e2f3a4b5c6d"
        assertEquals(want, Notion.parseId("https://www.notion.so/myspace/Notes-1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d?v=0123456789abcdef0123456789abcdef"))
        assertEquals(want, Notion.parseId("1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d"))
        assertEquals(want, Notion.parseId("  $want  "))
        assertEquals(want, Notion.parseId("https://app.notion.com/p/1A2B3C4D5E6F7A8B9C0D1E2F3A4B5C6D#section"))
        assertNull(Notion.parseId("https://www.notion.so/not-a-database"))
    }

    @Test fun `reads only fillable columns, title first, with options and descriptions`() {
        val props = NotionSchema.parseProperties(propsJson)
        assertEquals("title", props.first().type)
        assertFalse(props.any { it.type == "created_time" || it.type == "formula" })
        val type = props.first { it.name == "Type" }
        assertEquals(listOf("Idea", "Bug", "Task"), type.options)
        assertEquals("Something to build or explore", type.optionNotes[0])
        assertEquals("What kind of note", type.description)
        assertEquals("ds-projects", props.first { it.name == "Project" }.relationSource)
    }

    @Test fun `finds the roles of columns from the database structure`() {
        val s = schema()
        assertEquals("Name", s.titleProp.name)
        assertEquals("Type", s.categoryProp?.name)
        assertEquals("Project", s.projectProp?.name)
        assertEquals("Priority", s.priorityProp?.name)
        assertEquals("Due", s.dueProp?.name)
        assertEquals("Tags", s.tagsProp?.name)
    }

    @Test fun `never writes options that are not in the database`() {
        val props = NotionSchema.buildProperties(
            schema(),
            mapOf(
                "Name" to "Fix the login page",
                "Type" to "Feature", // not an option
                "Priority" to "P1",
                "Status" to "Inbox",
                "Tags" to listOf("work", "urgent", "work"), // "urgent" isn't an option, duplicate "work"
                "Project" to listOf("Website", "Moon base"), // "Moon base" isn't a project
                "Due" to "next friday", // not a date
                "Urgent" to true,
            ),
        )
        assertEquals("Fix the login page", props.getJSONObject("Name").getJSONArray("title").getJSONObject(0).getJSONObject("text").getString("content"))
        assertFalse(props.has("Type"))
        assertEquals("P1", props.getJSONObject("Priority").getJSONObject("select").getString("name"))
        assertEquals("Inbox", props.getJSONObject("Status").getJSONObject("status").getString("name"))
        val tags = props.getJSONObject("Tags").getJSONArray("multi_select")
        assertEquals(1, tags.length())
        assertEquals("work", tags.getJSONObject(0).getString("name"))
        val rel = props.getJSONObject("Project").getJSONArray("relation")
        assertEquals(1, rel.length())
        assertEquals("page-web", rel.getJSONObject(0).getString("id"))
        assertFalse(props.has("Due"))
        assertTrue(props.getJSONObject("Urgent").getBoolean("checkbox"))
    }

    @Test fun `writes valid dates and skips empty values`() {
        val props = NotionSchema.buildProperties(schema(), mapOf("Name" to "x", "Due" to "2026-12-12", "Tags" to emptyList<String>(), "Type" to null))
        assertEquals("2026-12-12", props.getJSONObject("Due").getJSONObject("date").getString("start"))
        assertFalse(props.has("Tags"))
        assertFalse(props.has("Type"))
    }

    @Test fun `summarises how existing rows were filed`() {
        val page = JSONObject(
            """
            {"object": "page", "id": "r1", "properties": {
              "Name": {"type": "title", "title": [{"plain_text": "Water the "}, {"plain_text": "tomatoes"}]},
              "Type": {"type": "select", "select": {"name": "Task"}},
              "Tags": {"type": "multi_select", "multi_select": [{"name": "home"}]},
              "Project": {"type": "relation", "relation": [{"id": "pagegarden"}]},
              "Urgent": {"type": "checkbox", "checkbox": false}
            }}
            """,
        )
        val s = schema()
        val withIds = s.props.map { if (it.type == "relation") it.withRelation("Projects", mapOf("Garden app" to "page-garden")) else it }
        val line = NotionSchema.exampleLine(withIds, page)!!.split(" | ")
        assertEquals("\"Water the tomatoes\"", line.first()) // title first; column order may vary
        assertEquals(setOf("Type: Task", "Tags: home", "Project: Garden app"), line.drop(1).toSet())
        // A row with only a title teaches nothing about filing.
        assertNull(NotionSchema.exampleLine(withIds, JSONObject().put("properties", JSONObject().put("Name", page.getJSONObject("properties").getJSONObject("Name")))))
    }

    @Test fun `schema survives the cache round trip`() {
        val s = NotionSchema("ds", "Notes", schema().props, 42, listOf("\"a\" | Type: Bug"))
        val back = NotionSchema.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(s.props.map { it.name to it.options }, back.props.map { it.name to it.options })
        assertEquals(mapOf("Website" to "page-web", "Garden app" to "page-garden"), back.projectProp?.relationIds)
        assertEquals(s.examples, back.examples)
        assertEquals("a1", back.categoryProp?.id)
    }

    @Test fun `body has paragraphs, to-dos and the original transcript`() {
        val blocks: JSONArray = Notion.bodyBlocks("First idea.\n\nSecond part.", listOf("Call Sam"), "uh first idea um")
        val types = (0 until blocks.length()).map { blocks.getJSONObject(it).getString("type") }
        assertEquals(listOf("paragraph", "paragraph", "to_do", "paragraph", "paragraph"), types)
        assertFalse(blocks.getJSONObject(2).getJSONObject("to_do").getBoolean("checked"))
        assertEquals(2, Notion.bodyBlocks("same", emptyList(), "same").length() + 1)
    }

    @Test fun `long text is split under the Notion limit`() {
        val parts = Notion.text("x".repeat(5000))
        assertEquals(3, parts.length())
        assertTrue((0 until parts.length()).all { parts.getJSONObject(it).getJSONObject("text").getString("content").length <= 2000 })
    }
}
