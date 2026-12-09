// Ties everything together: stick -> audio file -> transcript -> organized note.
// Lives for the whole app process (kept alive by KeepAliveService), so notes
// arrive even when no screen is open. The React Native UI only reads its state
// and calls its actions through IdeaStickModule.
package com.ideastick.ideastick.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class Engine private constructor(private val ctx: Context) {
    companion object {
        @Volatile private var instance: Engine? = null

        fun get(ctx: Context): Engine =
            instance ?: synchronized(this) {
                instance ?: Engine(ctx.applicationContext).also { instance = it }
            }
    }

    private val prefs = ctx.getSharedPreferences("idea_stick", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val pipeline = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    val store = NotesStore(ctx.filesDir)
    val transcriber = Transcriber(ctx.filesDir) { changed() }
    val link = StickLink(ctx, ::onClip) { changed() }

    var apiKey: String = prefs.getString("claude_api_key", "") ?: ""
        private set
    var geminiKey: String = prefs.getString("gemini_api_key", "") ?: ""
        private set
    var provider: String = prefs.getString("ai_provider", Providers.CLAUDE) ?: Providers.CLAUDE
        private set
    var categories: List<String> =
        prefs.getString("categories", null)?.split("\n")?.filter { it.isNotBlank() } ?: defaultCategories
        private set

    // Notion
    var notionToken: String = prefs.getString("notion_token", "") ?: ""
        private set
    var notionDb: String = prefs.getString("notion_db", "") ?: ""
        private set
    @Volatile var notionSchema: NotionSchema? =
        prefs.getString("notion_schema", null)?.let { runCatching { NotionSchema.fromJson(JSONObject(it)) }.getOrNull() }
        private set
    @Volatile var notionStatus: String? = null
        private set
    @Volatile var notionBusy = false
        private set
    private val notionEnabled get() = notionToken.isNotBlank() && notionSchema != null

    /** The key for the selected AI, or "" if none. */
    private val activeKey get() = if (provider == Providers.GEMINI) geminiKey else apiKey

    private var linkStarted = false

    init {
        // A note interrupted mid-transcription (app killed) is picked up again.
        transcriber.use(modelById(prefs.getString("speech_model", null)))
        processQueue()
        scanImports()
    }

    /**
     * 16-bit mono WAV files dropped into Android/data/<app>/files/import
     * (only adb or this app can write there) become notes, as if recorded on
     * the stick. Used for testing transcription with known audio.
     */
    private fun scanImports() {
        try {
            val dir = ctx.getExternalFilesDir("import")
            dir?.listFiles { f -> f.name.endsWith(".wav") }?.sortedBy { it.name }?.forEach { f ->
                val id = System.nanoTime().toString()
                val dest = File(store.audioDir, "$id.wav")
                if (f.renameTo(dest) || (runCatching { f.copyTo(dest) }.isSuccess && f.delete())) {
                    store.add(
                        Note(
                            id = id,
                            createdAt = System.currentTimeMillis(),
                            audioPath = dest.path,
                            title = "Transcribing...",
                            tags = listOf("imported"),
                        ),
                    )
                    changed()
                }
            }
        } catch (_: Exception) {
        }
        processQueue()
        main.postDelayed(::scanImports, 15_000)
    }

    // ------------------------------------------------------------ change events
    fun addListener(l: () -> Unit) = synchronized(listeners) { listeners.add(l) }
    fun removeListener(l: () -> Unit) = synchronized(listeners) { listeners.remove(l) }

    private var notifyPending = false

    /** Coalesces bursts of changes (e.g. clip progress) into at most ~10 UI updates/s. */
    private fun changed() {
        synchronized(this) {
            if (notifyPending) return
            notifyPending = true
        }
        main.postDelayed({
            synchronized(this) { notifyPending = false }
            if (transcriber.ready) processQueue()
            logSummary()
            synchronized(listeners) { listeners.toList() }.forEach { it() }
        }, 100)
    }

    private var lastSummary = ""

    /** One log line per state change (adb logcat -s IdeaStick), for testing with the screen off. */
    private fun logSummary() {
        val t = transcriber
        val stages = synchronized(store) { store.notes.groupingBy { it.stage }.eachCount() }
        val sum = "link=${link.state} batt=${link.battery} pending=${link.pendingOnStick} " +
            "model=${t.model.id} ready=${t.ready} busy=${t.busy} dl=${t.downloadProgress?.let { (it * 100).toInt() }} " +
            "status=${t.status} notes=$stages err=${link.lastError}"
        if (sum == lastSummary) return
        lastSummary = sum
        android.util.Log.i("IdeaStick", sum)
    }

    // ------------------------------------------------------------ actions
    fun startLink() {
        if (linkStarted) return
        linkStarted = true
        link.start()
    }

    fun setApiKey(key: String) {
        apiKey = key.trim()
        prefs.edit().putString("claude_api_key", apiKey).apply()
        changed()
    }

    fun setGeminiKey(key: String) {
        geminiKey = key.trim()
        prefs.edit().putString("gemini_api_key", geminiKey).apply()
        changed()
    }

    fun setProvider(p: String) {
        provider = if (p == Providers.GEMINI) Providers.GEMINI else Providers.CLAUDE
        prefs.edit().putString("ai_provider", provider).apply()
        changed()
    }

    /** Saves the Notion token + database link and reads the database layout. */
    fun connectNotion(token: String, db: String) {
        notionToken = token.trim()
        notionDb = db.trim()
        prefs.edit().putString("notion_token", notionToken).putString("notion_db", notionDb).apply()
        if (notionToken.isBlank() || notionDb.isBlank()) {
            notionSchema = null
            prefs.edit().remove("notion_schema").apply()
            notionStatus = null
            changed()
            return
        }
        refreshNotion(force = true)
    }

    fun disconnectNotion() {
        notionToken = ""
        notionDb = ""
        notionSchema = null
        notionStatus = null
        prefs.edit().remove("notion_token").remove("notion_db").remove("notion_schema").apply()
        changed()
    }

    /** Re-reads the database layout (options, projects) in the background. */
    fun refreshNotion(force: Boolean = false) {
        if (notionBusy || notionToken.isBlank() || notionDb.isBlank()) return
        notionBusy = true
        if (force) notionStatus = "Connecting to Notion..."
        changed()
        Thread {
            try {
                loadNotionSchemaNow()
                notionStatus = null
            } catch (e: Exception) {
                notionStatus = "Notion: ${e.message}"
            } finally {
                notionBusy = false
                changed()
            }
        }.start()
    }

    private fun loadNotionSchemaNow() {
        val s = Notion(notionToken).loadSchema(notionDb)
        notionSchema = s
        prefs.edit().putString("notion_schema", s.toJson().toString()).apply()
    }

    fun setCategories(list: List<String>) {
        categories = list.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { defaultCategories }
        prefs.edit().putString("categories", categories.joinToString("\n")).apply()
        changed()
    }

    fun setSpeechModel(id: String) {
        val m = modelById(id)
        prefs.edit().putString("speech_model", m.id).apply()
        transcriber.use(m)
    }

    fun updateNote(id: String, fields: JSONObject) {
        val n = store.find(id) ?: return
        if (fields.has("done")) n.done = fields.getBoolean("done")
        if (fields.has("category")) n.category = fields.getString("category")
        if (fields.has("priority")) n.priority = fields.getString("priority")
        store.save()
        changed()
    }

    fun deleteNote(id: String) {
        store.find(id)?.let { store.remove(it) }
        changed()
    }

    fun retry(id: String) {
        val n = store.find(id) ?: return
        n.stage = when {
            n.transcript.isEmpty() -> Stage.TRANSCRIBING
            // Already sorted, only the Notion upload failed: don't ask the AI again.
            n.notionValues != null && n.notionUrl == null && notionEnabled -> Stage.SYNCING
            else -> Stage.ORGANIZING
        }
        n.error = null
        store.save()
        changed()
        processQueue()
    }

    // ------------------------------------------------------------ pipeline
    private fun onClip(clip: ReceivedClip): Boolean {
        if (store.hasStickClip(clip.clipId)) return true // already have it (stick resent)
        val samples = Audio.normalize(Audio.decodeAdpcm(clip.adpcm))
        val id = System.nanoTime().toString()
        val file = File(store.audioDir, "$id.wav")
        Audio.writeWav(file, samples, clip.sampleRate)
        store.add(
            Note(
                id = id,
                createdAt = System.currentTimeMillis(),
                recordedAt = clip.recordedAt,
                stickClipId = clip.clipId,
                audioPath = file.path,
                title = "Transcribing...",
            ),
        )
        changed()
        processQueue()
        return true
    }

    @Volatile private var queued = false

    private fun processQueue() {
        synchronized(this) {
            if (queued) return
            queued = true
        }
        pipeline.execute {
            synchronized(this) { queued = false }
            while (true) {
                val next = synchronized(store) {
                    store.notes.lastOrNull {
                        (it.stage == Stage.TRANSCRIBING && transcriber.ready) ||
                            it.stage == Stage.ORGANIZING || it.stage == Stage.SYNCING
                    }
                } ?: break
                process(next)
            }
        }
    }

    private fun process(n: Note) {
        try {
            if (n.stage == Stage.TRANSCRIBING) {
                val text = transcriber.transcribe(File(n.audioPath!!))
                n.transcript = text
                n.stage = Stage.ORGANIZING
                store.save()
                changed()
                if (text.isBlank()) {
                    n.title = "(nothing heard)"
                    n.stage = Stage.READY
                    store.save()
                    changed()
                    link.showOnStick("Hmm|Could not hear anything. Hold the button and speak closer.")
                    return
                }
            }
            if (n.stage == Stage.ORGANIZING) {
                // Keep the Notion layout fresh (new projects, options) without slowing every note.
                val schemaAge = System.currentTimeMillis() - (notionSchema?.fetchedAt ?: 0)
                if (notionToken.isNotBlank() && notionDb.isNotBlank() && (notionSchema == null || schemaAge > 10 * 60_000)) {
                    try {
                        loadNotionSchemaNow()
                    } catch (_: Exception) {
                        // Use the cached layout.
                    }
                }
                val schema = if (notionToken.isNotBlank()) notionSchema else null
                val original = n.transcript
                var o: Organized
                if (activeKey.isEmpty()) {
                    o = if (schema != null) Organizer.offlineForNotion(original, schema) else Organizer.offline(original)
                } else {
                    try {
                        o = Organizer(provider, activeKey, categories, schema).organize(original, n.recordedAt ?: n.createdAt)
                    } catch (e: Exception) {
                        // Keep the transcript; organizing can be retried later.
                        o = Organizer.offline(original)
                        n.error = "Not organized yet: ${e.message}"
                    }
                }
                n.title = o.title
                n.category = o.category
                n.priority = o.priority
                n.tags = o.tags
                n.actionItems = o.actionItems
                n.due = o.due
                n.project = o.project
                if (o.cleanText.isNotEmpty() && o.cleanText != original) {
                    n.transcript = "${o.cleanText}\n\n--- original ---\n$original"
                }
                n.notionValues = o.notionValues?.let { JSONObject(it).toString() }
                n.stage = if (schema != null && o.notionValues != null && n.error == null) Stage.SYNCING else Stage.READY
                store.save()
                changed()
                android.util.Log.i("IdeaStick", "note ${n.id} -> ${o.category}")
                val where = listOfNotNull(o.category, o.project).joinToString(" - ")
                link.showOnStick("$where|${o.title}")
            }
            if (n.stage == Stage.SYNCING) {
                val schema = notionSchema
                if (schema == null || notionToken.isBlank()) {
                    n.stage = Stage.READY
                } else {
                    try {
                        val values = JSONObject(n.notionValues ?: "{}").let { j ->
                            j.keys().asSequence().associateWith { k ->
                                when (val v = j.get(k)) {
                                    JSONObject.NULL -> null
                                    is JSONArray -> (0 until v.length()).map { v.get(it).toString() }
                                    else -> v
                                }
                            }
                        }
                        val parts = n.transcript.split("\n\n--- original ---\n", limit = 2)
                        n.notionUrl = Notion(notionToken).createPage(
                            schema, values, body = parts[0], todos = n.actionItems, original = parts.getOrNull(1),
                        )
                        n.stage = Stage.READY
                        android.util.Log.i("IdeaStick", "note ${n.id} saved to Notion")
                    } catch (e: Exception) {
                        n.stage = Stage.READY
                        n.error = "Not in Notion yet: ${e.message}"
                    }
                }
                store.save()
            }
        } catch (e: Exception) {
            n.stage = Stage.FAILED
            n.error = e.message ?: e.toString()
            store.save()
        }
        changed()
    }

    // ------------------------------------------------------------ state for the UI
    fun stateJson(): String {
        val t = transcriber
        val l = link
        return JSONObject().apply {
            put("link", JSONObject().apply {
                put("state", l.state)
                put("battery", l.battery ?: JSONObject.NULL)
                put("charging", l.charging)
                put("pendingOnStick", l.pendingOnStick)
                put("deviceId", l.deviceId ?: JSONObject.NULL)
                put("lastError", l.lastError ?: JSONObject.NULL)
                put("receivingClipId", l.receivingClipId ?: JSONObject.NULL)
                put("receivingProgress", l.receivingProgress)
            })
            put("transcriber", JSONObject().apply {
                put("modelId", t.model.id)
                put("ready", t.ready)
                put("busy", t.busy)
                put("downloadProgress", t.downloadProgress ?: JSONObject.NULL)
                put("status", t.status ?: JSONObject.NULL)
            })
            put("models", JSONArray().also { arr ->
                speechModels.forEach { m ->
                    arr.put(JSONObject().apply {
                        put("id", m.id)
                        put("label", m.label)
                        put("description", m.description)
                        put("installed", t.isInstalled(m))
                    })
                }
            })
            put("apiKey", apiKey)
            put("geminiKey", geminiKey)
            put("provider", provider)
            val schema = notionSchema
            // With Notion connected, the app's categories are the database's options.
            val cats = schema?.takeIf { notionToken.isNotBlank() }?.categoryProp?.options?.takeIf { it.isNotEmpty() } ?: categories
            put("categories", JSONArray(cats))
            put("notion", JSONObject().apply {
                put("token", notionToken)
                put("db", notionDb)
                put("connected", notionToken.isNotBlank() && schema != null)
                put("busy", notionBusy)
                put("status", notionStatus ?: JSONObject.NULL)
                put("title", schema?.title ?: JSONObject.NULL)
                put("summary", schema?.summary() ?: JSONObject.NULL)
                put("categoryColumn", schema?.categoryProp?.name ?: JSONObject.NULL)
                put("projectColumn", schema?.projectProp?.name ?: JSONObject.NULL)
            })
            put("notes", store.toJson())
        }.toString()
    }
}
