// Notes saved on the phone as one JSON file.
package com.pocketpilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Stage {
    const val TRANSCRIBING = "transcribing"
    /** Has text, waiting for the AI (e.g. no internet yet). */
    const val ORGANIZING = "organizing"
    const val READY = "ready"
    const val FAILED = "failed"
}

/** Note kinds (Zettelkasten-style: what the note is). */
object NoteKind {
    val ALL = listOf("Idea", "Action", "Reference", "Journal", "Meeting", "Question")
}

class Note(
    val id: String,
    val createdAt: Long,
    var recordedAt: Long? = null,
    var stickClipId: Long? = null,
    var audioPath: String? = null,
    /** What speech recognition heard, untouched. */
    var transcript: String = "",
    /** A title that states the point. */
    var title: String = "",
    /** One of [NoteKind.ALL], or null while unsorted. */
    var kind: String? = null,
    var summary: String = "",
    var keyPoints: List<String> = emptyList(),
    /** The cleaned-up note in the spoken language, key phrases in **bold**. */
    var body: String = "",
    /** English translation when the note wasn't spoken in English. */
    var translation: String? = null,
    /** en | ne | mixed */
    var language: String? = null,
    /** The Project/Area/Resource it is filed in; null = Inbox. */
    var placeId: String? = null,
    /** "ai" or "you". */
    var placedBy: String? = null,
    var reason: String? = null,
    /** Where the AI would put it when it wasn't sure, e.g. "Project: Website". */
    var suggestedPlace: String? = null,
    var suggestedProject: String? = null,
    var relatedIds: List<String> = emptyList(),
    var archived: Boolean = false,
    var stage: String = Stage.TRANSCRIBING,
    var error: String? = null,
    var notionPageId: String? = null,
    var notionUrl: String? = null,
    /** Changed on the phone and not yet in Notion. */
    var dirty: Boolean = false,
    var promptVersion: Int? = null,
) {
    val inInbox get() = placeId == null

    /** Bumped on every change (not saved), so a sync can tell if the note changed while it was uploading. */
    @Volatile var rev = 0

    /** Marks the note as changed on the phone. */
    fun touch() {
        rev++
        dirty = true
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("createdAt", createdAt)
        put("recordedAt", recordedAt ?: JSONObject.NULL)
        put("stickClipId", stickClipId ?: JSONObject.NULL)
        put("audioPath", audioPath ?: JSONObject.NULL)
        put("transcript", transcript)
        put("title", title)
        put("kind", kind ?: JSONObject.NULL)
        put("summary", summary)
        put("keyPoints", JSONArray(keyPoints))
        put("body", body)
        put("translation", translation ?: JSONObject.NULL)
        put("language", language ?: JSONObject.NULL)
        put("placeId", placeId ?: JSONObject.NULL)
        put("placedBy", placedBy ?: JSONObject.NULL)
        put("reason", reason ?: JSONObject.NULL)
        put("suggestedPlace", suggestedPlace ?: JSONObject.NULL)
        put("suggestedProject", suggestedProject ?: JSONObject.NULL)
        put("relatedIds", JSONArray(relatedIds))
        put("archived", archived)
        put("stage", stage)
        put("error", error ?: JSONObject.NULL)
        put("notionPageId", notionPageId ?: JSONObject.NULL)
        put("notionUrl", notionUrl ?: JSONObject.NULL)
        put("dirty", dirty)
        put("promptVersion", promptVersion ?: JSONObject.NULL)
    }

    companion object {
        private fun JSONObject.s(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)
        private fun JSONObject.l(k: String): Long? = if (isNull(k) || !has(k)) null else getLong(k)
        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).map { getString(it) }

        /** Also reads notes saved by 0.1 (category/priority/tags are dropped; done -> archived). */
        fun fromJson(j: JSONObject): Note {
            val legacyText = j.optString("transcript", "")
            val parts = legacyText.split("\n\n--- original ---\n", limit = 2)
            val legacy = !j.has("body") && parts.size == 2
            return Note(
                id = j.getString("id"),
                createdAt = j.getLong("createdAt"),
                recordedAt = j.l("recordedAt"),
                stickClipId = j.l("stickClipId"),
                audioPath = j.s("audioPath"),
                transcript = if (legacy) parts[1] else legacyText,
                title = j.optString("title", ""),
                kind = j.s("kind"),
                summary = j.optString("summary", ""),
                keyPoints = j.optJSONArray("keyPoints").strings(),
                body = if (legacy) parts[0] else j.optString("body", ""),
                translation = j.s("translation"),
                language = j.s("language"),
                placeId = j.s("placeId"),
                placedBy = j.s("placedBy"),
                reason = j.s("reason"),
                suggestedPlace = j.s("suggestedPlace") ?: j.s("project")?.let { "Project: $it" },
                suggestedProject = j.s("suggestedProject"),
                relatedIds = j.optJSONArray("relatedIds").strings(),
                archived = j.optBoolean("archived", j.optBoolean("done", false)),
                stage = j.optString("stage", Stage.READY).let { if (it == "syncing") Stage.READY else it },
                error = j.s("error"),
                notionPageId = j.s("notionPageId"),
                notionUrl = j.s("notionUrl"),
                dirty = j.optBoolean("dirty", false),
                promptVersion = if (j.has("promptVersion") && !j.isNull("promptVersion")) j.getInt("promptVersion") else null,
            )
        }

        /** First words of the transcript, used until the AI gives a better title. */
        fun quickTitle(text: String): String {
            val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            return (words.take(7).joinToString(" ") + if (words.size > 7) "..." else "").ifEmpty { "Voice note" }
        }
    }
}

class NotesStore(dir: File) {
    private val file = File(dir, "notes.json")
    val audioDir = File(dir, "audio").apply { mkdirs() }
    val notes = mutableListOf<Note>()

    init {
        if (file.exists()) {
            var lost = false
            try {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    try { notes.add(Note.fromJson(arr.getJSONObject(i))) } catch (_: Exception) { lost = true }
                }
            } catch (_: Exception) {
                lost = true
            }
            // Keep a copy of a file that couldn't be fully read, so the next save doesn't lose notes for good.
            if (lost) file.copyTo(File(dir, "notes.unreadable-${System.currentTimeMillis()}.json"), overwrite = true)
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
