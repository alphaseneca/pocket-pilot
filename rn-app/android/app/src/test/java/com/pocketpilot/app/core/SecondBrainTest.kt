package com.pocketpilot.app.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecondBrainTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `finds the user's own databases by name`() {
        val found = listOf("1" to "📚 Resources", "2" to "My Projects", "3" to "Areas of Responsibility", "4" to "Reading list")
        assertEquals("1", Para.matchDatabase(Para.def(Para.RESOURCES), found)?.first)
        assertEquals("2", Para.matchDatabase(Para.def(Para.PROJECTS), found)?.first)
        assertEquals("3", Para.matchDatabase(Para.def(Para.AREAS), found)?.first)
        assertNull(Para.matchDatabase(Para.def(Para.GOALS), found))
    }

    @Test fun `relations are created after the databases they point to`() {
        val order = Para.DBS.map { it.key }
        for (def in Para.DBS) for (p in def.props) if (p.target != null) {
            assertTrue("${def.key}.${p.name}", order.indexOf(p.target) <= order.indexOf(def.key))
        }
    }

    @Test fun `new columns have the exact API shape`() {
        val status = Para.propSchema(Para.def(Para.TASKS).props.first { it.name == "Status" })
        val opts = status.getJSONObject("select").getJSONArray("options")
        assertEquals(TaskStatus.ALL, (0 until opts.length()).map { opts.getJSONObject(it).getString("name") })
        val rel = Para.propSchema(Para.def(Para.PROJECTS).props.first { it.name == "Area" }, "ds-areas").getJSONObject("relation")
        assertEquals("ds-areas", rel.getString("data_source_id"))
        assertEquals("dual_property", rel.getString("type"))
        assertEquals("Projects", rel.getJSONObject("dual_property").getString("synced_property_name"))
        val related = Para.propSchema(Para.def(Para.NOTES).props.first { it.name == "Related" }, "ds-notes").getJSONObject("relation")
        assertEquals("single_property", related.getString("type"))
        assertTrue(Para.propSchema(PropDef("Due", "date")).has("date"))
    }

    @Test fun `matches existing columns and reports the missing ones`() {
        val props = JSONObject(
            """{
              "Task name": {"type": "title", "title": {}},
              "Status": {"type": "status", "status": {"options": [{"name": "Next action"}, {"name": "Done"}]}},
              "Due date": {"type": "date", "date": {}},
              "Project": {"type": "relation", "relation": {"data_source_id": "ds-OTHER"}},
              "Area": {"type": "select", "select": {"options": []}}
            }""",
        )
        val sources = mapOf(Para.PROJECTS to "ds-projects", Para.AREAS to "ds-areas", Para.NOTES to "ds-notes")
        val (found, missing) = BrainMap.matchProps(Para.def(Para.TASKS), props, sources)
        assertEquals("status", found.getValue("Status").type)
        assertEquals("Due date", found.getValue("Due").name)
        assertEquals(listOf("Waiting on", "Project", "Area", "Note"), missing.map { it.name })
        assertEquals("Task name", BrainMap.titleOf(props))
    }

    private fun db(key: String, vararg props: Pair<String, PropInfo>) = DbInfo(key, "db", "ds-$key", key, "Name", props.toMap())

    @Test fun `writes values with the real column names and types`() {
        val d = db(
            Para.TASKS,
            "Status" to PropInfo("State", "status", listOf("Next action", "Done")),
            "Due" to PropInfo("Due date", "date", emptyList()),
        )
        val json = PropsBuilder(d).title("T").select("Status", "next action").date("Due", "2027-01-01").text("Waiting on", "Ram").json
        assertEquals("Next action", json.getJSONObject("State").getJSONObject("status").getString("name"))
        assertEquals("2027-01-01", json.getJSONObject("Due date").getJSONObject("date").getString("start"))
        assertFalse("columns that don't exist are skipped", json.has("Waiting on"))
        val bad = PropsBuilder(d).select("Status", "Someday/Maybe").json
        assertFalse("a status option that doesn't exist is skipped", bad.has("State"))
    }

    @Test fun `a note page has the distilled layers and its links`() {
        val b = Brain(tmp.newFolder())
        val p = b.upsert(null, Kind.PROJECT, "Site").apply { notionId = "proj-page" }
        val n = Note(
            "n1", 0, transcript = "म डेमो", title = "Short demos sell", kind = "Idea", summary = "Sum",
            keyPoints = listOf("**k**"), body = "Body", translation = "I demo", language = "ne", placeId = p.id,
            relatedIds = listOf("n0", "missing"), stage = Stage.READY,
        )
        val d = db(
            Para.NOTES,
            "Project" to PropInfo("Project", "relation", emptyList()),
            "Area" to PropInfo("Area", "relation", emptyList()),
            "Related" to PropInfo("Related", "relation", emptyList()),
            "Filed" to PropInfo("Filed", "select", listOf("Inbox", "Filed")),
            "Language" to PropInfo("Language", "select", listOf("English", "Nepali", "Mixed")),
            "Archived" to PropInfo("Archived", "checkbox", emptyList()),
        )
        val props = SecondBrain.noteProps(d, n, b) { id -> if (id == "n0") "page-0" else null }
        assertEquals("proj-page", props.getJSONObject("Project").getJSONArray("relation").getJSONObject(0).getString("id"))
        assertEquals(0, props.getJSONObject("Area").getJSONArray("relation").length())
        assertEquals(1, props.getJSONObject("Related").getJSONArray("relation").length())
        assertEquals("Filed", props.getJSONObject("Filed").getJSONObject("select").getString("name"))
        assertEquals("Nepali", props.getJSONObject("Language").getJSONObject("select").getString("name"))
        val tasks = listOf(Task("t", "Record demo", noteId = "n1"))
        val types = SecondBrain.noteBlocks(n, tasks).map { it.getString("type") }
        assertEquals(listOf("callout", "heading_2", "bulleted_list_item", "heading_2", "bulleted_list_item", "heading_2", "paragraph", "toggle", "toggle"), types)
    }

    @Test fun `the map survives the cache round trip`() {
        val m = BrainMap("root", mapOf(Para.NOTES to db(Para.NOTES, "Kind" to PropInfo("Type", "select", listOf("Idea")))), listOf("Notes: created"))
        val back = BrainMap.fromJson(JSONObject(m.toJson().toString()))
        assertEquals("Type", back.db(Para.NOTES)!!.props.getValue("Kind").name)
        assertEquals(listOf("Idea"), back.db(Para.NOTES)!!.props.getValue("Kind").options)
        assertEquals(listOf("Notes: created"), back.report)
    }

    @Test fun `reads a project row from Notion`() {
        val d = DbInfo(
            Para.PROJECTS, "db", "ds", "Projects", "Name",
            mapOf(
                "Status" to PropInfo("Status", "select", emptyList()),
                "Area" to PropInfo("Area", "relation", emptyList()),
                "Deadline" to PropInfo("Due", "date", emptyList()),
                "Outcome" to PropInfo("Outcome", "rich_text", emptyList()),
            ),
        )
        val page = JSONObject(
            """{"id": "p1", "properties": {
              "Name": {"title": [{"plain_text": "Site"}]},
              "Status": {"select": {"name": "On hold"}},
              "Area": {"relation": [{"id": "a1"}]},
              "Due": {"date": {"start": "2027-01-31"}},
              "Outcome": {"rich_text": [{"plain_text": "Live"}]}}}""",
        )
        val r = SecondBrain.remoteItem(d, page)!!
        assertEquals("Site", r.name)
        assertEquals("On hold", r.status)
        assertEquals("a1", r.areaNotionId)
        assertEquals("2027-01-31", r.deadline)
        assertEquals("Live", r.description)
    }

    // ---- Thomas Frank's PARA template, as the Notion API describes it
    private fun rel(ds: String) = JSONObject().put("type", "relation").put("relation", JSONObject().put("data_source_id", ds))
    private fun sel(type: String, vararg o: String) = JSONObject().put("type", type)
        .put(type, JSONObject().put("options", org.json.JSONArray(o.map { JSONObject().put("name", it) })))
    private fun simple(type: String) = JSONObject().put("type", type)
    private fun cand(id: String, title: String, vararg p: Pair<String, JSONObject>) =
        Candidate(id, "db-$id", title, JSONObject().also { o -> p.forEach { (k, v) -> o.put(k, v) } })

    private val tfAreas = cand(
        "ar", "Areas/Resources", "Name" to simple("title"), "Type" to sel("select", "Resource", "Area"),
        "Archive" to simple("checkbox"), "Notes" to rel("no"), "Projects" to rel("pr"), "Root Area" to rel("ar"),
    )
    private val tfProjects = cand(
        "pr", "Projects", "Name" to simple("title"), "Status" to sel("status", "Not started", "Someday", "In progress", "Done"),
        "Area" to rel("ar"), "Due Date" to simple("date"), "Archive" to simple("checkbox"), "Notes" to rel("no"), "Tasks" to rel("ta"),
    )
    private val tfNotes = cand(
        "no", "Notes", "Name" to simple("title"), "Type" to sel("select", "📚 Resources", "💭 Thoughts", "📓 Journal", "🛠️ Build Log"),
        "Area" to rel("ar"), "Project" to rel("pr"), "Archive" to simple("checkbox"), "Created Date" to simple("date"),
    )
    private val tfTasks = cand(
        "ta", "Tasks [PT]", "Name" to simple("title"), "Done" to sel("status", "Not started", "In progress", "Done"),
        "Due" to simple("date"), "Project" to rel("pr"), "Priority" to sel("select", "💤 Low", "⏳ Medium", "🚨 High"),
    )
    private val others = listOf(
        cand("x1", "Notes", "Name" to simple("title")), // an unrelated database with the same name
        cand("x2", "Archives", "Name" to simple("title")),
        cand("x3", "Web Clips", "Name" to simple("title"), "Project" to rel("pr")),
    )

    @Test fun `finds Thomas Frank's PARA databases anywhere in the workspace`() {
        val chosen = Para.choose(others + listOf(tfAreas, tfProjects, tfNotes, tfTasks))
        assertEquals("pr", chosen[Para.PROJECTS]?.dataSourceId)
        assertEquals("no", chosen[Para.NOTES]?.dataSourceId) // the linked one, not the lone "Notes"
        assertEquals("ta", chosen[Para.TASKS]?.dataSourceId)
        assertEquals("ar", chosen[Para.AREAS]?.dataSourceId)
        assertEquals("ar", chosen[Para.RESOURCES]?.dataSourceId) // one database, split by Type
        assertNull(chosen[Para.GOALS])
        assertTrue(Para.isCombined(tfAreas))
    }

    private fun tfDb(key: String, c: Candidate): DbInfo {
        val sources = mapOf(Para.AREAS to "ar", Para.RESOURCES to "ar", Para.PROJECTS to "pr", Para.NOTES to "no", Para.TASKS to "ta")
        val (found, _) = BrainMap.matchProps(Para.def(key), c.properties, sources)
        return DbInfo(key, c.databaseId, c.dataSourceId, c.title, "Name", found, combined = key == Para.AREAS || key == Para.RESOURCES)
    }

    @Test fun `writes into the template's own columns and options only`() {
        val brain = Brain(tmp.newFolder())
        val area = brain.upsert(null, Kind.AREA, "Homelab", null, null, null, null, null).apply { notionId = "a-page" }
        val res = brain.upsert(null, Kind.RESOURCE, "Linux", null, null, null, null, null).apply { notionId = "r-page" }
        val proj = brain.upsert(null, Kind.PROJECT, "NAS rebuild", "On hold", area.id, null, null, "2027-01-31")

        val p = SecondBrain.itemProps(tfDb(Para.PROJECTS, tfProjects), proj, brain)
        assertEquals("Someday", p.getJSONObject("Status").getJSONObject("status").getString("name"))
        assertEquals("2027-01-31", p.getJSONObject("Due Date").getJSONObject("date").getString("start"))
        assertFalse(p.getJSONObject("Archive").getBoolean("checkbox"))
        proj.status = "Archived"
        val archived = SecondBrain.itemProps(tfDb(Para.PROJECTS, tfProjects), proj, brain)
        assertTrue(archived.getJSONObject("Archive").getBoolean("checkbox"))
        assertFalse(archived.has("Status"))

        val r = SecondBrain.itemProps(tfDb(Para.RESOURCES, tfAreas), res, brain)
        assertEquals("Resource", r.getJSONObject("Type").getJSONObject("select").getString("name"))

        val task = Task("t", "Order disks", status = TaskStatus.WAITING, waitingOn = "Shop", projectId = proj.id)
        val tasksDb = tfDb(Para.TASKS, tfTasks)
        val tp = SecondBrain.taskProps(tasksDb, task, brain, null)
        assertEquals("Not started", tp.getJSONObject("Done").getJSONObject("status").getString("name"))
        assertFalse(tp.has("Priority"))
        assertEquals(2, SecondBrain.taskBlocks(tasksDb, task).size) // GTD status + waiting on, in the page

        val n = Note("n1", 0L).apply { title = "ZFS beats RAID cards"; kind = "Reference"; placeId = res.id; transcript = "x" }
        val np = SecondBrain.noteProps(tfDb(Para.NOTES, tfNotes), n, brain) { null }
        assertEquals("📚 Resources", np.getJSONObject("Type").getJSONObject("select").getString("name"))
        assertEquals("r-page", np.getJSONObject("Area").getJSONArray("relation").getJSONObject(0).getString("id"))
        assertTrue(np.has("Created Date"))
        assertFalse(np.has("Filed")) // no such column: never added
    }

    @Test fun `reads areas, resources and project statuses back`() {
        fun page(id: String, name: String, vararg p: Pair<String, JSONObject>) = JSONObject().put("id", id).put(
            "properties",
            JSONObject().put("Name", JSONObject().put("title", org.json.JSONArray().put(JSONObject().put("plain_text", name)))).also { o -> p.forEach { (k, v) -> o.put(k, v) } },
        )
        val areas = tfDb(Para.AREAS, tfAreas)
        val a = page("1", "Homelab", "Type" to JSONObject().put("select", JSONObject().put("name", "Area")), "Archive" to JSONObject().put("checkbox", false))
        val r = page("2", "Linux", "Type" to JSONObject().put("select", JSONObject().put("name", "Resource")), "Archive" to JSONObject().put("checkbox", true))
        assertEquals(Kind.AREA, SecondBrain.kindOfRow(areas, a))
        assertEquals(Kind.RESOURCE, SecondBrain.kindOfRow(areas, r))
        assertEquals("Active", SecondBrain.remoteItem(areas, a, Kind.AREA)?.status)
        assertEquals("Archived", SecondBrain.remoteItem(areas, r, Kind.RESOURCE)?.status)
        val projects = tfDb(Para.PROJECTS, tfProjects)
        val p = page("3", "NAS", "Status" to JSONObject().put("status", JSONObject().put("name", "Someday")))
        assertEquals("On hold", SecondBrain.remoteItem(projects, p)?.status)
        val q = page("4", "Blog", "Status" to JSONObject().put("status", JSONObject().put("name", "Not started")))
        assertEquals("Active", SecondBrain.remoteItem(projects, q)?.status)
    }

    @Test fun `maps note kinds onto renamed options`() {
        val opts = listOf("Journal", "Thought", "Log", "Resource")
        assertEquals("Thought", Para.pick("Idea", opts))
        assertEquals("Thought", Para.pick("Meeting", opts))
        assertEquals("Resource", Para.pick("Reference", opts))
        assertEquals("Journal", Para.pick("Journal", opts))
        assertNull(Para.pick("Idea", listOf("Recipe")))
    }
}
