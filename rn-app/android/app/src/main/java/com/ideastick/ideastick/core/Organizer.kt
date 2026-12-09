// Turns a raw transcript into a tidy, filed note using Claude or Gemini.
//
// With a Notion database connected, the AI fills in *that database's* columns
// and may only choose options that already exist there (categories, status,
// tags, linked projects...). Without Notion it uses the app's own categories.
// Only the transcript text is sent (never audio).
package com.ideastick.ideastick.core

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

class Organized(
    val title: String,
    val category: String,
    val priority: String,
    val tags: List<String>,
    val actionItems: List<String>,
    val cleanText: String,
    val due: String?,
    val project: String? = null,
    /** Notion column name -> value, ready for [Notion.createPage]. */
    val notionValues: Map<String, Any?>? = null,
)

val defaultCategories = listOf("Idea", "To-do", "Fix", "Reminder", "Journal", "Other")

object Providers {
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
    const val CLAUDE_MODEL = "claude-opus-5-5"
    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
}

class Organizer(
    private val provider: String,
    private val apiKey: String,
    private val categories: List<String>,
    private val notion: NotionSchema?,
) {
    companion object {
        fun offline(transcript: String): Organized {
            val words = transcript.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val title = words.take(7).joinToString(" ") + if (words.size > 7) "..." else ""
            return Organized(
                title = title.ifEmpty { "Voice note" },
                category = "Inbox",
                priority = "medium",
                tags = emptyList(),
                actionItems = emptyList(),
                cleanText = transcript,
                due = null,
            )
        }

        /** Offline result, still filed in Notion (title + text only). */
        fun offlineForNotion(transcript: String, schema: NotionSchema): Organized {
            val o = offline(transcript)
            return Organized(o.title, o.category, o.priority, o.tags, o.actionItems, o.cleanText, null,
                notionValues = mapOf(schema.titleProp.name to o.title))
        }

        private val BASE_SYSTEM =
            "You organize quick voice notes that someone dictated into a pocket recorder. " +
                "The text comes from speech recognition and may contain mistakes; fix obvious ones. " +
                "Understand the intent of the note: is it a task, an idea, a problem to fix, a reminder, a thought? " +
                "Which project or area of life does it belong to? Fill in every field from that understanding."

        private fun str(desc: String) = mapOf("type" to "string", "description" to desc)
        private fun strList(desc: String) = mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to desc)
        private fun nullable(schema: Map<String, Any>, desc: String) =
            mapOf("anyOf" to listOf(schema, mapOf("type" to "null")), "description" to desc)
    }

    /** JSON schema for the answer, and field key -> Notion column. */
    internal fun buildSchema(): Pair<Map<String, Any>, Map<String, NotionProp>> {
        val props = LinkedHashMap<String, Any>()
        val keyToProp = LinkedHashMap<String, NotionProp>()
        if (notion == null) {
            props["title"] = str("Short title, at most 8 words.")
            props["category"] = mapOf("type" to "string", "enum" to categories)
            props["priority"] = mapOf("type" to "string", "enum" to listOf("high", "medium", "low"))
            props["due_date"] = nullable(mapOf("type" to "string"), "YYYY-MM-DD if a date or deadline was said (resolve \"Friday\", \"tomorrow\"), else null.")
        } else {
            notion.props.forEachIndexed { i, p ->
                val key = "f${i + 1}"
                keyToProp[key] = p
                fun about(extra: String) = buildString {
                    append("Notion column \"${p.name}\"")
                    if (p.description.isNotBlank()) append(" (${p.description})")
                    append(". ").append(extra)
                    val notes = p.options.zip(p.optionNotes).filter { it.second.isNotBlank() }
                    if (notes.isNotEmpty()) append(" Options: ").append(notes.joinToString("; ") { "${it.first} = ${it.second}" })
                }
                props[key] = when (p.type) {
                    "title" -> str(about("The note's title: short and specific, at most 8 words."))
                    "rich_text" -> str(about("Fill in only if the note gives something for it, else an empty string."))
                    "select", "status" -> nullable(
                        mapOf("type" to "string", "enum" to p.options),
                        about("Pick the single best option, or null if none fits."),
                    )
                    "multi_select" -> mapOf(
                        "type" to "array",
                        "items" to mapOf("type" to "string", "enum" to p.options),
                        "description" to about("Pick all that apply (often 0-3)."),
                    )
                    "relation" -> nullable(
                        mapOf("type" to "array", "items" to mapOf("type" to "string", "enum" to p.options)),
                        about("Links to pages in ${p.relationTarget ?: "another database"}. Pick the one the note is about " +
                            "(by name or clear context), or null if it is not clearly about any of them."),
                    )
                    "date" -> nullable(mapOf("type" to "string"), about("YYYY-MM-DD if a date or deadline was said (resolve \"Friday\", \"tomorrow\"), else null."))
                    "checkbox" -> mapOf("type" to "boolean", "description" to about("true or false."))
                    "number" -> nullable(mapOf("type" to "number"), about("A number if the note states one for this, else null."))
                    "url" -> nullable(mapOf("type" to "string"), about("A full URL if the note gives one, else null."))
                    else -> str(about(""))
                }
            }
        }
        props["action_items"] = strList("Concrete next steps mentioned or clearly implied. Empty if none.")
        props["clean_text"] = str(
            "The note rewritten clearly: fix transcription errors and filler words, keep every idea and detail, keep the speaker's voice.",
        )
        val schema = mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to props.keys.toList(),
            "properties" to props,
        )
        return schema to keyToProp
    }

    internal fun systemPrompt(): String = if (notion == null) {
        BASE_SYSTEM + " Pick the single best category: Idea = something to create or explore; " +
            "To-do = a task to do; Fix = something broken that needs repairing or fixing; " +
            "Reminder = something to remember at a time or place; Journal = thoughts or reflections; " +
            "Other = anything else (or use another listed category if it fits better)."
    } else {
        buildString {
            append(BASE_SYSTEM)
            append(" The note will be filed as a row in the user's Notion database")
            if (notion.title.isNotBlank()) append(" \"${notion.title}\"")
            append(". Each field is one column of that database; its description says what the column is for. ")
            append("First work out the intent (what kind of thing this is, in the terms of that database's options) ")
            append("and which project or area it belongs to, then fill the columns from that understanding. ")
            append("Only use the options listed for a column and never invent new categories, tags or projects. ")
            append("Pick a project only when the note is clearly about it; a note can mention several things but is filed under one. ")
            append("Leave a field null (or an empty list) when the note doesn't say; don't add tags just to fill them.")
            if (notion.examples.isNotEmpty()) {
                append("\n\nHow the user filed their most recent rows (follow the same habits):\n")
                notion.examples.take(15).forEach { append("- ").append(it).append('\n') }
            }
        }
    }

    /** Blocking network call: run off the main thread. */
    fun organize(transcript: String, spokenAt: Long): Organized {
        val now = Date(spokenAt)
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(now)
        val weekday = SimpleDateFormat("EEEE", Locale.US).format(now)
        val user = "Spoken on $iso ($weekday).\n\nTranscript:\n$transcript"
        val (schema, keyToProp) = buildSchema()
        val json = when (provider) {
            Providers.GEMINI -> askGemini(systemPrompt(), user, schema)
            else -> askClaude(systemPrompt(), user, schema)
        }
        return toOrganized(json, keyToProp)
    }

    internal fun toOrganized(j: JSONObject, keyToProp: Map<String, NotionProp>): Organized {
        fun list(v: Any?): List<String> = (v as? JSONArray)?.let { a -> (0 until a.length()).map { a.get(it).toString() } } ?: emptyList()
        val actions = list(j.opt("action_items"))
        val clean = j.optString("clean_text", "")
        if (notion == null) {
            return Organized(
                title = j.getString("title"),
                category = j.getString("category"),
                priority = j.getString("priority"),
                tags = emptyList(),
                actionItems = actions,
                cleanText = clean,
                due = j.opt("due_date")?.takeIf { it != JSONObject.NULL }?.toString()?.take(10),
            )
        }
        val values = LinkedHashMap<String, Any?>()
        for ((key, p) in keyToProp) {
            val v = j.opt(key)
            values[p.name] = when {
                v == null || v == JSONObject.NULL -> null
                v is JSONArray -> list(v)
                v is String && v.isBlank() -> null
                else -> v
            }
        }
        fun first(p: NotionProp?): String? = p?.let { values[it.name] }?.let { if (it is List<*>) it.firstOrNull()?.toString() else it.toString() }
        val title = values[notion.titleProp.name]?.toString()?.ifBlank { null } ?: offline(clean).title
        val pr = first(notion.priorityProp)?.lowercase()
        return Organized(
            title = title,
            category = first(notion.categoryProp) ?: "Inbox",
            priority = when {
                pr == null -> "medium"
                pr.contains(Regex("high|urgent|critical|p0|p1|asap")) -> "high"
                pr.contains(Regex("low|someday|p3|p4|later")) -> "low"
                else -> "medium"
            },
            tags = notion.tagsProp?.let { (values[it.name] as? List<*>)?.map { x -> x.toString() } } ?: emptyList(),
            actionItems = actions,
            cleanText = clean,
            due = first(notion.dueProp)?.take(10),
            project = first(notion.projectProp),
            notionValues = values,
        )
    }

    // ------------------------------------------------------------ Claude (official Anthropic SDK)
    private fun askClaude(system: String, user: String, schema: Map<String, Any>): JSONObject {
        val client = AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofSeconds(90))
            .build()
        try {
            val sb = JsonOutputFormat.Schema.builder()
            schema.forEach { (k, v) -> sb.putAdditionalProperty(k, JsonValue.from(v)) }
            val params = MessageCreateParams.builder()
                .model(Providers.CLAUDE_MODEL)
                .maxTokens(4000L)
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
            val text = resp.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("")
            return JSONObject(text)
        } finally {
            client.close()
        }
    }

    // ------------------------------------------------------------ Gemini (REST, Interactions API)
    private fun askGemini(system: String, user: String, schema: Map<String, Any>): JSONObject {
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
        return JSONObject(geminiText(res) ?: throw Exception("Gemini returned no text"))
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
