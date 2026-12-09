// Notes saved on the phone as one JSON file.
package com.ideastick.ideastick.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Stage {
    const val TRANSCRIBING = "transcribing"
    const val ORGANIZING = "organizing"
    const val SYNCING = "syncing" // sorted, waiting to be saved in Notion
    const val READY = "ready"
    const val FAILED = "failed"
}

class Note(
    val id: String,
    val createdAt: Long,
    var recordedAt: Long? = null,
    var stickClipId: Long? = null,
    var audioPath: String? = null,
    var transcript: String = "",
    var title: String = "",
    var category: String = "Inbox",
    var priority: String = "medium",
    var tags: List<String> = emptyList(),
    var actionItems: List<String> = emptyList(),
    var due: String? = null, // YYYY-MM-DD
    var done: Boolean = false,
    var stage: String = Stage.TRANSCRIBING,
    var error: String? = null,
    var project: String? = null,
    var notionUrl: String? = null,
    /** Column values for Notion (JSON), kept until the row is created. */
    var notionValues: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("createdAt", createdAt)
        put("recordedAt", recordedAt ?: JSONObject.NULL)
        put("stickClipId", stickClipId ?: JSONObject.NULL)
        put("audioPath", audioPath ?: JSONObject.NULL)
        put("transcript", transcript)
        put("title", title)
        put("category", category)
        put("priority", priority)
        put("tags", JSONArray(tags))
        put("actionItems", JSONArray(actionItems))
        put("due", due ?: JSONObject.NULL)
        put("done", done)
        put("stage", stage)
        put("error", error ?: JSONObject.NULL)
        put("project", project ?: JSONObject.NULL)
        put("notionUrl", notionUrl ?: JSONObject.NULL)
        put("notionValues", notionValues ?: JSONObject.NULL)
    }

    companion object {
        private fun JSONObject.optStringOrNull(k: String): String? =
            if (isNull(k) || !has(k)) null else getString(k)

        private fun JSONObject.optLongOrNull(k: String): Long? =
            if (isNull(k) || !has(k)) null else getLong(k)

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).map { getString(it) }

        fun fromJson(j: JSONObject) = Note(
            id = j.getString("id"),
            createdAt = j.getLong("createdAt"),
            recordedAt = j.optLongOrNull("recordedAt"),
            stickClipId = j.optLongOrNull("stickClipId"),
            audioPath = j.optStringOrNull("audioPath"),
            transcript = j.optString("transcript", ""),
            title = j.optString("title", ""),
            category = j.optString("category", "Inbox"),
            priority = j.optString("priority", "medium"),
            tags = j.optJSONArray("tags").strings(),
            actionItems = j.optJSONArray("actionItems").strings(),
            due = j.optStringOrNull("due"),
            done = j.optBoolean("done", false),
            stage = j.optString("stage", Stage.READY),
            error = j.optStringOrNull("error"),
            project = j.optStringOrNull("project"),
            notionUrl = j.optStringOrNull("notionUrl"),
            notionValues = j.optStringOrNull("notionValues"),
        )
    }
}

class NotesStore(dir: File) {
    private val file = File(dir, "notes.json")
    val audioDir = File(dir, "audio").apply { mkdirs() }
    val notes = mutableListOf<Note>()

    init {
        if (file.exists()) {
            try {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) notes.add(Note.fromJson(arr.getJSONObject(i)))
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun save() {
        val arr = JSONArray()
        notes.forEach { arr.put(it.toJson()) }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    @Synchronized
    fun toJson(): JSONArray = JSONArray().also { arr -> notes.forEach { arr.put(it.toJson()) } }

    @Synchronized
    fun find(id: String) = notes.firstOrNull { it.id == id }

    @Synchronized
    fun hasStickClip(clipId: Long) = notes.any { it.stickClipId == clipId }

    @Synchronized
    fun add(n: Note) {
        notes.add(0, n)
        save()
    }

    @Synchronized
    fun remove(n: Note) {
        notes.remove(n)
        n.audioPath?.let { File(it).delete() }
        save()
    }
}
