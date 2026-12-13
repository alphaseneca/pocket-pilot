// The second brain in Notion (PARA + PPV Goals + GTD Tasks + Zettelkasten notes).
//
// connect() searches everything the token can see for the user's own PARA
// databases (e.g. Thomas Frank's template: Projects, Areas/Resources in one
// database split by a Type column, Notes, Tasks) and uses them as they are: their
// column names, their status and select options. It never adds columns or options
// to the user's databases; what has no column goes into the page instead. Only if
// a page link is given are missing databases created there. The phone's Brain is
// the source of truth; push*() mirror it into Notion and pullItems() brings back
// edits made in Notion.
package com.pocketpilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A column Pocket Pilot needs. [target] = key of the linked database for relations. */
class PropDef(
    val name: String,
    val type: String,
    val options: List<String> = emptyList(),
    val target: String? = null,
    /** Name of the matching column created in the target database (two-way relation). */
    val synced: String? = null,
    val aliases: List<String> = emptyList(),
    /** Used when the user's database has it; never created. */
    val optional: Boolean = false,
)

class DbDef(val key: String, val title: String, val synonyms: List<String>, val props: List<PropDef>)

/** A database found in the user's Notion. */
class Candidate(val dataSourceId: String, val databaseId: String, val title: String, val properties: JSONObject) {
    /** Data sources this one links to. */
    val links: Set<String> = properties.keys().asSequence()
        .mapNotNull { properties.optJSONObject(it)?.optJSONObject("relation")?.optString("data_source_id")?.ifEmpty { null } }
        .map { it.replace("-", "") }.toSet()

    companion object {
        fun of(ds: JSONObject): Candidate? {
            val id = ds.optString("id").ifEmpty { return null }
            val parent = ds.optJSONObject("parent")
            val db = parent?.optString("database_id")?.ifEmpty { null } ?: ds.optJSONObject("database_parent")?.optString("database_id")?.ifEmpty { null } ?: id
            return Candidate(id, db, Notion.plain(ds.optJSONArray("title")), ds.optJSONObject("properties") ?: JSONObject())
        }
    }
}

object Para {
    const val AREAS = "areas"
    const val GOALS = "goals"
    const val PROJECTS = "projects"
    const val RESOURCES = "resources"
    const val NOTES = "notes"
    const val TASKS = "tasks"

    private val COLORS = listOf("green", "blue", "yellow", "orange", "gray", "purple", "pink", "red", "brown")

    /** In creation order: every relation points at a database made earlier (or itself). */
    val DBS = listOf(
        DbDef(
            AREAS, "Areas", listOf("areas", "areas of responsibility", "responsibilities", "pillars", "life areas"),
            listOf(
                PropDef("Status", "select", Kind.statuses(Kind.AREA)),
                PropDef("Description", "rich_text", aliases = listOf("about", "standard")),
                PropDef("Archived", "checkbox", aliases = listOf("archive"), optional = true),
                PropDef("Type", "select", listOf("Area", "Resource"), aliases = listOf("kind", "category"), optional = true),
            ),
        ),
        DbDef(
            GOALS, "Goals", listOf("goals", "objectives", "goal"),
            listOf(
                PropDef("Status", "select", Kind.statuses(Kind.GOAL)),
                PropDef("Area", "relation", target = AREAS, synced = "Goals", aliases = listOf("areas", "pillar")),
                PropDef("Target date", "date", aliases = listOf("target", "deadline", "due", "due date")),
                PropDef("Archived", "checkbox", aliases = listOf("archive"), optional = true),
            ),
        ),
        DbDef(
            PROJECTS, "Projects", listOf("projects", "project", "active projects"),
            listOf(
                PropDef("Status", "select", Kind.statuses(Kind.PROJECT)),
                PropDef("Goal", "relation", target = GOALS, synced = "Projects", aliases = listOf("goals")),
                PropDef("Area", "relation", target = AREAS, synced = "Projects", aliases = listOf("areas", "pillar")),
                PropDef("Deadline", "date", aliases = listOf("due", "due date", "end date", "target date")),
                PropDef("Outcome", "rich_text", aliases = listOf("description", "goal statement", "objective")),
                PropDef("Archived", "checkbox", aliases = listOf("archive"), optional = true),
            ),
        ),
        DbDef(
            RESOURCES, "Resources", listOf("resources", "resource", "topics", "references", "library"),
            listOf(
                PropDef("Status", "select", Kind.statuses(Kind.RESOURCE)),
                PropDef("Area", "relation", target = AREAS, synced = "Resources", aliases = listOf("areas", "root area")),
                PropDef("Description", "rich_text", aliases = listOf("about")),
                PropDef("Archived", "checkbox", aliases = listOf("archive"), optional = true),
                PropDef("Type", "select", listOf("Area", "Resource"), aliases = listOf("kind", "category"), optional = true),
            ),
        ),
        DbDef(
            NOTES, "Notes", listOf("notes", "note", "knowledge", "zettelkasten", "slip box", "notes database"),
            listOf(
                PropDef("Kind", "select", NoteKind.ALL, aliases = listOf("type", "category")),
                PropDef("Project", "relation", target = PROJECTS, synced = "Notes", aliases = listOf("projects")),
                PropDef("Area", "relation", target = AREAS, synced = "Notes", aliases = listOf("areas")),
                PropDef("Resource", "relation", target = RESOURCES, synced = "Notes", aliases = listOf("resources")),
                PropDef("Related", "relation", target = NOTES, aliases = listOf("related notes", "links")),
                PropDef("Filed", "select", listOf("Inbox", "Filed")),
                PropDef("Suggested place", "rich_text"),
                PropDef("Summary", "rich_text"),
                PropDef("Language", "select", listOf("English", "Nepali", "Mixed")),
                PropDef("Captured", "date", aliases = listOf("created", "created date", "created on", "date")),
                PropDef("Archived", "checkbox", aliases = listOf("archive")),
            ),
        ),
        DbDef(
            TASKS, "Tasks", listOf("tasks", "task", "actions", "next actions", "to-dos", "todos", "to do"),
            listOf(
                PropDef("Status", "select", TaskStatus.ALL, aliases = listOf("done", "state")),
                PropDef("Due", "date", aliases = listOf("due date", "deadline", "do date")),
                PropDef("Waiting on", "rich_text", aliases = listOf("waiting for", "delegated to")),
                PropDef("Project", "relation", target = PROJECTS, synced = "Tasks", aliases = listOf("projects")),
                PropDef("Area", "relation", target = AREAS, synced = "Tasks", aliases = listOf("areas")),
                PropDef("Note", "relation", target = NOTES, synced = "Tasks", aliases = listOf("notes", "source")),
            ),
        ),
    )

    fun def(key: String) = DBS.first { it.key == key }

    /** Which database holds each kind of item. */
    fun dbOf(kind: String) = when (kind) {
        Kind.AREA -> AREAS
        Kind.GOAL -> GOALS
        Kind.PROJECT -> PROJECTS
        else -> RESOURCES
    }

    /** The database whose title matches one of [def]'s names. */
    fun matchDatabase(def: DbDef, found: List<Pair<String, String>>): Pair<String, String>? {
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        val names = (def.synonyms + def.title).map { norm(it) }.toSet()
        return found.firstOrNull { norm(it.second) in names }
            ?: found.firstOrNull { f -> names.any { n -> norm(f.second).split(" ").contains(n) } }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** 3 = the title is one of the names, 2 = it contains one ("Tasks [PT]"), 0 = no match. */
    fun nameScore(def: DbDef, title: String): Int {
        val t = norm(title)
        val names = (def.synonyms + def.title).map { norm(it) }
        return when {
            t in names -> 3
            names.any { n -> " $t ".contains(" $n ") } -> 2
            else -> 0
        }
    }

    /** One database with a Type column holding both Areas and Resources (Thomas Frank's PARA). */
    fun isCombined(c: Candidate): Boolean {
        val type = BrainMap.matchProps(def(AREAS), c.properties, emptyMap()).first["Type"] ?: return false
        return pick("Area", type.options) != null && pick("Resource", type.options) != null
    }

    /**
     * Picks the user's database for each role. A name match counts most; links to
     * the databases already picked (and to other PARA-named ones) break ties, so the
     * template's own Notes/Tasks win over unrelated databases with the same name.
     */
    fun choose(cands: List<Candidate>): Map<String, Candidate> {
        val chosen = LinkedHashMap<String, Candidate>()
        val named = cands.filter { c -> DBS.any { nameScore(it, c.title) > 0 } || isCombined(c) }.map { it.dataSourceId.replace("-", "") }.toSet()
        fun linkScore(c: Candidate): Int {
            val me = c.dataSourceId.replace("-", "")
            val picked = chosen.values.map { it.dataSourceId.replace("-", "") }.toSet()
            val toPicked = c.links.count { it in picked && it != me } + chosen.values.count { me in it.links }
            val toNamed = c.links.count { it in named && it != me }
            return 2 * minOf(toPicked, 3) + minOf(toNamed, 2)
        }
        for (key in listOf(PROJECTS, NOTES, TASKS, AREAS, RESOURCES, GOALS)) {
            val def = def(key)
            val areas = chosen[AREAS]
            val best = cands
                .filter { c -> chosen.values.none { Brain.sameId(it.dataSourceId, c.dataSourceId) } || (key == RESOURCES && areas === c) }
                .map { c ->
                    var name = nameScore(def, c.title)
                    if ((key == AREAS || key == RESOURCES) && isCombined(c)) name = maxOf(name, 3)
                    if (key == RESOURCES && areas === c) name += 3
                    c to if (name == 0) 0 else name * 2 + linkScore(c)
                }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }?.first
            if (best != null) chosen[key] = best
        }
        return chosen
    }

    /** Other names the same value may have in someone's template. */
    private val SYNONYMS = mapOf(
        "Active" to listOf("In progress", "Doing", "Ongoing", "Current", "Not started"),
        "On hold" to listOf("Someday", "Paused", "Backlog", "Later", "Not started"),
        "Done" to listOf("Complete", "Completed", "Finished"),
        "Archived" to listOf("Archive"),
        "Achieved" to listOf("Done", "Complete", "Completed"),
        "Dropped" to listOf("Abandoned", "Cancelled", "Canceled", "Archived"),
        TaskStatus.INBOX to listOf("To do", "To-do", "Todo", "Not started", "Next action"),
        TaskStatus.NEXT to listOf("Next", "Next actions", "To do", "To-do", "Todo", "Not started"),
        TaskStatus.WAITING to listOf("Waiting", "Waiting on", "Delegated", "Blocked", "Not started"),
        TaskStatus.SOMEDAY to listOf("Someday", "Maybe", "Later", "Backlog", "Not started"),
        "Idea" to listOf("Ideas", "Thought", "Thoughts", "Note"),
        "Action" to listOf("Task", "Thought", "Thoughts", "Idea"),
        "Reference" to listOf("Resource", "Resources", "References"),
        "Journal" to listOf("Journal entry", "Diary", "Log"),
        "Meeting" to listOf("Meetings", "Meeting notes", "Thought", "Thoughts", "Log"),
        "Question" to listOf("Questions", "Thought", "Thoughts"),
        "Area" to listOf("Areas", "Area of responsibility"),
        "Resource" to listOf("Resources", "Topic"),
        "Filed" to emptyList(),
        "Inbox" to emptyList(),
    )

    private fun optKey(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** The user's own option for [value] (e.g. "Next action" -> "Not started"), or null. Never invents one. */
    fun pick(value: String?, options: List<String>): String? {
        if (value == null) return null
        for (want in listOf(value) + SYNONYMS[value].orEmpty()) {
            val k = optKey(want)
            options.firstOrNull { optKey(it) == k }?.let { return it }
        }
        return null
    }

    /** Back from the user's option to one of [ours] ("Someday" -> "On hold"). */
    fun unpick(option: String?, ours: List<String>): String? =
        if (option.isNullOrBlank()) null else ours.firstOrNull { pick(it, listOf(option)) != null }

    /** JSON for a new column. [targetSource] = the linked data source (relations). */
    fun propSchema(p: PropDef, targetSource: String? = null, twoWay: Boolean = true): JSONObject = when (p.type) {
        "select" -> JSONObject().put(
            "select",
            JSONObject().put(
                "options",
                JSONArray(p.options.mapIndexed { i, o -> JSONObject().put("name", o).put("color", COLORS[i % COLORS.size]) }),
            ),
        )
        "relation" -> {
            val r = JSONObject().put("data_source_id", targetSource)
            if (twoWay && p.synced != null) {
                r.put("type", "dual_property").put("dual_property", JSONObject().put("synced_property_name", p.synced))
            } else {
                r.put("type", "single_property").put("single_property", JSONObject())
            }
            JSONObject().put("relation", r)
        }
        else -> JSONObject().put(p.type, JSONObject())
    }
}

/** A column as it exists in the user's Notion database. */
class PropInfo(val name: String, val type: String, val options: List<String>) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("type", type).put("options", JSONArray(options))

    companion object {
        fun fromJson(j: JSONObject) = PropInfo(
            j.getString("name"), j.getString("type"),
            j.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        )
    }
}

/** One of the six databases: where it is and what its columns are really called. */
class DbInfo(
    val key: String,
    val databaseId: String,
    val dataSourceId: String,
    val title: String,
    val titleProp: String,
    /** Pocket Pilot's column name -> the actual column. */
    val props: Map<String, PropInfo>,
    /** Areas and Resources share this database, told apart by its Type column. */
    val combined: Boolean = false,
    /** Created by Pocket Pilot (so it uses Pocket Pilot's option names). */
    val ours: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("key", key).put("databaseId", databaseId).put("dataSourceId", dataSourceId)
        .put("title", title).put("titleProp", titleProp).put("combined", combined).put("ours", ours)
        .put("props", JSONObject().also { o -> props.forEach { (k, v) -> o.put(k, v.toJson()) } })

    companion object {
        fun fromJson(j: JSONObject): DbInfo {
            val p = j.getJSONObject("props")
            return DbInfo(
                j.getString("key"), j.getString("databaseId"), j.getString("dataSourceId"),
                j.optString("title"), j.getString("titleProp"),
                p.keys().asSequence().associateWith { PropInfo.fromJson(p.getJSONObject(it)) },
                j.optBoolean("combined"), j.optBoolean("ours"),
            )
        }
    }
}

/** The second brain's databases in Notion, cached on the phone. */
class BrainMap(val rootPageId: String, val dbs: Map<String, DbInfo>, val report: List<String>) {
    fun db(key: String): DbInfo? = dbs[key]

    /** Changes when a different set of databases is used (then everything is uploaded again). */
    val identity: String get() = dbs[Para.NOTES]?.dataSourceId?.replace("-", "") ?: rootPageId

    fun toJson(): JSONObject = JSONObject()
        .put("rootPageId", rootPageId)
        .put("dbs", JSONObject().also { o -> dbs.forEach { (k, v) -> o.put(k, v.toJson()) } })
        .put("report", JSONArray(report))

    companion object {
        fun fromJson(j: JSONObject): BrainMap {
            val d = j.getJSONObject("dbs")
            return BrainMap(
                j.getString("rootPageId"),
                d.keys().asSequence().associateWith { DbInfo.fromJson(d.getJSONObject(it)) },
                j.optJSONArray("report")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            )
        }

        /**
         * Finds Pocket Pilot's columns among a data source's [properties] (by name or
         * alias, with a compatible type; relations must point at the right database).
         * Returns the matches and the columns still missing.
         */
        fun matchProps(
            def: DbDef,
            properties: JSONObject,
            sources: Map<String, String>,
        ): Pair<Map<String, PropInfo>, List<PropDef>> {
            val found = LinkedHashMap<String, PropInfo>()
            val missing = mutableListOf<PropDef>()
            val existing = properties.keys().asSequence().map { it to properties.getJSONObject(it) }.toList()
            for (p in def.props) {
                val names = (listOf(p.name) + p.aliases).map { it.lowercase() }
                val hit = existing.firstOrNull { (n, j) ->
                    val type = j.optString("type")
                    n.lowercase() in names && compatible(p, type, j, sources)
                } ?: existing.firstOrNull { (n, j) ->
                    // Our own column added under a different name earlier.
                    n.equals("${p.name} (PARA)", ignoreCase = true) && compatible(p, j.optString("type"), j, sources)
                }
                    ?: if (p.name == "Status") existing.firstOrNull { (_, j) -> j.optString("type") == "status" } else null
                if (hit != null) found[p.name] = info(hit.first, hit.second) else missing += p
            }
            // Areas and Resources in one database: its one relation column serves both.
            for (p in missing.toList()) {
                if (p.type != "relation") continue
                val twin = def.props.firstOrNull { o ->
                    o !== p && o.type == "relation" && o.name in found && Brain.sameId(sources[o.target], sources[p.target])
                } ?: continue
                found[p.name] = found.getValue(twin.name)
                missing -= p
            }
            return found to missing
        }

        private fun compatible(p: PropDef, type: String, j: JSONObject, sources: Map<String, String>): Boolean = when (p.type) {
            "select" -> type == "select" || type == "status"
            "relation" -> type == "relation" &&
                Brain.sameId(j.optJSONObject("relation")?.optString("data_source_id"), sources[p.target])
            else -> type == p.type
        }

        fun info(name: String, j: JSONObject): PropInfo {
            val type = j.optString("type")
            val opts = j.optJSONObject(type)?.optJSONArray("options")
            return PropInfo(name, type, opts?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("name") } } ?: emptyList())
        }

        fun titleOf(properties: JSONObject): String? =
            properties.keys().asSequence().firstOrNull { properties.getJSONObject(it).optString("type") == "title" }
    }
}

/** Writes property values using the real column names and types. */
class PropsBuilder(private val db: DbInfo) {
    val json = JSONObject()

    fun title(v: String) = apply { json.put(db.titleProp, JSONObject().put("title", Notion.text(v.take(1900)))) }

    fun text(prop: String, v: String?) = apply {
        val p = db.props[prop] ?: return@apply
        json.put(p.name, JSONObject().put("rich_text", if (v.isNullOrBlank()) JSONArray() else Notion.text(v.take(1900))))
    }

    /** Uses only the column's existing options (mapped, e.g. "Next action" -> "Not started"); never adds one. */
    fun select(prop: String, v: String?) = apply {
        val p = db.props[prop] ?: return@apply
        val name = Para.pick(v, p.options)
        if (p.type == "status") {
            if (name != null) json.put(p.name, JSONObject().put("status", JSONObject().put("name", name)))
        } else if (name != null || v == null) {
            json.put(p.name, JSONObject().put("select", if (name == null) JSONObject.NULL else JSONObject().put("name", name)))
        }
    }

    fun date(prop: String, v: String?) = apply {
        val p = db.props[prop] ?: return@apply
        json.put(p.name, JSONObject().put("date", if (v == null) JSONObject.NULL else JSONObject().put("start", v)))
    }

    /** Two of our relations may share one column (Area + Resource in a combined database): ids are merged. */
    fun relation(prop: String, ids: List<String>) = apply {
        val p = db.props[prop] ?: return@apply
        val before = json.optJSONObject(p.name)?.optJSONArray("relation")
        val all = (before?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } } ?: emptyList()) + ids
        json.put(p.name, JSONObject().put("relation", JSONArray(all.distinct().take(100).map { JSONObject().put("id", it) })))
    }

    fun checkbox(prop: String, v: Boolean) = apply {
        val p = db.props[prop] ?: return@apply
        json.put(p.name, JSONObject().put("checkbox", v))
    }
}

class SecondBrain(private val notion: Notion, val map: BrainMap) {
    companion object {
        /**
         * Finds the user's PARA databases anywhere the token can see. If [rootInput]
         * (a page link) is given, databases that weren't found are created there.
         * [log] gets one line per step for the activity log.
         */
        fun connect(notion: Notion, rootInput: String?, log: (String) -> Unit = {}): BrainMap {
            val root = rootInput?.trim()?.ifEmpty { null }?.let {
                Notion.parseId(it) ?: throw Exception("That doesn't look like a Notion page link")
            }
            val cands = notion.searchDataSources().mapNotNull { Candidate.of(it) }.toMutableList()
            if (root != null) {
                notion.page(root) // fails early with a clear message if it can't be seen
                for ((dbId, _) in notion.childDatabases(root)) {
                    if (cands.none { Brain.sameId(it.databaseId, dbId) }) {
                        Candidate.of(notion.dataSource(notion.dataSourceOf(dbId)))?.let { cands += it }
                    }
                }
            }
            log("Notion: ${cands.size} databases visible")
            val chosen = Para.choose(cands)
            val dbIds = LinkedHashMap<String, Pair<String, String>>() // key -> (database id, data source id)
            val status = LinkedHashMap<String, String>()
            val created = mutableSetOf<String>()
            chosen.forEach { (k, c) -> dbIds[k] = c.databaseId to c.dataSourceId; status[k] = "using \"${c.title}\"" }
            if (chosen[Para.AREAS] != null && chosen[Para.AREAS] === chosen[Para.RESOURCES]) {
                status[Para.AREAS] += " (Type = Area)"
                status[Para.RESOURCES] += " (Type = Resource)"
            }
            // Missing databases: created under the page if one was given, otherwise kept on the phone.
            for (def in Para.DBS) {
                if (def.key in dbIds) continue
                if (root == null) {
                    status[def.key] = "not found, kept on the phone"
                    continue
                }
                val props = JSONObject().put("Name", JSONObject().put("title", JSONObject()))
                def.props.filter { it.type != "relation" && !it.optional }.forEach { props.put(it.name, Para.propSchema(it)) }
                dbIds[def.key] = notion.createDatabase(root, def.title, props)
                created += def.key
                status[def.key] = "created"
            }
            if (Para.NOTES !in dbIds) {
                throw Exception(
                    "No Notes database found. Check the token can see your PARA databases, or add a page link to create them there.",
                )
            }
            val sources = dbIds.mapValues { it.value.second }
            // Relations and columns only for databases Pocket Pilot created; the user's own stay as they are.
            for (key in created) {
                val def = Para.def(key)
                val ds = sources.getValue(key)
                val (_, missing) = BrainMap.matchProps(def, notion.dataSource(ds).getJSONObject("properties"), sources)
                for (p in missing.filter { !it.optional && (it.target == null || it.target in sources) }) {
                    val target = p.target?.let { sources[it] }
                    val twoWay = p.target in created
                    try {
                        notion.updateDataSource(ds, JSONObject().put(p.name, Para.propSchema(p, target, twoWay)))
                    } catch (e: NotionException) {
                        if (p.type != "relation" || !twoWay) throw e
                        notion.updateDataSource(ds, JSONObject().put(p.name, Para.propSchema(p, target, twoWay = false)))
                    }
                }
            }
            // Read the final layout.
            val dbs = LinkedHashMap<String, DbInfo>()
            val combined = dbIds[Para.AREAS] != null && dbIds[Para.AREAS] == dbIds[Para.RESOURCES]
            for (def in Para.DBS) {
                val (dbId, ds) = dbIds[def.key] ?: continue
                val j = notion.dataSource(ds)
                val props = j.getJSONObject("properties")
                val (found, missing) = BrainMap.matchProps(def, props, sources)
                val title = Notion.plain(j.optJSONArray("title")).ifEmpty { def.title }
                val skipped = missing.filter { !it.optional }.map { it.name }
                if (skipped.isNotEmpty() && def.key !in created) status[def.key] += "; no column for ${skipped.joinToString(", ")} (kept in the page or on the phone)"
                log("${def.title}: ${status[def.key]}")
                dbs[def.key] = DbInfo(
                    def.key, dbId, ds, title, BrainMap.titleOf(props) ?: "Name", found,
                    combined = combined && (def.key == Para.AREAS || def.key == Para.RESOURCES),
                    ours = def.key in created,
                )
            }
            Para.DBS.filter { it.key !in dbs }.forEach { log("${it.title}: ${status[it.key]}") }
            return BrainMap(root ?: "", dbs, Para.DBS.map { "${it.title}: ${status[it.key]}" })
        }

        /**
         * Re-reads the columns and options of the databases in use, so renamed
         * columns or options in Notion are picked up without setting up again.
         */
        fun refresh(notion: Notion, map: BrainMap): BrainMap {
            val sources = map.dbs.mapValues { it.value.dataSourceId }
            val dbs = map.dbs.mapValues { (key, db) ->
                val j = notion.dataSource(db.dataSourceId)
                val props = j.getJSONObject("properties")
                val (found, _) = BrainMap.matchProps(Para.def(key), props, sources)
                DbInfo(
                    key, db.databaseId, db.dataSourceId, Notion.plain(j.optJSONArray("title")).ifEmpty { db.title },
                    BrainMap.titleOf(props) ?: db.titleProp, found, db.combined, db.ours,
                )
            }
            return BrainMap(map.rootPageId, dbs, map.report)
        }

        private val DAY = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        /** The note's page content: summary, key points, the note, translation, original words. */
        fun noteBlocks(n: Note, tasks: List<Task>): List<JSONObject> {
            val out = mutableListOf<JSONObject>()
            if (n.inInbox && !n.suggestedPlace.isNullOrBlank()) out += Notion.callout("Not filed yet. Suggested: ${n.suggestedPlace}", "📥")
            if (n.summary.isNotBlank()) out += Notion.callout(n.summary, "💡")
            if (n.keyPoints.isNotEmpty()) {
                out += Notion.heading("Key points")
                n.keyPoints.take(20).forEach { out += Notion.bullet(it) }
            }
            if (tasks.isNotEmpty()) {
                out += Notion.heading("Actions")
                tasks.take(20).forEach { out += Notion.bullet("${it.title} (${it.status})") }
            }
            val body = n.body.ifBlank { n.transcript }
            if (body.isNotBlank()) {
                out += Notion.heading("Note")
                out += Notion.paragraphs(body, 40)
            }
            if (!n.translation.isNullOrBlank()) out += Notion.toggle("English translation", Notion.paragraphs(n.translation!!, 60))
            if (n.transcript.isNotBlank() && n.transcript.trim() != body.trim()) {
                out += Notion.toggle("Original transcript", Notion.paragraphs(n.transcript, 60).ifEmpty { listOf(Notion.paragraph(n.transcript)) })
            }
            return out.take(100)
        }

        fun languageName(code: String?) = when (code) {
            "ne" -> "Nepali"
            "mixed" -> "Mixed"
            "en" -> "English"
            else -> null
        }

        /** Notion properties for a note. */
        fun noteProps(db: DbInfo, n: Note, brain: Brain, notionIdOfNote: (String) -> String?): JSONObject {
            val place = brain.item(n.placeId)
            fun rel(kind: String) = listOfNotNull(place?.takeIf { it.kind == kind }?.notionId)
            return PropsBuilder(db)
                .title(n.title.ifBlank { Note.quickTitle(n.transcript) })
                .select("Kind", n.kind)
                .relation("Project", rel(Kind.PROJECT))
                .relation("Area", rel(Kind.AREA))
                .relation("Resource", rel(Kind.RESOURCE))
                .relation("Related", n.relatedIds.mapNotNull(notionIdOfNote))
                .select("Filed", if (n.inInbox) "Inbox" else "Filed")
                .text("Suggested place", if (n.inInbox) n.suggestedPlace else null)
                .text("Summary", n.summary)
                .select("Language", languageName(n.language))
                .date("Captured", DAY.format(Date(n.recordedAt ?: n.createdAt)))
                .checkbox("Archived", n.archived)
                .json
        }

        /** What the Tasks database may have no column for (GTD status, who it waits on). */
        fun taskBlocks(db: DbInfo, t: Task): List<JSONObject> {
            val out = mutableListOf<JSONObject>()
            val status = db.props["Status"]
            if (status == null || Para.pick(t.status, status.options)?.equals(t.status, ignoreCase = true) != true) {
                out += Notion.paragraph("GTD: ${t.status}")
            }
            if (!t.waitingOn.isNullOrBlank() && db.props["Waiting on"] == null) out += Notion.paragraph("Waiting on: ${t.waitingOn}")
            return out
        }

        fun taskProps(db: DbInfo, t: Task, brain: Brain, noteNotionId: String?): JSONObject = PropsBuilder(db)
            .title(t.title)
            .select("Status", t.status)
            .date("Due", t.due)
            .text("Waiting on", t.waitingOn)
            .relation("Project", listOfNotNull(brain.item(t.projectId)?.notionId))
            .relation("Area", listOfNotNull(brain.item(t.areaId)?.notionId))
            .relation("Note", listOfNotNull(noteNotionId))
            .json

        fun itemProps(db: DbInfo, it: Item, brain: Brain): JSONObject {
            val b = PropsBuilder(db).title(it.name)
            // An Archive checkbox (Thomas Frank) holds "Archived"; the status column keeps its last value.
            val archived = it.status == "Archived"
            if (db.props["Archived"] != null) {
                b.checkbox("Archived", archived)
                if (!archived) b.select("Status", it.status)
            } else {
                b.select("Status", it.status)
            }
            if (db.combined) b.select("Type", Kind.label(it.kind))
            when (it.kind) {
                Kind.AREA -> b.text("Description", it.description)
                Kind.GOAL -> b.relation("Area", listOfNotNull(brain.item(it.areaId)?.notionId)).date("Target date", it.deadline)
                Kind.PROJECT -> b.relation("Goal", listOfNotNull(brain.item(it.goalId)?.notionId))
                    .relation("Area", listOfNotNull(brain.item(it.areaId)?.notionId))
                    .date("Deadline", it.deadline).text("Outcome", it.description)
                else -> b.relation("Area", listOfNotNull(brain.item(it.areaId)?.notionId)).text("Description", it.description)
            }
            return b.json
        }

        /** In a combined Areas/Resources database: which one a row is (by its Type), or null. */
        fun kindOfRow(db: DbInfo, page: JSONObject): String? {
            val p = db.props["Type"] ?: return null
            val v = page.optJSONObject("properties")?.optJSONObject(p.name)
            val option = (v?.optJSONObject("select") ?: v?.optJSONObject("status"))?.optString("name")
            return when (Para.unpick(option, listOf("Area", "Resource"))) {
                "Area" -> Kind.AREA
                "Resource" -> Kind.RESOURCE
                else -> null
            }
        }

        /** Reads an Area/Goal/Project/Resource row. */
        fun remoteItem(db: DbInfo, page: JSONObject, kind: String = Kind.ALL.first { Para.dbOf(it) == db.key }): RemoteItem? {
            val props = page.optJSONObject("properties") ?: return null
            val name = Notion.plain(props.optJSONObject(db.titleProp)?.optJSONArray("title")).trim()
            if (name.isEmpty()) return null
            fun v(prop: String): JSONObject? = db.props[prop]?.let { props.optJSONObject(it.name) }
            fun firstRel(prop: String) = v(prop)?.optJSONArray("relation")?.optJSONObject(0)?.optString("id")?.ifEmpty { null }
            fun text(prop: String) = Notion.plain(v(prop)?.optJSONArray("rich_text"))
            fun date(prop: String) = v(prop)?.optJSONObject("date")?.optString("start")?.ifEmpty { null }
            val option = v("Status")?.let { s -> (s.optJSONObject("select") ?: s.optJSONObject("status"))?.optString("name") }
            val ours = Kind.statuses(kind)
            val st = if (v("Archived")?.optBoolean("checkbox") == true) {
                if ("Archived" in ours) "Archived" else ours.last()
            } else {
                Para.unpick(option, ours) ?: if (db.props["Status"] == null) "Active" else null
            }
            return when (Para.dbOf(kind)) {
                Para.AREAS -> RemoteItem(page.getString("id"), name, st, description = text("Description"))
                Para.GOALS -> RemoteItem(page.getString("id"), name, st, areaNotionId = firstRel("Area"), deadline = date("Target date"))
                Para.PROJECTS -> RemoteItem(
                    page.getString("id"), name, st, firstRel("Area"), firstRel("Goal"), text("Outcome"), date("Deadline"),
                )
                else -> RemoteItem(page.getString("id"), name, st, areaNotionId = firstRel("Area"), description = text("Description"))
            }
        }
    }

    /** Pulls Areas, Goals, Projects and Resources into the phone's brain. */
    fun pullItems(brain: Brain) {
        // Areas and goals first so projects can link to them.
        val cache = HashMap<String, List<JSONObject>>()
        for (kind in Kind.ALL) {
            val db = map.db(Para.dbOf(kind)) ?: continue // e.g. no Goals database: goals stay on the phone
            val pages = cache.getOrPut(db.dataSourceId) { notion.queryAll(db.dataSourceId) }
            val rows = pages.filter { !db.combined || kindOfRow(db, it) == kind }.mapNotNull { remoteItem(db, it, kind) }
            brain.mergeFromNotion(kind, rows)
        }
    }

    fun pushItem(it: Item, brain: Brain) {
        // Linked items must exist in Notion first.
        listOfNotNull(brain.item(it.areaId), brain.item(it.goalId)).filter { l -> l.notionId == null }.forEach { l -> pushItem(l, brain) }
        val db = map.db(Para.dbOf(it.kind))
        if (db == null) { // no such database in Notion: it lives on the phone only
            it.dirty = false
            brain.save()
            return
        }
        val props = itemProps(db, it, brain)
        if (it.notionId == null) {
            it.notionId = notion.createPage(db.dataSourceId, props).getString("id")
        } else {
            notion.updatePage(it.notionId!!, props)
        }
        it.dirty = false
        brain.save()
    }

    /** Creates or updates a note's page; returns its URL. */
    fun pushNote(n: Note, brain: Brain, notionIdOfNote: (String) -> String?): String? {
        val db = map.db(Para.NOTES) ?: return null
        brain.item(n.placeId)?.takeIf { it.notionId == null }?.let { pushItem(it, brain) }
        val props = noteProps(db, n, brain, notionIdOfNote)
        val page = if (n.notionPageId == null) {
            notion.createPage(db.dataSourceId, props, noteBlocks(n, brain.tasksOf(n.id)))
        } else {
            notion.updatePage(n.notionPageId!!, props)
        }
        n.notionPageId = page.getString("id")
        return page.optString("url").ifEmpty { null }
    }

    fun pushTask(t: Task, brain: Brain, noteNotionId: String?) {
        listOfNotNull(brain.item(t.projectId), brain.item(t.areaId)).filter { it.notionId == null }.forEach { pushItem(it, brain) }
        val db = map.db(Para.TASKS)
        if (db == null) {
            t.dirty = false
            brain.save()
            return
        }
        val props = taskProps(db, t, brain, noteNotionId)
        if (t.notionId == null) {
            t.notionId = notion.createPage(db.dataSourceId, props, taskBlocks(db, t)).getString("id")
        } else {
            notion.updatePage(t.notionId!!, props)
        }
        t.dirty = false
        brain.save()
    }

    fun trash(pageId: String) {
        try {
            notion.trashPage(pageId)
        } catch (e: NotionException) {
            if (e.status != 404) throw e // already gone
        }
    }
}
