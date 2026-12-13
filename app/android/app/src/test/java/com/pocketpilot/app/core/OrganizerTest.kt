package com.pocketpilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganizerTest {
    private val health = Item("a1", Kind.AREA, "Health", description = "Stay fit")
    private val fitGoal = Item("g1", Kind.GOAL, "Run a half marathon", areaId = "a1", deadline = "2027-04-01")
    private val website = Item("p1", Kind.PROJECT, "Website relaunch", areaId = "a2", description = "New site live", deadline = "2027-01-31")
    private val work = Item("a2", Kind.AREA, "Work")
    private val recipes = Item("r1", Kind.RESOURCE, "Recipes")
    private val cat = Catalog(listOf(health, work), listOf(fitGoal), listOf(website), listOf(recipes), listOf("n1" to "Demos sell [Project: Website relaunch]"))

    @Suppress("UNCHECKED_CAST")
    private fun props(s: Map<String, Any>) = s["properties"] as Map<String, Map<String, Any>>

    @Test fun `places, tasks and links are limited to what exists`() {
        val s = Organizer(Providers.CLAUDE, "k").buildSchema(cat)
        val p = props(s)
        assertEquals(listOf("Project: Website relaunch", "Area: Health", "Area: Work", "Resource: Recipes", "Inbox"), p.getValue("place")["enum"])
        assertEquals(NoteKind.ALL, p.getValue("kind")["enum"])
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf("n1"), (p.getValue("related")["items"] as Map<String, Any>)["enum"])
        assertEquals(p.keys.toList(), s["required"])
        assertEquals(false, s["additionalProperties"])
        assertFalse("no free-form tags", p.containsKey("tags"))
        assertFalse("no priority", p.containsKey("priority"))
    }

    @Test fun `an empty brain can only file into the Inbox`() {
        val p = props(Organizer(Providers.GEMINI, "k").buildSchema(Catalog(emptyList(), emptyList(), emptyList(), emptyList())))
        assertEquals(listOf("Inbox"), p.getValue("place")["enum"])
    }

    @Test fun `prompt teaches PARA, GTD, Nepali and lists the brain`() {
        val prompt = Organizer(Providers.CLAUDE, "k", AiInstructions(houseRules = "Invoices go to Area: Work")).systemPrompt(cat)
        assertTrue(prompt.contains("Project: a short-term effort"))
        assertTrue(prompt.contains("waiting_for"))
        assertTrue(prompt.contains("Romanized Nepali"))
        assertTrue(prompt.contains("Project: Website relaunch (outcome: New site live; deadline 2027-01-31; in area Work)"))
        assertTrue(prompt.contains("Run a half marathon (target 2027-04-01; in area Health)"))
        assertTrue(prompt.contains("Invoices go to Area: Work"))
        assertTrue(prompt.contains("in English"))
        assertTrue(prompt.contains("n1: Demos sell"))
    }

    @Test fun `custom instructions replace the built-in ones but keep the brain and language`() {
        val o = Organizer(Providers.CLAUDE, "k", AiInstructions(custom = "Only use Areas.", useCustom = true), OutputLanguage.NEPALI)
        val prompt = o.systemPrompt(cat)
        assertTrue(prompt.startsWith("Only use Areas."))
        assertFalse(prompt.contains("Project: a short-term effort"))
        assertTrue(prompt.contains("Nepali (Devanagari)"))
        assertTrue(prompt.contains("Resource: Recipes"))
    }

    private fun answer(place: String, confident: Boolean) = JSONObject()
        .put("language", "ne").put("title", "Launch with a short demo").put("kind", "idea")
        .put("summary", "S").put("key_points", JSONArray().put("k"))
        .put("body", "**डेमो** छोटो").put("translation_en", "Short demo")
        .put("place", place).put("confident", confident).put("reason", "About the site")
        .put("tasks", JSONArray()
            .put(JSONObject().put("title", "Record demo").put("status", "next_action").put("due", "2027-01-10").put("waiting_on", "x").put("place", JSONObject.NULL))
            .put(JSONObject().put("title", "Get logo").put("status", "waiting_for").put("due", "soon").put("waiting_on", "Ram").put("place", "Area: Work"))
            .put(JSONObject().put("title", "Learn guitar").put("status", "someday").put("due", JSONObject.NULL).put("waiting_on", JSONObject.NULL).put("place", "Project: Made up")))
        .put("related", JSONArray().put("n1").put("n999"))
        .put("suggested_new_project", "Website relaunch")

    @Test fun `a confident answer is filed with GTD tasks`() {
        val o = Organizer(Providers.CLAUDE, "k").parse(answer("Project: Website relaunch", true), cat, "raw")
        assertEquals("Project: Website relaunch", o.placeLabel)
        assertTrue(o.confident)
        assertEquals("Idea", o.kind)
        assertEquals("Short demo", o.translation)
        assertEquals(listOf(TaskStatus.NEXT, TaskStatus.WAITING, TaskStatus.SOMEDAY), o.tasks.map { it.status })
        assertEquals("2027-01-10", o.tasks[0].due)
        assertNull("waiting_on only for waiting tasks", o.tasks[0].waitingOn)
        assertNull("not a date", o.tasks[1].due)
        assertEquals("Ram", o.tasks[1].waitingOn)
        assertEquals("Area: Work", o.tasks[1].placeLabel)
        assertNull("unknown place dropped", o.tasks[2].placeLabel)
        assertEquals(listOf("n1"), o.relatedIds)
        assertNull("existing project is not suggested again", o.suggestedProject)
    }

    @Test fun `a guess waits in the Inbox with a suggestion`() {
        val o = Organizer(Providers.CLAUDE, "k").parse(answer("Area: Health", false), cat, "raw")
        assertNull(o.placeLabel)
        assertEquals("Area: Health", o.suggestedPlace)
        assertFalse(o.confident)
    }

    @Test fun `places that don't exist never get used`() {
        val o = Organizer(Providers.CLAUDE, "k").parse(answer("Project: Invented", true), cat, "raw words here")
        assertNull(o.placeLabel)
        assertNull(o.suggestedPlace)
        assertFalse(o.confident)
        val empty = Organizer(Providers.CLAUDE, "k").parse(JSONObject(), cat, "raw words here")
        assertEquals("raw words here", empty.title)
        assertEquals("raw words here", empty.body)
    }
}
