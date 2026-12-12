// The second brain kept on the phone: PARA (Projects, Areas, Resources; archived
// items stay with an "Archived" status), PPV Goals above projects, and GTD tasks.
//
// It works with no internet and no Notion. When Notion is connected it is a
// mirror: anything changed here is marked dirty and pushed later (the phone's
// change wins), and edits made in Notion to Areas/Goals/Projects/Resources are
// pulled in.
package com.pocketpilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Kind {
    const val AREA = "area"
    const val GOAL = "goal"
    const val PROJECT = "project"
    const val RESOURCE = "resource"
    val ALL = listOf(AREA, GOAL, PROJECT, RESOURCE)

    fun label(kind: String) = when (kind) {
        AREA -> "Area"
        GOAL -> "Goal"
        PROJECT -> "Project"
        else -> "Resource"
    }

    /** Status choices per kind (the same names are used in Notion). */
    fun statuses(kind: String) = when (kind) {
        AREA, RESOURCE -> listOf("Active", "Archived")
        GOAL -> listOf("Active", "Achieved", "Dropped")
        else -> listOf("Active", "On hold", "Done", "Archived")
    }
}

object TaskStatus {
    const val INBOX = "Inbox"
    const val NEXT = "Next action"
    const val WAITING = "Waiting for"
    const val SOMEDAY = "Someday/Maybe"
    const val DONE = "Done"
    val ALL = listOf(INBOX, NEXT, WAITING, SOMEDAY, DONE)
}

private fun JSONObject.str(k: String): String? = if (!has(k) || isNull(k)) null else getString(k)

/** An Area, Goal, Project or Resource. */
class Item(
    val id: String,
    val kind: String,
    var name: String,
    var status: String = "Active",
    var areaId: String? = null,
    var goalId: String? = null,
    /** Area/Resource description, or a Project's outcome. */
    var description: String = "",
    /** Project deadline or Goal target date, YYYY-MM-DD. */
    var deadline: String? = null,
    var notionId: String? = null,
    /** Changed on the phone and not yet in Notion. */
    var dirty: Boolean = true,
) {
    val active get() = status == "Active"
    val label get() = "${Kind.label(kind)}: $name"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("kind", kind); put("name", name); put("status", status)
        put("areaId", areaId ?: JSONObject.NULL); put("goalId", goalId ?: JSONObject.NULL)
        put("description", description); put("deadline", deadline ?: JSONObject.NULL)
        put("notionId", notionId ?: JSONObject.NULL); put("dirty", dirty)
    }

    companion object {
        fun fromJson(j: JSONObject) = Item(
            j.getString("id"), j.getString("kind"), j.getString("name"), j.optString("status", "Active"),
            j.str("areaId"), j.str("goalId"), j.optString("description", ""), j.str("deadline"),
            j.str("notionId"), j.optBoolean("dirty", true),
        )
    }
}

/** A GTD action. */
class Task(
    val id: String,
    var title: String,
    var status: String = TaskStatus.NEXT,
    var due: String? = null,
    var waitingOn: String? = null,
    var projectId: String? = null,
    var areaId: String? = null,
    var noteId: String? = null,
    var notionId: String? = null,
    var dirty: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("status", status)
        put("due", due ?: JSONObject.NULL); put("waitingOn", waitingOn ?: JSONObject.NULL)
        put("projectId", projectId ?: JSONObject.NULL); put("areaId", areaId ?: JSONObject.NULL)
        put("noteId", noteId ?: JSONObject.NULL); put("notionId", notionId ?: JSONObject.NULL)
        put("dirty", dirty); put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(j: JSONObject) = Task(
            j.getString("id"), j.getString("title"), j.optString("status", TaskStatus.NEXT),
            j.str("due"), j.str("waitingOn"), j.str("projectId"), j.str("areaId"), j.str("noteId"),
            j.str("notionId"), j.optBoolean("dirty", true), j.optLong("createdAt", System.currentTimeMillis()),
        )
    }
}

/** A row read back from one of the Notion databases (Areas, Goals, Projects, Resources). */
class RemoteItem(
    val notionId: String,
    val name: String,
    val status: String?,
    val areaNotionId: String? = null,
    val goalNotionId: String? = null,
    val description: String = "",
    val deadline: String? = null,
)

class Brain(dir: File) {
    private val file = File(dir, "brain.json")
    val items = mutableListOf<Item>()
    val tasks = mutableListOf<Task>()
    /** Notion pages to move to the trash (notes deleted on the phone). */
    val trash = mutableListOf<String>()
    private var seq = 0L

    init {
        if (file.exists()) {
            var lost = false
            try {
                val j = JSONObject(file.readText())
                j.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) runCatching { items += Item.fromJson(a.getJSONObject(i)) }.onFailure { lost = true } }
                j.optJSONArray("tasks")?.let { a -> for (i in 0 until a.length()) runCatching { tasks += Task.fromJson(a.getJSONObject(i)) }.onFailure { lost = true } }
                j.optJSONArray("trash")?.let { a -> for (i in 0 until a.length()) trash += a.optString(i) }
            } catch (_: Exception) {
                lost = true
            }
            if (lost) file.copyTo(File(file.parentFile, "brain.unreadable-${System.currentTimeMillis()}.json"), overwrite = true)
        }
    }

    @Synchronized
    fun newId(prefix: String) = "$prefix${System.currentTimeMillis().toString(36)}${(seq++).toString(36)}"

    @Synchronized
    fun save() {
        val j = JSONObject()
            .put("items", JSONArray().also { a -> items.forEach { a.put(it.toJson()) } })
            .put("tasks", JSONArray().also { a -> tasks.forEach { a.put(it.toJson()) } })
            .put("trash", JSONArray(trash))
        val tmp = File(file.path + ".tmp")
        tmp.writeText(j.toString())
        tmp.renameTo(file)
    }

    @Synchronized fun item(id: String?) = id?.let { i -> items.firstOrNull { it.id == i } }
    @Synchronized fun task(id: String) = tasks.firstOrNull { it.id == id }
    @Synchronized fun byNotionId(nid: String?) = nid?.let { n -> items.firstOrNull { sameId(it.notionId, n) } }
    @Synchronized fun active(kind: String) = items.filter { it.kind == kind && it.active }
    @Synchronized fun tasksOf(noteId: String) = tasks.filter { it.noteId == noteId }

    /** Notes can live in a Project, an Area or a Resource (never a Goal). */
    @Synchronized
    fun places(): List<Item> = listOf(Kind.PROJECT, Kind.AREA, Kind.RESOURCE).flatMap { active(it) }

    /** "Project: Website" -> the item. */
    @Synchronized
    fun placeByLabel(label: String?): Item? = label?.let { l -> places().firstOrNull { it.label.equals(l, ignoreCase = true) } }

    /** Creates or edits an item; returns it. */
    @Synchronized
    fun upsert(
        id: String?, kind: String, name: String, status: String? = null, areaId: String? = null,
        goalId: String? = null, description: String? = null, deadline: String? = null,
    ): Item {
        val it = item(id) ?: Item(newId(kind.take(1)), kind, name.trim()).also { items += it }
        it.name = name.trim()
        if (status != null && status in Kind.statuses(kind)) it.status = status
        it.areaId = areaId?.takeIf { a -> item(a)?.kind == Kind.AREA }
        it.goalId = goalId?.takeIf { g -> item(g)?.kind == Kind.GOAL }
        if (description != null) it.description = description.trim()
        it.deadline = deadline?.takeIf { d -> DATE.matches(d) }
        it.dirty = true
        save()
        return it
    }

    @Synchronized
    fun addTask(t: Task): Task {
        tasks += t
        save()
        return t
    }

    @Synchronized
    fun setTaskStatus(id: String, status: String) {
        val t = task(id) ?: return
        if (status !in TaskStatus.ALL) return
        t.status = status
        t.dirty = true
        save()
    }

    @Synchronized
    fun removeTasksOf(noteId: String) {
        tasks.filter { it.noteId == noteId }.forEach { t -> t.notionId?.let { trash += it } }
        tasks.removeAll { it.noteId == noteId }
        save()
    }

    /**
     * Brings in rows read from a Notion database. A row the phone changed but hasn't
     * pushed yet is left alone (the phone wins). Rows that were made on the phone
     * before Notion was connected are matched by name, so nothing is doubled.
     * Items that vanished from Notion are archived here, not deleted, because notes
     * may still point at them.
     */
    @Synchronized
    fun mergeFromNotion(kind: String, rows: List<RemoteItem>) {
        val seen = mutableSetOf<String>()
        for (r in rows) {
            var it = byNotionId(r.notionId)
            if (it == null) {
                it = items.firstOrNull { x -> x.kind == kind && x.notionId == null && x.name.equals(r.name, ignoreCase = true) }
                if (it != null) it.notionId = r.notionId
            }
            if (it == null) {
                it = Item(newId(kind.take(1)), kind, r.name, notionId = r.notionId, dirty = false)
                items += it
            } else if (it.dirty) {
                seen += it.id
                continue
            }
            seen += it.id
            it.name = r.name
            r.status?.takeIf { s -> s in Kind.statuses(kind) }?.let { s -> it.status = s }
            it.areaId = byNotionId(r.areaNotionId)?.takeIf { a -> a.kind == Kind.AREA }?.id
            it.goalId = byNotionId(r.goalNotionId)?.takeIf { g -> g.kind == Kind.GOAL }?.id
            it.description = r.description
            it.deadline = r.deadline?.take(10)
            it.dirty = false
        }
        items.filter { it.kind == kind && it.notionId != null && it.id !in seen && !it.dirty }
            .forEach { it.status = if (kind == Kind.GOAL) "Dropped" else "Archived" }
        save()
    }

    @Synchronized
    fun dirtyCount() = items.count { it.dirty } + tasks.count { it.dirty } + trash.size

    @Synchronized
    fun toJson(): JSONObject = JSONObject()
        .put("items", JSONArray().also { a -> items.forEach { a.put(it.toJson()) } })
        .put("tasks", JSONArray().also { a -> tasks.forEach { a.put(it.toJson()) } })

    companion object {
        val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
        fun sameId(a: String?, b: String?) = a != null && b != null && a.replace("-", "") == b.replace("-", "")
    }
}
