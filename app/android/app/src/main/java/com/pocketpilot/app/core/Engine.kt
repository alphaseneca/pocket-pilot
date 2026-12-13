// Ties everything together: stick -> audio -> transcript -> note filed in the
// second brain (on the phone first, then mirrored to Notion).
//
// Offline-first: transcription always happens on the phone; notes that still need
// the AI wait in the queue until there is internet; every change is kept locally
// and pushed to Notion when possible. Lives for the whole app process (kept alive
// by KeepAliveService). The React Native UI reads its state and calls its actions
// through PocketPilotModule.
package com.pocketpilot.app.core

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class Engine private constructor(private val ctx: Context) {
    companion object {
        @Volatile private var instance: Engine? = null

        /** The engine if it's already running (for the widget, which shouldn't start it). */
        fun peek(): Engine? = instance

        fun get(ctx: Context): Engine =
            instance ?: synchronized(this) {
                instance ?: Engine(ctx.applicationContext).also { instance = it }
            }

        private const val PULL_EVERY_MS = 10 * 60_000L

        /** Network trouble (as opposed to an error from the AI or Notion). */
        fun isOffline(e: Throwable): Boolean {
            var c: Throwable? = e
            while (c != null) {
                if (c is IOException) return true
                c = c.cause
            }
            return false
        }
    }

    private val prefs = Prefs.open(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val pipeline = Executors.newSingleThreadExecutor()
    private val syncer = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    val store = NotesStore(ctx.filesDir)
    val brain = Brain(ctx.filesDir)
    val log = ActivityLog(ctx.filesDir)
    val transcriber = Transcriber(ctx.filesDir) { changed() }
    val link = StickLink(ctx, ::onClip) { changed() }
    val phoneRecorder = PhoneRecorder()

    var apiKey: String = prefs.getString("claude_api_key", "") ?: ""
        private set
    var geminiKey: String = prefs.getString("gemini_api_key", "") ?: ""
        private set
    var provider: String = prefs.getString("ai_provider", Providers.CLAUDE) ?: Providers.CLAUDE
        private set
    var outputLanguage: String = prefs.getString("output_language", OutputLanguage.ENGLISH) ?: OutputLanguage.ENGLISH
        private set
    var instructions = AiInstructions(
        houseRules = prefs.getString("house_rules", "") ?: "",
        custom = prefs.getString("custom_prompt", "") ?: "",
        useCustom = prefs.getBoolean("use_custom_prompt", false),
        version = prefs.getInt("prompt_version", 1),
    )
        private set

    // Notion
    var notionToken: String = prefs.getString("notion_token", "") ?: ""
        private set
    var notionRoot: String = prefs.getString("notion_root", "") ?: ""
        private set
    @Volatile var brainMap: BrainMap? =
        prefs.getString("brain_map", null)?.let { runCatching { BrainMap.fromJson(JSONObject(it)) }.getOrNull() }
        private set
    @Volatile var notionStatus: String? = null
        private set
    @Volatile var notionBusy = false
        private set
    @Volatile var syncing = false
        private set
    @Volatile private var lastPull = 0L
    @Volatile var lastSync: Long = prefs.getLong("last_sync", 0)
        private set
    private val notionEnabled get() = notionToken.isNotBlank() && brainMap != null

    @Volatile var online = false
        private set

    /** Re-run results waiting for the user to apply or discard (note id -> run). */
    private val reruns = mutableMapOf<String, OrganizeRun>()

    /** The key for the selected AI, or "" if none. */
    private val activeKey get() = if (provider == Providers.GEMINI) geminiKey else apiKey

    private var linkStarted = false

    init {
        transcriber.use(modelById(prefs.getString("speech_model", null)))
        watchNetwork()
        // Notes where nothing was said (kept by older versions) are removed.
        synchronized(store) { store.notes.filter { it.stage == Stage.READY && saidNothing(it.transcript) } }.forEach { deleteNote(it.id) }
        processQueue()
        scanImports()
        main.postDelayed(::periodicSync, 5_000)
    }

    private fun watchNetwork() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        // If the network can't be watched, assume online and let failed calls decide.
        try { watchNetwork(cm) } catch (e: SecurityException) { android.util.Log.w("PocketPilot", "network watch: ${e.message}") }
    }

    private fun watchNetwork(cm: ConnectivityManager) {
        online = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = true
                changed()
                processQueue()
                requestSync()
            }

            override fun onLost(network: Network) {
                online = false
                changed()
            }
        })
    }

    private fun periodicSync() {
        requestSync()
        main.postDelayed(::periodicSync, PULL_EVERY_MS)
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
                    store.add(Note(id = id, createdAt = System.currentTimeMillis(), audioPath = dest.path, title = "Transcribing..."))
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

    /** One log line per state change (adb logcat -s PocketPilot), for testing with the screen off. */
    private fun logSummary() {
        val t = transcriber
        val stages = synchronized(store) { store.notes.groupingBy { it.stage }.eachCount() }
        val sum = "link=${link.state} batt=${link.battery} pending=${link.pendingOnStick} online=$online " +
            "model=${t.model.id} ready=${t.ready} busy=${t.busy} dl=${t.downloadProgress?.let { (it * 100).toInt() }} " +
            "status=${t.status} notes=$stages unsynced=${unsyncedCount()} notion=$notionStatus err=${link.lastError}"
        if (sum == lastSummary) return
        lastSummary = sum
        android.util.Log.i("PocketPilot", sum)
    }

    // ------------------------------------------------------------ settings
    fun startLink() {
        if (linkStarted) return
        linkStarted = true
        link.start()
    }

    fun setApiKey(key: String) {
        apiKey = key.trim()
        prefs.edit().putString("claude_api_key", apiKey).apply()
        queueUnsorted()
        changed()
        processQueue()
    }

    fun setGeminiKey(key: String) {
        geminiKey = key.trim()
        prefs.edit().putString("gemini_api_key", geminiKey).apply()
        queueUnsorted()
        changed()
        processQueue()
    }

    /** Notes recorded while there was no AI key get sorted once there is one. */
    private fun queueUnsorted() {
        if (activeKey.isEmpty()) return
        synchronized(store) {
            store.notes.filter { it.stage == Stage.READY && it.kind == null && it.placeId == null && !it.archived && it.transcript.isNotBlank() }
                .forEach { it.stage = Stage.ORGANIZING; it.error = null }
        }
        store.save()
    }

    fun setProvider(p: String) {
        provider = if (p == Providers.GEMINI) Providers.GEMINI else Providers.CLAUDE
        prefs.edit().putString("ai_provider", provider).apply()
        changed()
    }

    fun setOutputLanguage(l: String) {
        outputLanguage = if (l in setOf(OutputLanguage.ENGLISH, OutputLanguage.NEPALI, OutputLanguage.SAME)) l else OutputLanguage.ENGLISH
        prefs.edit().putString("output_language", outputLanguage).apply()
        changed()
    }

    fun setInstructions(houseRules: String, custom: String, useCustom: Boolean) {
        instructions = AiInstructions(houseRules.trim(), custom.trim(), useCustom, instructions.version + 1)
        prefs.edit()
            .putString("house_rules", instructions.houseRules)
            .putString("custom_prompt", instructions.custom)
            .putBoolean("use_custom_prompt", instructions.useCustom)
            .putInt("prompt_version", instructions.version)
            .apply()
        changed()
    }

    fun resetInstructions() = setInstructions("", "", false)

    fun setSpeechModel(id: String) {
        val m = modelById(id)
        prefs.edit().putString("speech_model", m.id).apply()
        transcriber.use(m)
    }

    // ------------------------------------------------------------ Notion
    /** Saves the token (+ optional page for missing databases), then finds the second brain's databases. */
    fun connectNotion(token: String, root: String) {
        if (notionBusy) return
        val t = token.trim()
        val r = root.trim()
        if (t.isBlank()) {
            notionStatus = "Paste your Notion personal access token."
            changed()
            return
        }
        notionToken = t
        notionRoot = r
        prefs.edit().putString("notion_token", t).putString("notion_root", r).apply()
        notionBusy = true
        notionStatus = "Looking for your second brain in Notion..."
        changed()
        Thread {
            try {
                val map = SecondBrain.connect(Notion(t), r) { line -> log.add(Step.SETUP, null, true, line) }
                val previousRoot = prefs.getString("brain_root_id", null)
                if (previousRoot != null && !Brain.sameId(previousRoot, map.identity)) forgetNotionIds()
                brainMap = map
                prefs.edit().putString("brain_map", map.toJson().toString()).putString("brain_root_id", map.identity).apply()
                // Every note not yet in Notion goes up on the next sync.
                synchronized(store) { store.notes.filter { it.notionPageId == null && it.stage == Stage.READY }.forEach { it.touch() } }
                store.save()
                notionStatus = null
                log.add(Step.SETUP, null, true, "Second brain ready: " + map.report.joinToString("; "))
                android.util.Log.i("PocketPilot", "Notion: " + map.report.joinToString("; "))
                lastPull = 0
                requestSync()
            } catch (e: Exception) {
                notionStatus = "Notion: ${e.message}"
                log.add(Step.SETUP, null, false, "Setup failed: ${e.message}")
            } finally {
                notionBusy = false
                changed()
            }
        }.start()
    }

    /** Different databases: the old page ids mean nothing there, so everything is uploaded again. */
    private fun forgetNotionIds() {
        synchronized(brain) {
            brain.items.forEach { it.notionId = null; it.dirty = true }
            brain.tasks.forEach { it.notionId = null; it.dirty = true }
            brain.trash.clear()
            brain.save()
        }
        synchronized(store) {
            store.notes.forEach { it.notionPageId = null; it.notionUrl = null; it.touch() }
            store.save()
        }
    }

    fun disconnectNotion() {
        notionToken = ""
        brainMap = null
        notionStatus = null
        // The root id is kept, so reconnecting to the same page doesn't duplicate anything.
        prefs.edit().remove("notion_token").remove("brain_map").apply()
        changed()
    }

    @Volatile private var syncQueued = false

    /** Pushes local changes to Notion and pulls edits to Areas/Goals/Projects/Resources. */
    fun requestSync(forcePull: Boolean = false) {
        if (forcePull) lastPull = 0
        if (!notionEnabled || !online) return
        synchronized(this) {
            if (syncQueued) return
            syncQueued = true
        }
        syncer.execute {
            synchronized(this) { syncQueued = false }
            syncNow()
        }
    }

    private fun syncNow() {
        val map = brainMap ?: return
        var sb = SecondBrain(Notion(notionToken), map)
        syncing = true
        changed()
        var pushed = 0
        val errors = mutableListOf<String>()
        fun attempt(what: String, noteId: String? = null, block: () -> Unit): Boolean = try {
            block()
            pushed++
            true
        } catch (e: Exception) {
            errors += "$what: ${e.message}"
            log.add(Step.SYNC, noteId, false, "$what: ${e.message}")
            if (isOffline(e)) throw e
            false
        }
        try {
            // Right after connecting: read what's in Notion first, so places made on the phone
            // are matched by name instead of being created twice.
            if (lastPull == 0L || System.currentTimeMillis() - lastPull > PULL_EVERY_MS) {
                // Columns or options renamed in Notion: use the new names from now on.
                attempt("Read the layout of your Notion databases") {
                    val fresh = SecondBrain.refresh(Notion(notionToken), map)
                    if (fresh.toJson().toString() != map.toJson().toString()) {
                        brainMap = fresh
                        prefs.edit().putString("brain_map", fresh.toJson().toString()).apply()
                        log.add(Step.SETUP, null, true, "Notion layout changed; using the new column and option names")
                    }
                    sb = SecondBrain(Notion(notionToken), fresh)
                }
                if (attempt("Read projects and areas from Notion") { sb.pullItems(brain) }) lastPull = System.currentTimeMillis()
            }
            // Places first (notes and tasks link to them).
            for (kind in Kind.ALL) {
                synchronized(brain) { brain.items.filter { it.kind == kind && it.dirty } }.forEach { item ->
                    attempt("${item.label}") { sb.pushItem(item, brain) }
                }
            }
            val notes = synchronized(store) { store.notes.filter { it.dirty && it.stage == Stage.READY }.sortedBy { it.createdAt } }
            for (n in notes) {
                val rev = n.rev
                attempt("Note \"${n.title}\"", n.id) {
                    val url = sb.pushNote(n, brain) { id -> store.find(id)?.notionPageId }
                    if (url != null) n.notionUrl = url
                    if (n.rev == rev) n.dirty = false
                    store.save()
                    log.add(Step.SYNC, n.id, true, "In Notion: ${placeName(n)}")
                }
            }
            synchronized(brain) { brain.tasks.filter { it.dirty } }.forEach { t ->
                val note = t.noteId?.let { store.find(it) }
                if (note != null && note.notionPageId == null) return@forEach // its note goes first
                attempt("Task \"${t.title}\"", t.noteId) { sb.pushTask(t, brain, note?.notionPageId) }
            }
            synchronized(brain) { brain.trash.toList() }.forEach { id ->
                attempt("Move to Notion trash") {
                    sb.trash(id)
                    synchronized(brain) { brain.trash.remove(id); brain.save() }
                }
            }

            notionStatus = errors.firstOrNull()?.let { "Notion: $it" }
            lastSync = System.currentTimeMillis()
            prefs.edit().putLong("last_sync", lastSync).apply()
        } catch (e: Exception) {
            notionStatus = if (isOffline(e)) "Offline: changes will go to Notion when you're back online." else "Notion: ${e.message}"
        } finally {
            syncing = false
            changed()
        }
    }

    private fun unsyncedCount(): Int {
        if (brainMap == null) return 0
        return synchronized(store) { store.notes.count { it.dirty && it.stage == Stage.READY } } + brain.dirtyCount()
    }

    // ------------------------------------------------------------ the second brain
    /** Creates or edits an Area/Goal/Project/Resource from the UI. */
    fun saveItem(j: JSONObject): String {
        fun s(k: String) = if (j.has(k) && !j.isNull(k)) j.getString(k) else null
        val name = s("name")?.trim().orEmpty()
        require(name.isNotEmpty()) { "Name is empty" }
        val it = brain.upsert(
            s("id"), s("kind") ?: Kind.PROJECT, name, s("status"), s("areaId"), s("goalId"), s("description"), s("deadline"),
        )
        changed()
        requestSync()
        return it.id
    }

    fun setTaskStatus(id: String, status: String) {
        brain.setTaskStatus(id, status)
        changed()
        requestSync()
    }

    /** Files a note in a Project/Area/Resource (or back to the Inbox when [placeId] is null). */
    fun moveNote(noteId: String, placeId: String?) {
        val n = store.find(noteId) ?: return
        val place = brain.item(placeId)?.takeIf { it.kind != Kind.GOAL }
        val from = placeName(n)
        n.placeId = place?.id
        n.placedBy = "you"
        n.reason = null
        if (place != null) n.suggestedPlace = null
        if (n.kind == null) n.kind = "Idea"
        n.touch()
        store.save()
        log.add(Step.MOVE, n.id, true, "Moved from $from to ${placeName(n)}")
        changed()
        requestSync()
    }

    /** Files an Inbox note where the AI suggested. */
    fun acceptSuggestion(noteId: String) {
        val n = store.find(noteId) ?: return
        val place = brain.placeByLabel(n.suggestedPlace) ?: return
        moveNote(noteId, place.id)
    }

    /** Creates the project the AI suggested and files the note in it. */
    fun createSuggestedProject(noteId: String) {
        val n = store.find(noteId) ?: return
        val name = n.suggestedProject ?: return
        val p = brain.upsert(null, Kind.PROJECT, name)
        n.suggestedProject = null
        moveNote(noteId, p.id)
    }

    fun archiveNote(noteId: String, archived: Boolean) {
        val n = store.find(noteId) ?: return
        n.archived = archived
        n.touch()
        store.save()
        log.add(Step.MOVE, n.id, true, if (archived) "Archived" else "Restored from archive")
        changed()
        requestSync()
    }

    fun renameNote(noteId: String, title: String) {
        val n = store.find(noteId) ?: return
        if (title.isBlank()) return
        n.title = title.trim()
        n.touch()
        store.save()
        changed()
        requestSync()
    }

    fun deleteNote(id: String) {
        val n = store.find(id) ?: return
        synchronized(brain) {
            n.notionPageId?.let { brain.trash += it }
            brain.removeTasksOf(id)
        }
        store.remove(n)
        log.add(Step.MOVE, id, true, "Deleted \"${n.title}\"")
        changed()
        requestSync()
    }

    fun retry(id: String) {
        val n = store.find(id) ?: return
        n.stage = if (n.transcript.isEmpty()) Stage.TRANSCRIBING else Stage.ORGANIZING
        n.error = null
        store.save()
        changed()
        processQueue()
    }

    // ------------------------------------------------------------ log + prompt tuning
    fun logList(noteId: String?): String = log.list(300, noteId).toString()

    fun logEntry(id: String): String = log.get(id)?.toString() ?: "{}"

    /**
     * Organizes a note again with the current instructions without changing it.
     * Blocking: call off the main thread. Returns the old and new filing side by side.
     */
    fun rerun(noteId: String): String {
        val n = store.find(noteId) ?: throw Exception("Note not found")
        if (activeKey.isEmpty()) throw Exception("Add an AI key in Settings first")
        if (n.transcript.isBlank()) throw Exception("This note has no text yet")
        val run = organizer().organize(n.transcript, n.recordedAt ?: n.createdAt, catalogFor(n))
        synchronized(reruns) { reruns[noteId] = run }
        log.add(Step.ORGANIZE, n.id, true, "Re-run with instructions v${instructions.version} (not applied yet)", runDetail(run))
        val o = run.organized
        return JSONObject()
            .put("old", JSONObject()
                .put("title", n.title).put("kind", n.kind ?: JSONObject.NULL).put("place", placeName(n))
                .put("reason", n.reason ?: JSONObject.NULL)
                .put("tasks", JSONArray(brain.tasksOf(n.id).map { "${it.title} (${it.status})" })))
            .put("new", JSONObject()
                .put("title", o.title).put("kind", o.kind)
                .put("place", o.placeLabel ?: (o.suggestedPlace?.let { "Inbox (suggests $it)" } ?: "Inbox"))
                .put("reason", o.reason)
                .put("tasks", JSONArray(o.tasks.map { "${it.title} (${it.status})" })))
            .toString()
    }

    fun applyRerun(noteId: String) {
        val run = synchronized(reruns) { reruns.remove(noteId) } ?: return
        val n = store.find(noteId) ?: return
        // The page's text changes too, so the old Notion page is replaced.
        n.notionPageId?.let { synchronized(brain) { brain.trash += it; brain.save() } }
        n.notionPageId = null
        n.notionUrl = null
        applyOrganized(n, run)
        log.add(Step.FILE, n.id, true, "Re-run applied: ${placeName(n)}")
        changed()
        requestSync()
    }

    fun discardRerun(noteId: String) {
        synchronized(reruns) { reruns.remove(noteId) }
    }

    /** Saves the activity log to Downloads; returns where it went. */
    fun exportLog(): String {
        val name = "pocket-pilot-log-${System.currentTimeMillis() / 1000}.jsonl"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Could not create the file")
            ctx.contentResolver.openOutputStream(uri)?.use { out -> log.file.inputStream().use { it.copyTo(out) } }
            return "Downloads/$name"
        }
        val dest = File(ctx.getExternalFilesDir(null), name)
        log.file.copyTo(dest, overwrite = true)
        return dest.path
    }

    // ------------------------------------------------------------ phone microphone
    /** Starts recording with the phone's mic; null if it started, else why not. [onLimit] runs at the length limit. */
    fun startPhoneRecording(onLimit: () -> Unit): String? {
        if (phoneRecorder.recording) return null
        if (!phoneRecorder.start(onLimit)) return "The microphone isn't available"
        buzz(1)
        phoneChanged()
        return null
    }

    /** Stops; the recording becomes a note unless [discard] or it's under half a second. */
    fun stopPhoneRecording(discard: Boolean = false) {
        val startedAt = phoneRecorder.startedAt
        val pcm = phoneRecorder.stop() ?: return
        buzz(if (discard) 1 else 2)
        phoneChanged()
        if (discard || pcm.size < PhoneRecorder.RATE / 2) return
        if (!Audio.hasSpeech(pcm, PhoneRecorder.RATE, 400.0)) {
            log.add(Step.TRANSCRIBE, null, true, "Phone recording had no speech; not kept")
            return
        }
        val id = System.nanoTime().toString()
        val file = File(store.audioDir, "$id.wav")
        Audio.writeWav(file, Audio.normalize(pcm), PhoneRecorder.RATE)
        store.add(Note(id = id, createdAt = System.currentTimeMillis(), recordedAt = startedAt, audioPath = file.path, title = "Transcribing..."))
        changed()
        processQueue()
    }

    private fun phoneChanged() {
        changed()
        main.post { runCatching { com.pocketpilot.app.RecordWidget.refresh(ctx) } }
    }

    private fun buzz(times: Int) {
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= 31) {
                ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION") ctx.getSystemService(android.os.Vibrator::class.java)
            }
            val pattern = if (times == 1) longArrayOf(0, 40) else longArrayOf(0, 40, 90, 40)
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1))
        }
    }

    // ------------------------------------------------------------ pipeline
    private fun onClip(clip: ReceivedClip): Boolean {
        if (store.hasStickClip(clip.clipId)) return true // already have it (stick resent)
        val pcm = Audio.decodeAdpcm(clip.adpcm)
        if (!Audio.hasSpeech(pcm, clip.sampleRate, 60.0)) {
            log.add(Step.TRANSCRIBE, null, true, "Stick recording had no speech; not kept")
            link.showOnStick("Hmm|Nothing heard")
            return true // the stick can delete it
        }
        val samples = Audio.normalize(pcm)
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
            val tried = mutableSetOf<String>()
            while (true) {
                val next = synchronized(store) {
                    store.notes.lastOrNull {
                        it.id !in tried && (
                            (it.stage == Stage.TRANSCRIBING && transcriber.ready) ||
                                (it.stage == Stage.ORGANIZING && online && activeKey.isNotEmpty())
                            )
                    }
                } ?: break
                tried += next.id
                process(next)
            }
        }
    }

    private fun organizer() = Organizer(provider, activeKey, instructions, outputLanguage)

    /** What the AI sees: the brain plus the 40 newest other notes to link to. */
    private fun catalogFor(n: Note): Catalog {
        val recent = synchronized(store) {
            store.notes.filter { it.id != n.id && it.stage == Stage.READY && it.kind != null && !it.archived }.take(40)
        }.map { it.id to "${it.title} [${placeName(it)}]" }
        return Catalog.of(brain, recent)
    }

    fun placeName(n: Note): String = brain.item(n.placeId)?.label ?: "Inbox"

    private fun runDetail(run: OrganizeRun) = JSONObject()
        .put("promptVersion", instructions.version)
        .put("model", run.model)
        .put("ms", run.ms)
        .put("system", run.system)
        .put("user", run.user)
        .put("raw", run.raw)
        .put("place", run.organized.placeLabel ?: "Inbox")
        .put("confident", run.organized.confident)
        .put("reason", run.organized.reason)

    private fun process(n: Note) {
        try {
            if (n.stage == Stage.TRANSCRIBING) {
                val started = System.currentTimeMillis()
                val text = transcriber.transcribe(File(n.audioPath!!))
                n.transcript = text
                log.add(
                    Step.TRANSCRIBE, n.id, text.isNotBlank(),
                    if (text.isBlank()) "Nothing heard" else "${text.length} characters with ${transcriber.model.label}",
                    JSONObject().put("model", transcriber.model.id).put("ms", System.currentTimeMillis() - started).put("text", text),
                )
                if (saidNothing(text)) {
                    // Nothing said: don't keep an empty note around.
                    store.remove(n)
                    log.add(Step.TRANSCRIBE, n.id, true, "Nothing said; note deleted")
                    changed()
                    link.showOnStick("Hmm|Nothing heard")
                    return
                }
                n.title = Note.quickTitle(text)
                n.body = ""
                if (activeKey.isEmpty()) {
                    // No AI: the note waits in the Inbox, to be filed by hand.
                    n.stage = Stage.READY
                    n.touch()
                    store.save()
                    changed()
                    link.showOnStick("Inbox|${n.title}")
                    requestSync()
                    return
                }
                n.stage = Stage.ORGANIZING
                store.save()
                changed()
                if (!online) {
                    link.showOnStick("Saved|Offline. It will be sorted when you're online.")
                    return
                }
            }
            if (n.stage == Stage.ORGANIZING) {
                if (!online || activeKey.isEmpty()) return
                try {
                    val run = organizer().organize(n.transcript, n.recordedAt ?: n.createdAt, catalogFor(n))
                    log.add(Step.ORGANIZE, n.id, true, "AI: ${run.organized.placeLabel ?: "Inbox"}", runDetail(run))
                    applyOrganized(n, run)
                    link.showOnStick("${brain.item(n.placeId)?.name ?: "Inbox"}|${n.title}")
                    requestSync()
                } catch (e: Exception) {
                    if (isOffline(e)) {
                        // Stays queued; picked up again when the network comes back.
                        log.add(Step.ORGANIZE, n.id, false, "Offline, will retry: ${e.message}")
                    } else {
                        n.stage = Stage.READY
                        n.error = "Not sorted yet: ${e.message}"
                        n.touch()
                        log.add(Step.ORGANIZE, n.id, false, "AI error: ${e.message}")
                        requestSync()
                    }
                    store.save()
                }
            }
        } catch (e: Exception) {
            n.stage = Stage.FAILED
            n.error = e.message ?: e.toString()
            log.add(Step.TRANSCRIBE, n.id, false, "Failed: ${n.error}")
            store.save()
        }
        changed()
    }

    /** Puts the AI's answer into the note and creates its tasks. */
    private fun applyOrganized(n: Note, run: OrganizeRun) {
        val o = run.organized
        val place = brain.placeByLabel(o.placeLabel)
        n.title = o.title
        n.kind = o.kind
        n.summary = o.summary
        n.keyPoints = o.keyPoints
        n.body = o.body
        n.translation = o.translation
        n.language = o.language
        n.placeId = place?.id
        n.placedBy = if (place != null) "ai" else null
        n.reason = o.reason
        n.suggestedPlace = if (place == null) o.suggestedPlace else null
        n.suggestedProject = o.suggestedProject
        n.relatedIds = o.relatedIds
        n.promptVersion = instructions.version
        n.error = null
        n.stage = Stage.READY
        synchronized(brain) {
            brain.removeTasksOf(n.id)
            for (t in o.tasks) {
                val tp = brain.placeByLabel(t.placeLabel) ?: place
                brain.addTask(
                    Task(
                        brain.newId("t"), t.title, t.status, t.due, t.waitingOn,
                        projectId = tp?.takeIf { it.kind == Kind.PROJECT }?.id,
                        areaId = (tp?.takeIf { it.kind == Kind.AREA } ?: brain.item(tp?.areaId))?.id,
                        noteId = n.id,
                    ),
                )
            }
        }
        n.touch()
        store.save()
        log.add(
            Step.FILE, n.id, true,
            buildString {
                append(place?.label ?: "Inbox")
                if (place == null && o.suggestedPlace != null) append(" (suggests ${o.suggestedPlace})")
                if (o.tasks.isNotEmpty()) append(", ${o.tasks.size} task(s)")
            },
        )
        changed()
    }

    // ------------------------------------------------------------ state for the UI
    fun stateJson(): String {
        val t = transcriber
        val l = link
        return JSONObject().apply {
            put("phone", JSONObject().apply {
                put("recording", phoneRecorder.recording)
                put("startedAt", phoneRecorder.startedAt)
            })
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
                        put("language", m.language)
                        put("installed", t.isInstalled(m))
                    })
                }
            })
            put("apiKey", apiKey)
            put("geminiKey", geminiKey)
            put("provider", provider)
            put("outputLanguage", outputLanguage)
            put("online", online)
            put("instructions", JSONObject()
                .put("houseRules", instructions.houseRules)
                .put("custom", instructions.custom)
                .put("useCustom", instructions.useCustom)
                .put("version", instructions.version)
                .put("builtIn", Organizer.DEFAULT_INSTRUCTIONS))
            val map = brainMap
            put("notion", JSONObject().apply {
                put("token", notionToken)
                put("root", notionRoot)
                put("connected", notionEnabled)
                put("busy", notionBusy)
                put("syncing", syncing)
                put("status", notionStatus ?: JSONObject.NULL)
                put("report", JSONArray(map?.report ?: emptyList<String>()))
                put("lastSync", if (lastSync > 0) lastSync else JSONObject.NULL)
                put("unsynced", unsyncedCount())
            })
            put("brain", brain.toJson())
            put("notes", store.toJson())
        }.toString()
    }
}
