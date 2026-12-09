// Notion: reads the user's database (its columns, options, linked projects and
// how recent rows were filed) so notes are sorted into what already exists
// there, then creates one row per note.
// API version 2026-12-01 (databases contain "data sources"; rows live in a data source).
package com.ideastick.ideastick.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One column of the Notion database that the AI can fill in. */
class NotionProp(
    val name: String,
    val type: String, // title | rich_text | select | multi_select | status | date | checkbox | relation | number | url
    val description: String,
    /** select / multi_select / status option names, or relation page titles. */
    val options: List<String> = emptyList(),
    /** Option descriptions (same order as [options]) to help the AI choose. */
    val optionNotes: List<String> = emptyList(),
    /** relation: page title -> page id. */
    val relationIds: Map<String, String> = emptyMap(),
    val relationTarget: String? = null,
    val id: String = "",
    /** relation: the linked data source (filled while reading the schema). */
    val relationSource: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("type", type)
        put("description", description)
        put("options", JSONArray(options))
        put("optionNotes", JSONArray(optionNotes))
        put("relationIds", JSONObject(relationIds))
        put("relationTarget", relationTarget ?: JSONObject.NULL)
        put("id", id)
    }

    fun withRelation(target: String?, pages: Map<String, String>) =
        NotionProp(name, type, description, pages.keys.toList(), emptyList(), pages, target, id, relationSource)

    companion object {
        fun fromJson(j: JSONObject): NotionProp {
            fun strs(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            val rel = j.optJSONObject("relationIds")
            return NotionProp(
                name = j.getString("name"),
                type = j.getString("type"),
                description = j.optString("description", ""),
                options = strs("options"),
                optionNotes = strs("optionNotes"),
                relationIds = rel?.keys()?.asSequence()?.associateWith { rel.getString(it) } ?: emptyMap(),
                relationTarget = if (j.isNull("relationTarget")) null else j.optString("relationTarget"),
                id = j.optString("id", ""),
            )
        }
    }
}

/** The database layout, cached on the phone. */
class NotionSchema(
    val dataSourceId: String,
    val title: String,
    val props: List<NotionProp>,
    val fetchedAt: Long,
    /** How the most recent rows were filed, one line each (teaches the AI the user's habits). */
    val examples: List<String> = emptyList(),
) {
    val titleProp get() = props.first { it.type == "title" }

    private fun named(types: Set<String>, pattern: String) =
        props.firstOrNull { it.type in types && it.name.contains(Regex(pattern, RegexOption.IGNORE_CASE)) }

    /** The column that plays the role of "category" in the app (shown on the stick). */
    val categoryProp: NotionProp?
        get() = named(setOf("select", "status"), "categor|type|kind|area|intent|bucket")
            ?: props.firstOrNull { it.type == "select" && !it.name.contains(Regex("(?i)priorit|status|urgen")) }

    val projectProp: NotionProp?
        get() = named(setOf("relation", "select"), "project") ?: props.firstOrNull { it.type == "relation" }

    val priorityProp: NotionProp? get() = named(setOf("select", "status"), "priorit|urgen|importan")

    val dueProp: NotionProp?
        get() = named(setOf("date"), "due|deadline|date|when") ?: props.firstOrNull { it.type == "date" }

    val tagsProp: NotionProp? get() = props.firstOrNull { it.type == "multi_select" }

    fun toJson(): JSONObject = JSONObject().apply {
        put("dataSourceId", dataSourceId)
        put("title", title)
        put("fetchedAt", fetchedAt)
        put("props", JSONArray().also { a -> props.forEach { a.put(it.toJson()) } })
        put("examples", JSONArray(examples))
    }

    /** Short human summary for Settings, e.g. "Category (6 options), Project (12 projects), Due (date)". */
    fun summary(): String = props.joinToString(", ") { p ->
        when (p.type) {
            "select", "status", "multi_select" -> "${p.name} (${p.options.size} options)"
            "relation" -> "${p.name} (${p.options.size} ${p.relationTarget ?: "linked pages"})"
            else -> "${p.name} (${p.type.replace('_', ' ')})"
        }
    }

    companion object {
        fun fromJson(j: JSONObject): NotionSchema {
            val a = j.getJSONArray("props")
            val ex = j.optJSONArray("examples")
            return NotionSchema(
                dataSourceId = j.getString("dataSourceId"),
                title = j.optString("title", ""),
                props = (0 until a.length()).map { NotionProp.fromJson(a.getJSONObject(it)) },
                fetchedAt = j.optLong("fetchedAt", 0),
                examples = ex?.let { (0 until it.length()).map { i -> it.getString(i) } } ?: emptyList(),
            )
        }

        val FILLABLE = setOf("title", "rich_text", "select", "multi_select", "status", "date", "checkbox", "relation", "number", "url")

        /**
         * Reads the columns from a data source's "properties" object. Relation columns
         * come back without pages; [Notion.loadSchema] fills those in.
         */
        fun parseProperties(propsJson: JSONObject): List<NotionProp> {
            val props = mutableListOf<NotionProp>()
            for (name in propsJson.keys()) {
                val p = propsJson.getJSONObject(name)
                val type = p.getString("type")
                if (type !in FILLABLE) continue
                val desc = p.optString("description", "")
                val id = p.optString("id", "")
                props += when (type) {
                    "select", "multi_select", "status" -> {
                        val opts = p.optJSONObject(type)?.optJSONArray("options") ?: JSONArray()
                        NotionProp(
                            name, type, desc,
                            options = (0 until opts.length()).map { opts.getJSONObject(it).getString("name") },
                            optionNotes = (0 until opts.length()).map { opts.getJSONObject(it).optString("description", "") },
                            id = id,
                        )
                    }
                    "relation" -> NotionProp(
                        name, type, desc, id = id,
                        relationSource = p.optJSONObject("relation")?.optString("data_source_id")?.ifEmpty { null },
                    )
                    else -> NotionProp(name, type, desc, id = id)
                }
            }
            // Title first, then the rest in the order Notion gave them.
            return props.sortedBy { if (it.type == "title") 0 else 1 }
        }

        /**
         * Turns AI answers into Notion property values. Anything that isn't one of the
         * database's existing options (or a valid date/number/url) is dropped, so the
         * database never gets made-up categories, tags or projects.
         */
        fun buildProperties(schema: NotionSchema, values: Map<String, Any?>): JSONObject {
            val props = JSONObject()
            for (p in schema.props) {
                val v = values[p.name] ?: continue
                fun names(): List<String> = (if (v is List<*>) v.map { it.toString() } else listOf(v.toString()))
                val value: JSONObject? = when (p.type) {
                    "title" -> v.toString().takeIf { it.isNotBlank() }?.let { JSONObject().put("title", Notion.text(it.take(1900))) }
                    "rich_text" -> v.toString().takeIf { it.isNotBlank() }?.let { JSONObject().put("rich_text", Notion.text(it)) }
                    "select" -> names().firstOrNull { it in p.options }?.let { JSONObject().put("select", JSONObject().put("name", it)) }
                    "status" -> names().firstOrNull { it in p.options }?.let { JSONObject().put("status", JSONObject().put("name", it)) }
                    "multi_select" -> names().filter { it in p.options }.distinct().takeIf { it.isNotEmpty() }
                        ?.let { l -> JSONObject().put("multi_select", JSONArray(l.map { JSONObject().put("name", it) })) }
                    "relation" -> names().mapNotNull { p.relationIds[it] }.distinct().takeIf { it.isNotEmpty() }
                        ?.let { ids -> JSONObject().put("relation", JSONArray(ids.map { JSONObject().put("id", it) })) }
                    "date" -> v.toString().takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }
                        ?.let { JSONObject().put("date", JSONObject().put("start", it)) }
                    "checkbox" -> (v as? Boolean)?.let { JSONObject().put("checkbox", it) }
                    "number" -> (v as? Number)?.let { JSONObject().put("number", it) }
                    "url" -> v.toString().takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        ?.let { JSONObject().put("url", it) }
                    else -> null
                }
                if (value != null) props.put(p.name, value)
            }
            return props
        }

        /** One line describing how an existing row was filed, e.g. `"Fix login" | Type: Bug | Project: Website`. */
        fun exampleLine(props: List<NotionProp>, page: JSONObject): String? {
            val values = page.optJSONObject("properties") ?: return null
            val parts = mutableListOf<String>()
            for (p in props) {
                val v = values.optJSONObject(p.name) ?: continue
                val shown: String? = when (p.type) {
                    "title" -> Notion.plain(v.optJSONArray("title")).trim().takeIf { it.isNotEmpty() }?.let { "\"${it.take(80)}\"" }
                    "select", "status" -> v.optJSONObject(p.type)?.optString("name")?.ifEmpty { null }
                    "multi_select" -> v.optJSONArray("multi_select")?.let { a ->
                        (0 until a.length()).map { a.getJSONObject(it).optString("name") }.filter { it.isNotEmpty() }.joinToString(", ")
                    }?.ifEmpty { null }
                    "relation" -> v.optJSONArray("relation")?.let { a ->
                        val byId = p.relationIds.entries.associate { (k, id) -> id.replace("-", "") to k }
                        (0 until a.length()).mapNotNull { byId[a.getJSONObject(it).optString("id").replace("-", "")] }.joinToString(", ")
                    }?.ifEmpty { null }
                    "checkbox" -> if (v.optBoolean("checkbox")) "yes" else null
                    else -> null // free text, dates, numbers say little about filing habits
                }
                if (shown != null) parts += if (p.type == "title") shown else "${p.name}: $shown"
            }
            return parts.takeIf { it.size >= 2 }?.joinToString(" | ")
        }
    }
}

class NotionException(val status: Int, val code: String, message: String) : Exception(message)

class Notion(private val token: String) {
    companion object {
        private const val API = "https://api.notion.com/v1"
        const val VERSION = "2026-12-01"

        /** Accepts a database link or a bare id; returns the 32-hex id with dashes. */
        fun parseId(input: String): String? {
            val path = input.trim().substringBefore('?').substringBefore('#')
            val hex = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9a-fA-F]{32}")
                .findAll(path).lastOrNull()?.value?.replace("-", "")?.lowercase() ?: return null
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
        }

        fun text(s: String) = JSONArray().apply {
            // Notion limits one text object to 2000 characters.
            s.chunked(1900).take(100).forEach { put(JSONObject().put("type", "text").put("text", JSONObject().put("content", it))) }
        }

        fun plain(rich: JSONArray?): String =
            if (rich == null) "" else (0 until rich.length()).joinToString("") { rich.getJSONObject(it).optString("plain_text") }

        /** Page body: the cleaned-up note, next steps as to-dos, then the raw transcript. */
        fun bodyBlocks(body: String, todos: List<String>, original: String?): JSONArray {
            val children = JSONArray()
            fun para(s: String) = JSONObject().put("object", "block").put("type", "paragraph")
                .put("paragraph", JSONObject().put("rich_text", text(s)))
            body.split("\n\n").filter { it.isNotBlank() }.take(40).forEach { children.put(para(it.trim())) }
            todos.take(40).forEach {
                children.put(
                    JSONObject().put("object", "block").put("type", "to_do")
                        .put("to_do", JSONObject().put("rich_text", text(it)).put("checked", false)),
                )
            }
            if (!original.isNullOrBlank() && original.trim() != body.trim()) {
                children.put(para("Original transcript:"))
                children.put(para(original))
            }
            return children
        }
    }

    private fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        var attempt = 0
        while (true) {
            val conn = URL("$API$path").openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Notion-Version", VERSION)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) return JSONObject(text)
            val err = runCatching { JSONObject(text) }.getOrNull()
            val errCode = err?.optString("code") ?: ""
            // Rate limited or overloaded: wait as told and try again (a few times).
            if ((code == 429 && errCode != "public_api_request_blocked" || code == 529) && attempt < 4) {
                val wait = conn.getHeaderField("Retry-After")?.toLongOrNull() ?: 2L
                Thread.sleep(minOf(wait, 30L) * 1000)
                attempt++
                continue
            }
            val msg = when (code) {
                401 -> "Notion token is not valid"
                404 -> "Notion can't see it: open the database in Notion, ••• → Connections, and add your integration"
                403 -> "Notion integration lacks permission (needs read and insert content)"
                else -> err?.optString("message")?.ifEmpty { null } ?: "Notion error $code"
            }
            throw NotionException(code, errCode, msg)
        }
    }

    /** Reads the database layout, the pages of linked databases (e.g. Projects) and recent rows. */
    fun loadSchema(databaseInput: String): NotionSchema {
        val id = parseId(databaseInput) ?: throw Exception("That doesn't look like a Notion database link")
        // A database holds one or more data sources; we use the first.
        val (dsId, dbTitle) = try {
            val db = call("GET", "/databases/$id")
            val sources = db.optJSONArray("data_sources")
            if (sources == null || sources.length() == 0) throw Exception("This database has no data source")
            sources.getJSONObject(0).getString("id") to plain(db.optJSONArray("title"))
        } catch (e: NotionException) {
            // Maybe the link already points at a data source.
            if (e.status == 404) id to "" else throw e
        }
        val ds = call("GET", "/data_sources/$dsId")
        val title = dbTitle.ifEmpty { plain(ds.optJSONArray("title")) }
        val props = NotionSchema.parseProperties(ds.getJSONObject("properties")).mapNotNull { p ->
            if (p.type != "relation") return@mapNotNull p
            val source = p.relationSource ?: return@mapNotNull null
            val (target, pages) = try {
                relatedPages(source)
            } catch (_: Exception) {
                null to emptyMap() // linked database not shared with the integration
            }
            if (pages.isEmpty()) null else p.withRelation(target, pages)
        }
        if (props.none { it.type == "title" }) throw Exception("Database has no title column")
        val examples = runCatching { recentExamples(dsId, props) }.getOrDefault(emptyList())
        return NotionSchema(dsId, title, props, System.currentTimeMillis(), examples)
    }

    /** How the 15 newest rows were filed. */
    private fun recentExamples(dataSourceId: String, props: List<NotionProp>): List<String> {
        val q = props.filter { it.id.isNotEmpty() }
            .joinToString("&") { "filter_properties=" + URLEncoder.encode(it.id, "UTF-8") }
        val body = JSONObject()
            .put("page_size", 15)
            .put("sorts", JSONArray().put(JSONObject().put("timestamp", "created_time").put("direction", "descending")))
        val res = call("POST", "/data_sources/$dataSourceId/query" + if (q.isEmpty()) "" else "?$q", body)
        val results = res.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { NotionSchema.exampleLine(props, results.getJSONObject(it)) }
    }

    /** Titles and ids of the pages in a linked data source (e.g. your Projects), at most 300. */
    private fun relatedPages(dataSourceId: String): Pair<String?, Map<String, String>> {
        val title = runCatching { plain(call("GET", "/data_sources/$dataSourceId").optJSONArray("title")) }.getOrNull()
        val out = LinkedHashMap<String, String>()
        var cursor: String? = null
        do {
            val body = JSONObject().put("page_size", 100)
            if (cursor != null) body.put("start_cursor", cursor)
            val res = call("POST", "/data_sources/$dataSourceId/query", body)
            val results = res.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val page = results.getJSONObject(i)
                if (page.optString("object") != "page" || page.optBoolean("in_trash") || page.optBoolean("archived")) continue
                val props = page.optJSONObject("properties") ?: continue
                for (k in props.keys()) {
                    val v = props.getJSONObject(k)
                    if (v.optString("type") == "title") {
                        val t = plain(v.optJSONArray("title")).trim()
                        if (t.isNotEmpty() && t !in out) out[t] = page.getString("id")
                    }
                }
            }
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
        } while (cursor != null && out.size < 300)
        return title to out
    }

    /**
     * Creates the row. [values] maps column name -> AI value (String, List<String>, Boolean, Number or null).
     * Returns the new page's URL.
     */
    fun createPage(schema: NotionSchema, values: Map<String, Any?>, body: String, todos: List<String>, original: String?): String {
        val req = JSONObject()
            .put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", schema.dataSourceId))
            .put("properties", NotionSchema.buildProperties(schema, values))
            .put("children", bodyBlocks(body, todos, original))
        return call("POST", "/pages", req).optString("url")
    }
}
