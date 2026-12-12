// Turns a raw transcript into a note filed in the second brain, using Claude or Gemini.
//
// Method: PARA (Tiago Forte) decides where a note lives - a Project it moves
// forward, else the Area of responsibility it belongs to, else a Resource
// (topic of interest), else the Inbox. GTD decides what is actionable (next
// action / waiting for / someday). Notes state their point in the title
// (Zettelkasten / evergreen) and get distilled (progressive summarization).
// The AI may only choose places, notes and statuses that already exist.
// Only the transcript text is sent (never audio).
package com.pocketpilot.app.core

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale

object Providers {
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
    const val CLAUDE_MODEL = "claude-opus-5-5"
    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
}

/** What the AI knows about the user's second brain when filing a note. */
class Catalog(
    val areas: List<Item>,
    val goals: List<Item>,
    val projects: List<Item>,
    val resources: List<Item>,
    /** Recent notes it may link to: note id -> one-line description. */
    val recent: List<Pair<String, String>> = emptyList(),
) {
    val places: List<Item> get() = projects + areas + resources

    fun place(label: String?): Item? = label?.let { l -> places.firstOrNull { it.label.equals(l, ignoreCase = true) } }

    companion object {
        fun of(brain: Brain, recent: List<Pair<String, String>> = emptyList()) = Catalog(
            brain.active(Kind.AREA), brain.active(Kind.GOAL), brain.active(Kind.PROJECT), brain.active(Kind.RESOURCE), recent,
        )
    }
}

/** The user's own instructions for the AI. */
class AiInstructions(
    /** Extra rules added to the built-in instructions. */
    val houseRules: String = "",
    /** Replaces the built-in instructions when [useCustom] is on. */
    val custom: String = "",
    val useCustom: Boolean = false,
    /** Goes up by one every time the user saves; recorded in the log. */
    val version: Int = 1,
)

class PlannedTask(
    val title: String,
    val status: String,
    val due: String?,
    val waitingOn: String?,
    /** "Project: X" or "Area: Y"; null = same place as the note. */
    val placeLabel: String?,
)

class Organized(
    val language: String,
    val title: String,
    val kind: String,
    val summary: String,
    val keyPoints: List<String>,
    val body: String,
    val translation: String?,
    /** Where the note is filed, or null for the Inbox. */
    val placeLabel: String?,
    val confident: Boolean,
    val reason: String,
    /** When not confident: where the AI would put it. */
    val suggestedPlace: String?,
    val tasks: List<PlannedTask>,
    val relatedIds: List<String>,
    val suggestedProject: String?,
)

/** An AI answer plus everything needed to log it. */
class OrganizeRun(
    val organized: Organized,
    val system: String,
    val user: String,
    val raw: String,
    val model: String,
    val ms: Long,
)

object OutputLanguage {
    const val ENGLISH = "en"
    const val NEPALI = "ne"
    const val SAME = "same"
}

class Organizer(
    private val provider: String,
    private val apiKey: String,
    private val instructions: AiInstructions = AiInstructions(),
    private val outputLanguage: String = OutputLanguage.ENGLISH,
) {
    companion object {
        const val INBOX = "Inbox"

        val DEFAULT_INSTRUCTIONS = """
            You file quick voice notes into the user's second brain. The user dictated the note into a pocket recorder;
            the text comes from speech recognition and may contain mistakes, so fix obvious ones from context.

            The note may be in English, Nepali (Devanagari), Romanized Nepali, or a mix of Nepali and English. Nepali
            speech recognition also writes English words in Devanagari (e.g. "मिटिङ" = meeting, "डेडलाइन" = deadline);
            understand them as the English words they are.

            How to file (PARA, organized by actionability):
            - Project: a short-term effort with a goal and an end. If the note moves one of the user's projects forward, file it there.
            - Area: an ongoing responsibility with a standard to keep (health, finances, a team, a client). Use when it belongs to
              an area but no project.
            - Resource: a topic of interest kept for later reference. Use for useful information not tied to a project or area.
            - Inbox: when it doesn't clearly fit any of the user's places.
            Prefer the most actionable place: project, then area, then resource. Only use places from the list. A note can mention
            several things but is filed in one place. Set "confident" to false whenever you are guessing; the note then waits in
            the Inbox for the user to confirm your suggestion.

            Tasks (GTD): pull out every concrete action the user needs to take.
            - next_action: something the user can do.
            - waiting_for: someone else owes the user something (name them in waiting_on).
            - someday: "maybe", "one day", "would be nice to".
            Write each task as a short verb-first action. Resolve dates like "Friday" or "tomorrow" to YYYY-MM-DD.
            Don't invent tasks the note doesn't contain.

            The note itself:
            - title: a short phrase that states the point of the note (e.g. "Short demos sell better than slides"),
              not a label like "Idea about sales".
            - kind: Idea, Action (mostly things to do), Reference (facts, info), Journal (thoughts, feelings),
              Meeting (what was said with others) or Question (something to find out).
            - summary: one or two sentences, the essence (progressive summarization).
            - key_points: the few points worth seeing at a glance.
            - body: the whole note rewritten clearly in the language it was spoken in, keeping every idea and the speaker's
              voice; mark the most important phrases with **bold**.
            - related: notes from the list that this note clearly builds on or connects to (0-3).
            - suggested_new_project: if the note clearly starts a new project that isn't in the list, its name; else null.
              Never file into it yourself.
        """.trimIndent()

        private fun str(desc: String) = mapOf("type" to "string", "description" to desc)
        private fun nullableStr(desc: String) =
            mapOf("anyOf" to listOf(mapOf("type" to "string"), mapOf("type" to "null")), "description" to desc)

        /** Name + details of each item, for the prompt. */
        private fun describe(it: Item, cat: Catalog): String = buildString {
            append("- ").append(it.label)
            val extra = mutableListOf<String>()
            if (it.description.isNotBlank()) extra += if (it.kind == Kind.PROJECT) "outcome: ${it.description}" else it.description
            it.deadline?.let { d -> extra += if (it.kind == Kind.GOAL) "target $d" else "deadline $d" }
            cat.areas.firstOrNull { a -> a.id == it.areaId }?.let { a -> extra += "in area ${a.name}" }
            cat.goals.firstOrNull { g -> g.id == it.goalId }?.let { g -> extra += "for goal ${g.name}" }
            if (extra.isNotEmpty()) append(" (").append(extra.joinToString("; ")).append(')')
        }
    }

    private fun languageRule(): String = when (outputLanguage) {
        OutputLanguage.NEPALI ->
            "Write title, summary, key_points and tasks in Nepali (Devanagari). Keep body in the spoken language. " +
                "If the note was not spoken in English, put an English translation of body in translation_en, else null."
        OutputLanguage.SAME ->
            "Write title, summary, key_points and tasks in the language the note was spoken in (Nepali in Devanagari). " +
                "Keep body in the spoken language. If the note was not spoken in English, put an English translation of body " +
                "in translation_en, else null."
        else ->
            "Write title, summary, key_points and tasks in English, even when the note was spoken in Nepali. " +
                "Keep body in the spoken language. If the note was not spoken in English, put an English translation of body " +
                "in translation_en, else null."
    }

    fun systemPrompt(cat: Catalog): String = buildString {
        append(if (instructions.useCustom && instructions.custom.isNotBlank()) instructions.custom.trim() else DEFAULT_INSTRUCTIONS)
        if (instructions.houseRules.isNotBlank()) {
            append("\n\nThe user's own rules (follow them):\n").append(instructions.houseRules.trim())
        }
        append("\n\nLanguage: ").append(languageRule())
        append("\n\nThe user's second brain:\n")
        if (cat.places.isEmpty()) append("(no projects, areas or resources yet: file into the Inbox)\n")
        cat.projects.forEach { append(describe(it, cat)).append('\n') }
        cat.areas.forEach { append(describe(it, cat)).append('\n') }
        cat.resources.forEach { append(describe(it, cat)).append('\n') }
        if (cat.goals.isNotEmpty()) {
            append("Goals (for context; notes are never filed under a goal):\n")
            cat.goals.forEach { append(describe(it, cat)).append('\n') }
        }
        if (cat.recent.isNotEmpty()) {
            append("\nRecent notes (for related):\n")
            cat.recent.forEach { (id, line) -> append("- ").append(id).append(": ").append(line).append('\n') }
        }
    }

    /** JSON schema for the answer; places, notes and statuses are limited to what exists. */
    fun buildSchema(cat: Catalog): Map<String, Any> {
        val places = cat.places.map { it.label } + INBOX
        val taskPlaces = (cat.projects + cat.areas).map { it.label }
        val task = LinkedHashMap<String, Any>()
        task["title"] = str("Short, verb-first action.")
        task["status"] = mapOf("type" to "string", "enum" to listOf("next_action", "waiting_for", "someday"))
        task["due"] = nullableStr("YYYY-MM-DD if a date was said, else null.")
        task["waiting_on"] = nullableStr("Who the user is waiting for (waiting_for only), else null.")
        task["place"] = if (taskPlaces.isEmpty()) nullableStr("Always null.") else mapOf(
            "anyOf" to listOf(mapOf("type" to "string", "enum" to taskPlaces), mapOf("type" to "null")),
            "description" to "The project or area this task is for, or null if the same as the note.",
        )
        val props = LinkedHashMap<String, Any>()
        props["language"] = mapOf("type" to "string", "enum" to listOf("en", "ne", "mixed"), "description" to "Language the note was spoken in.")
        props["title"] = str("A short phrase stating the point of the note.")
        props["kind"] = mapOf("type" to "string", "enum" to NoteKind.ALL)
        props["summary"] = str("One or two sentences.")
        props["key_points"] = mapOf("type" to "array", "items" to mapOf("type" to "string"))
        props["body"] = str("The note rewritten clearly in the spoken language, key phrases in **bold**.")
        props["translation_en"] = nullableStr("English translation of body if the note was not spoken in English, else null.")
        props["place"] = mapOf("type" to "string", "enum" to places, "description" to "Where the note is filed.")
        props["confident"] = mapOf("type" to "boolean", "description" to "false if you are guessing the place.")
        props["reason"] = str("One short sentence: why this place.")
        props["tasks"] = mapOf(
            "type" to "array",
            "items" to mapOf("type" to "object", "additionalProperties" to false, "required" to task.keys.toList(), "properties" to task),
        )
        props["related"] = if (cat.recent.isEmpty()) {
            mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "Always empty.")
        } else {
            mapOf("type" to "array", "items" to mapOf("type" to "string", "enum" to cat.recent.map { it.first }))
        }
        props["suggested_new_project"] = nullableStr("Name of a new project this note clearly starts, else null.")
        return mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to props.keys.toList(),
            "properties" to props,
        )
    }

    /** Blocking network call: run off the main thread. */
    fun organize(transcript: String, spokenAt: Long, cat: Catalog): OrganizeRun {
        val now = Date(spokenAt)
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(now)
        val weekday = SimpleDateFormat("EEEE", Locale.US).format(now)
        val user = "Spoken on $iso ($weekday).\n\nTranscript:\n$transcript"
        val system = systemPrompt(cat)
        val schema = buildSchema(cat)
        val started = System.currentTimeMillis()
        val (raw, model) = when (provider) {
            Providers.GEMINI -> askGemini(system, user, schema) to Providers.GEMINI_MODEL
            else -> askClaude(system, user, schema) to Providers.CLAUDE_MODEL
        }
        val o = parse(JSONObject(raw), cat, transcript)
        return OrganizeRun(o, system, user, raw, model, System.currentTimeMillis() - started)
    }

    /**
     * Reads the answer and applies the filing rules: anything not in the user's
     * brain is dropped, and a guess goes to the Inbox as a suggestion.
     */
    fun parse(j: JSONObject, cat: Catalog, transcript: String): Organized {
        fun list(k: String): List<String> =
            j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.get(it).toString().trim() }.filter { it.isNotEmpty() } } ?: emptyList()
        fun opt(o: JSONObject, k: String): String? =
            if (!o.has(k) || o.isNull(k)) null else o.getString(k).trim().ifEmpty { null }

        val place = cat.place(opt(j, "place"))
        val confident = j.optBoolean("confident", false)
        val tasks = mutableListOf<PlannedTask>()
        j.optJSONArray("tasks")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                val title = opt(t, "title") ?: continue
                val status = when (opt(t, "status")) {
                    "waiting_for" -> TaskStatus.WAITING
                    "someday" -> TaskStatus.SOMEDAY
                    else -> TaskStatus.NEXT
                }
                val tp = cat.place(opt(t, "place"))?.takeIf { it.kind == Kind.PROJECT || it.kind == Kind.AREA }
                tasks += PlannedTask(
                    title, status,
                    opt(t, "due")?.take(10)?.takeIf { Brain.DATE.matches(it) },
                    if (status == TaskStatus.WAITING) opt(t, "waiting_on") else null,
                    tp?.label,
                )
            }
        }
        val known = cat.recent.map { it.first }.toSet()
        val newProject = opt(j, "suggested_new_project")?.takeIf { n -> cat.projects.none { it.name.equals(n, ignoreCase = true) } }
        return Organized(
            language = opt(j, "language")?.takeIf { it in setOf("en", "ne", "mixed") } ?: "en",
            title = opt(j, "title") ?: Note.quickTitle(transcript),
            kind = opt(j, "kind")?.let { k -> NoteKind.ALL.firstOrNull { it.equals(k, ignoreCase = true) } } ?: "Idea",
            summary = opt(j, "summary") ?: "",
            keyPoints = list("key_points"),
            body = opt(j, "body") ?: transcript,
            translation = opt(j, "translation_en"),
            placeLabel = if (confident) place?.label else null,
            confident = confident && place != null,
            reason = opt(j, "reason") ?: "",
            suggestedPlace = if (!confident) place?.label else null,
            tasks = tasks,
            relatedIds = list("related").filter { it in known }.distinct().take(3),
            suggestedProject = newProject,
        )
    }

    // ------------------------------------------------------------ Claude (official Anthropic SDK)
    private fun askClaude(system: String, user: String, schema: Map<String, Any>): String {
        val client = AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofSeconds(90))
            .build()
        try {
            val sb = JsonOutputFormat.Schema.builder()
            schema.forEach { (k, v) -> sb.putAdditionalProperty(k, JsonValue.from(v)) }
            val params = MessageCreateParams.builder()
                .model(Providers.CLAUDE_MODEL)
                .maxTokens(8000L)
                .system(system)
                .addUserMessage(user)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.LOW)
                        .format(JsonOutputFormat.builder().schema(sb.build()).build())
                        .build(),
                )
                // If a safety classifier declines, retry server-side on a fallback model.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build()
            val resp = client.messages().create(params)
            if (resp.stopReason().map { it.toString() }.orElse("") == "refusal") {
                throw Exception("Claude declined to organize this note")
            }
            return resp.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("")
        } finally {
            client.close()
        }
    }

    // ------------------------------------------------------------ Gemini (REST, Interactions API)
    private fun askGemini(system: String, user: String, schema: Map<String, Any>): String {
        val body = JSONObject()
            .put("model", Providers.GEMINI_MODEL)
            .put("system_instruction", system)
            .put("input", user)
            .put("generation_config", JSONObject().put("thinking_level", "minimal").put("max_output_tokens", 8000))
            .put(
                "response_format",
                JSONObject().put("type", "text").put("mime_type", "application/json").put("schema", JSONObject(schema)),
            )
            .put("store", false)
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/interactions").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = 90_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", apiKey)
        conn.setRequestProperty("Api-Revision", "2026-05-20")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull()
            throw Exception("Gemini API $code: ${msg ?: text.take(300)}")
        }
        val res = JSONObject(text)
        if (res.optString("status") == "incomplete") throw Exception("Gemini stopped before finishing")
        return geminiText(res) ?: throw Exception("Gemini returned no text")
    }

    /** Finds the model's text in an Interactions response (with a fallback for the older generateContent shape). */
    private fun geminiText(res: JSONObject): String? {
        res.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
        val parts = StringBuilder()
        val steps = res.optJSONArray("steps") ?: res.optJSONArray("outputs")
        if (steps != null) {
            for (i in 0 until steps.length()) {
                val s = steps.optJSONObject(i) ?: continue
                if (s.optString("type") !in setOf("model_output", "text", "")) continue
                if (s.optString("type") == "text") parts.append(s.optString("text"))
                val content = s.optJSONArray("content") ?: continue
                for (k in 0 until content.length()) {
                    val c = content.optJSONObject(k) ?: continue
                    if (c.optString("type") == "text") parts.append(c.optString("text"))
                }
            }
        }
        if (parts.isNotEmpty()) return parts.toString()
        val cand = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        if (cand != null) return (0 until cand.length()).joinToString("") { cand.getJSONObject(it).optString("text") }
        return null
    }
}
