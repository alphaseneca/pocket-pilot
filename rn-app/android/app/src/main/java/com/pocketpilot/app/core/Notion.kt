// Small Notion API client (raw HTTP, API version 2026-12-01: databases contain
// "data sources", and rows live in a data source).
package com.pocketpilot.app.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class NotionException(val status: Int, val code: String, message: String) : Exception(message)

class Notion(private val token: String) {
    companion object {
        private const val API = "https://api.notion.com/v1"
        private val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        const val VERSION = "2026-12-01"

        /** Accepts a Notion link or a bare id; returns the 32-hex id with dashes. */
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

        /** Rich text from a string where **this** is bold. */
        fun richText(s: String): JSONArray {
            val out = JSONArray()
            val parts = s.split("**")
            parts.forEachIndexed { i, part ->
                if (part.isEmpty()) return@forEachIndexed
                // An odd index is inside ** **, unless the closing ** is missing.
                val bold = i % 2 == 1 && i < parts.size - 1
                val shown = if (i % 2 == 1 && !bold) "**$part" else part
                shown.chunked(1900).forEach { c ->
                    val t = JSONObject().put("type", "text").put("text", JSONObject().put("content", c))
                    if (bold) t.put("annotations", JSONObject().put("bold", true))
                    out.put(t)
                }
            }
            return out
        }

        fun plain(rich: JSONArray?): String =
            if (rich == null) "" else (0 until rich.length()).joinToString("") { rich.getJSONObject(it).optString("plain_text") }

        private fun block(type: String, content: JSONObject) =
            JSONObject().put("object", "block").put("type", type).put(type, content)

        fun paragraph(s: String) = block("paragraph", JSONObject().put("rich_text", richText(s)))
        fun heading(s: String) = block("heading_2", JSONObject().put("rich_text", text(s)))
        fun bullet(s: String) = block("bulleted_list_item", JSONObject().put("rich_text", richText(s)))
        fun callout(s: String, emoji: String) = block(
            "callout",
            JSONObject().put("rich_text", richText(s)).put("icon", JSONObject().put("type", "emoji").put("emoji", emoji)),
        )
        fun toggle(title: String, children: List<JSONObject>) = block(
            "toggle",
            JSONObject().put("rich_text", text(title)).put("children", JSONArray(children.take(100))),
        )

        /** Paragraph blocks for a longer text (split on blank lines). */
        fun paragraphs(s: String, max: Int = 40): List<JSONObject> =
            s.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }.take(max).map { paragraph(it) }
    }

    fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        var attempt = 0
        while (true) {
            val req = Request.Builder()
                .url("$API$path")
                .header("Authorization", "Bearer $token")
                .header("Notion-Version", VERSION)
                .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
                .build()
            val (code, text, retryAfter) = http.newCall(req).execute().use { r ->
                Triple(r.code, r.body?.string() ?: "", r.header("Retry-After"))
            }
            if (code in 200..299) return JSONObject(text)
            val err = runCatching { JSONObject(text) }.getOrNull()
            val errCode = err?.optString("code") ?: ""
            // Rate limited or overloaded: wait as told and try again (a few times).
            if ((code == 429 && errCode != "public_api_request_blocked" || code == 529) && attempt < 4) {
                val wait = retryAfter?.toLongOrNull() ?: 2L
                Thread.sleep(minOf(wait, 30L) * 1000)
                attempt++
                continue
            }
            val msg = when (code) {
                401 -> "Notion token is not valid"
                404 -> "Notion can't see it: open the page in Notion, ••• → Connections, and add your integration"
                403 -> "Notion integration lacks permission (needs read, update and insert content)"
                else -> err?.optString("message")?.ifEmpty { null } ?: "Notion error $code"
            }
            throw NotionException(code, errCode, msg)
        }
    }

    fun page(id: String) = call("GET", "/pages/$id")

    /** Databases directly inside a page: database id -> title. */
    fun childDatabases(pageId: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var cursor: String? = null
        do {
            val res = call("GET", "/blocks/$pageId/children?page_size=100" + (cursor?.let { "&start_cursor=$it" } ?: ""))
            val results = res.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val b = results.getJSONObject(i)
                if (b.optString("type") == "child_database") {
                    out += b.getString("id") to b.optJSONObject("child_database")?.optString("title").orEmpty()
                }
            }
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
        } while (cursor != null)
        return out
    }

    /** The first data source of a database. */
    fun dataSourceOf(databaseId: String): String {
        val db = call("GET", "/databases/$databaseId")
        val sources = db.optJSONArray("data_sources")
        if (sources == null || sources.length() == 0) throw Exception("Database has no data source")
        return sources.getJSONObject(0).getString("id")
    }

    fun dataSource(id: String) = call("GET", "/data_sources/$id")

    /** Creates a database under a page; returns database id to data source id. */
    fun createDatabase(parentPageId: String, title: String, properties: JSONObject): Pair<String, String> {
        val req = JSONObject()
            .put("parent", JSONObject().put("type", "page_id").put("page_id", parentPageId))
            .put("title", text(title))
            .put("initial_data_source", JSONObject().put("properties", properties))
        val db = call("POST", "/databases", req)
        val dbId = db.getString("id")
        val ds = db.optJSONArray("data_sources")?.optJSONObject(0)?.optString("id")?.ifEmpty { null } ?: dataSourceOf(dbId)
        return dbId to ds
    }

    fun updateDataSource(id: String, properties: JSONObject) =
        call("PATCH", "/data_sources/$id", JSONObject().put("properties", properties))

    /** Every data source (database) the token can see: with a personal access token, all of yours. */
    fun searchDataSources(max: Int = 500): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var cursor: String? = null
        do {
            val body = JSONObject().put("page_size", 100)
                .put("filter", JSONObject().put("property", "object").put("value", "data_source"))
            if (cursor != null) body.put("start_cursor", cursor)
            val res = call("POST", "/search", body)
            val results = res.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val d = results.getJSONObject(i)
                if (d.optString("object") == "data_source" && !d.optBoolean("in_trash") && !d.optBoolean("archived")) out += d
            }
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
        } while (cursor != null && out.size < max)
        return out
    }

    /** Every row (not in the trash) of a data source. */
    fun queryAll(dataSourceId: String, max: Int = 1000): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var cursor: String? = null
        do {
            val body = JSONObject().put("page_size", 100)
            if (cursor != null) body.put("start_cursor", cursor)
            val res = call("POST", "/data_sources/$dataSourceId/query", body)
            val results = res.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val p = results.getJSONObject(i)
                if (p.optString("object") == "page" && !p.optBoolean("in_trash") && !p.optBoolean("archived")) out += p
            }
            cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
        } while (cursor != null && out.size < max)
        return out
    }

    /** Creates a row; returns the page (id, url). */
    fun createPage(dataSourceId: String, properties: JSONObject, children: List<JSONObject> = emptyList()): JSONObject {
        val req = JSONObject()
            .put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", dataSourceId))
            .put("properties", properties)
        if (children.isNotEmpty()) req.put("children", JSONArray(children.take(100)))
        return call("POST", "/pages", req)
    }

    fun updatePage(id: String, properties: JSONObject) =
        call("PATCH", "/pages/$id", JSONObject().put("properties", properties))

    fun trashPage(id: String) = call("PATCH", "/pages/$id", JSONObject().put("in_trash", true))
}
