// What happened to each note, step by step, kept on the phone so the user can
// see why a note went where it did and tune the AI's instructions.
//
// One JSON object per line (JSONL). Only the newest [keep] entries are kept.
package com.pocketpilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Step {
    const val TRANSCRIBE = "transcribe"
    const val ORGANIZE = "organize"
    const val FILE = "file"
    const val SYNC = "sync"
    const val MOVE = "move"
    const val SETUP = "setup"
}

class ActivityLog(dir: File, private val keep: Int = 500) {
    val file = File(dir, "activity.jsonl")
    private var seq = 0L

    /**
     * Adds an entry. [detail] holds the large parts (prompt, AI reply) that are
     * only shown when an entry is opened. Returns the entry id.
     */
    @Synchronized
    fun add(step: String, noteId: String?, ok: Boolean, message: String, detail: JSONObject? = null): String {
        val id = "${System.currentTimeMillis()}-${seq++}"
        val e = JSONObject()
            .put("id", id)
            .put("at", System.currentTimeMillis())
            .put("step", step)
            .put("noteId", noteId ?: JSONObject.NULL)
            .put("ok", ok)
            .put("message", message)
        if (detail != null) e.put("detail", detail)
        // JSONObject escapes newlines, so each entry stays on one line.
        file.appendText(e.toString() + "\n")
        trim()
        return id
    }

    private var sinceTrim = 0

    private fun trim() {
        if (++sinceTrim < minOf(50, keep) && file.length() < 8L * 1024 * 1024) return
        sinceTrim = 0
        val lines = file.readLines().filter { it.isNotBlank() }
        if (lines.size <= keep) return
        val tmp = File(file.path + ".tmp")
        tmp.writeText(lines.takeLast(keep).joinToString("\n", postfix = "\n"))
        tmp.renameTo(file)
    }

    @Synchronized
    private fun all(): List<JSONObject> =
        if (!file.exists()) emptyList()
        else file.readLines().mapNotNull { l -> if (l.isBlank()) null else runCatching { JSONObject(l) }.getOrNull() }

    /** Newest first, without the large details. */
    @Synchronized
    fun list(limit: Int = 300, noteId: String? = null): JSONArray {
        val out = JSONArray()
        all().asReversed().asSequence()
            .filter { noteId == null || it.optString("noteId") == noteId }
            .take(limit)
            .forEach { e ->
                val c = JSONObject(e.toString())
                c.remove("detail")
                c.put("hasDetail", e.has("detail"))
                out.put(c)
            }
        return out
    }

    @Synchronized
    fun get(id: String): JSONObject? = all().lastOrNull { it.optString("id") == id }

    /** The last organize entry for a note (for re-running). */
    @Synchronized
    fun lastOrganize(noteId: String): JSONObject? =
        all().lastOrNull { it.optString("noteId") == noteId && it.optString("step") == Step.ORGANIZE && it.has("detail") }

    @Synchronized
    fun size() = all().size
}
