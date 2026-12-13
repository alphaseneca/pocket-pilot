package com.pocketpilot.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrainTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `items and tasks survive a restart with their pending changes`() {
        val dir = tmp.newFolder()
        val b = Brain(dir)
        val area = b.upsert(null, Kind.AREA, " Health ")
        val p = b.upsert(null, Kind.PROJECT, "Run 10k", areaId = area.id, deadline = "2027-03-01", status = "On hold")
        b.upsert(null, Kind.PROJECT, "Bad links", areaId = p.id, deadline = "soon")
        b.addTask(Task("t1", "Buy shoes", projectId = p.id, noteId = "n1"))
        b.trash += "old-page"
        b.save()
        val again = Brain(dir)
        val p2 = again.item(p.id)!!
        assertEquals("Run 10k", p2.name)
        assertEquals(area.id, p2.areaId)
        assertEquals("On hold", p2.status)
        assertTrue("not yet in Notion", p2.dirty)
        val bad = again.items.first { it.name == "Bad links" }
        assertNull("an area must be an area", bad.areaId)
        assertNull("not a date", bad.deadline)
        assertEquals("Buy shoes", again.tasksOf("n1").single().title)
        assertEquals(listOf("old-page"), again.trash)
        assertEquals(5, again.dirtyCount())
    }

    @Test fun `only active projects, areas and resources are places`() {
        val b = Brain(tmp.newFolder())
        b.upsert(null, Kind.PROJECT, "Done one", status = "Done")
        b.upsert(null, Kind.GOAL, "A goal")
        val r = b.upsert(null, Kind.RESOURCE, "Recipes")
        assertEquals(listOf("Resource: Recipes"), b.places().map { it.label })
        assertEquals(r, b.placeByLabel("resource: recipes"))
    }

    @Test fun `Notion edits come in, but a change made on the phone wins`() {
        val b = Brain(tmp.newFolder())
        val mine = b.upsert(null, Kind.AREA, "Health") // made before Notion was connected
        b.mergeFromNotion(Kind.AREA, listOf(RemoteItem("aaaa", "health", "Active"), RemoteItem("bbbb", "Work", "Active")))
        assertEquals("aaaa", mine.notionId)
        assertEquals("matched by name, not doubled", 2, b.items.size)
        assertTrue("still has its local change to push", mine.dirty)
        mine.dirty = false
        b.mergeFromNotion(Kind.AREA, listOf(RemoteItem("aaaa", "Health & fitness", "Active"), RemoteItem("bbbb", "Work", "Archived")))
        assertEquals("Health & fitness", mine.name)
        assertEquals("Archived", b.byNotionId("bbbb")!!.status)
        // Phone edit not pushed yet: Notion's version is ignored.
        b.upsert(mine.id, Kind.AREA, "Health")
        b.mergeFromNotion(Kind.AREA, listOf(RemoteItem("aaaa", "Renamed in Notion", "Active")))
        assertEquals("Health", mine.name)
        // Gone from Notion: archived, not deleted (notes may point at it).
        val work = b.byNotionId("bbbb")!!
        assertEquals("Archived", work.status)
        assertTrue(b.items.contains(work))
    }

    @Test fun `projects link to areas and goals by Notion id`() {
        val b = Brain(tmp.newFolder())
        b.mergeFromNotion(Kind.AREA, listOf(RemoteItem("a-1", "Work", "Active")))
        b.mergeFromNotion(Kind.GOAL, listOf(RemoteItem("g-1", "Grow", "Active", areaNotionId = "a1")))
        b.mergeFromNotion(Kind.PROJECT, listOf(RemoteItem("p1", "Site", "Active", "a-1", "g1", "Live", "2027-01-31T00:00:00")))
        val p = b.byNotionId("p1")!!
        assertEquals(b.byNotionId("a1")!!.id, p.areaId)
        assertEquals(b.byNotionId("g-1")!!.id, p.goalId)
        assertEquals("2027-01-31", p.deadline)
        assertFalse(p.dirty)
    }

    @Test fun `deleting a note's tasks sends their pages to the trash`() {
        val b = Brain(tmp.newFolder())
        b.addTask(Task("t1", "A", noteId = "n", notionId = "page-1"))
        b.addTask(Task("t2", "B", noteId = "other"))
        b.removeTasksOf("n")
        assertEquals(listOf("t2"), b.tasks.map { it.id })
        assertEquals(listOf("page-1"), b.trash)
        b.setTaskStatus("t2", "Nonsense")
        assertEquals(TaskStatus.NEXT, b.task("t2")!!.status)
        b.setTaskStatus("t2", TaskStatus.DONE)
        assertEquals(TaskStatus.DONE, b.task("t2")!!.status)
    }
}
