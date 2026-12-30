package io.github.jackwener.dsh.core.capability

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Cards of the engine's own tools (docs/RESULT-CARDS.md §1, §5), derived on the phone from a finished call's
 * arguments, model-facing result text and dsh's presentation `meta`: nothing is stored and nothing reaches
 * the model. Pure, so a remote conversation (#51) and an old log get them too. `bash` gets none (its
 * terminal view stays); a tool without a rule gets none (the plain tool row).
 */
object CardDerivers {
    fun derive(name: String, args: JsonObject?, result: String?, meta: JsonElement?): Card? = runCatching {
        when (name) {
            "web_search" -> webSearch(args, result, meta as? JsonObject)
            "web_fetch" -> webFetch(args, result, meta as? JsonObject)
            "browser_read" -> browserRead(result)
            "write", "edit", "str_replace_editor" -> fileEdit(name, args, meta as? JsonObject)
            else -> null
        }
    }.getOrNull()

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /** Links come from the web or the model: only http(s) becomes something to open. */
    private fun web(url: String?) = url?.trim()?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }

    /** dsh's tool-web: `meta.sources` [{url, title?, snippet?}]; older logs only have the text's `- [title](url) — snippet` lines. */
    private fun webSearch(args: JsonObject?, result: String?, meta: JsonObject?): Card? {
        val queries = (args?.get("queries") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull(args?.str("query"))
        val sources: List<Pair<String, String?>> = (meta?.get("sources") as? JsonArray)?.mapNotNull { s ->
            val o = s as? JsonObject ?: return@mapNotNull null
            val url = web(o.str("url")) ?: return@mapNotNull null
            url to o.str("title")
        } ?: SOURCE_LINE.findAll(result.orEmpty()).map { it.groupValues[2] to it.groupValues[1].takeIf { t -> t != it.groupValues[2] } }.toList()
        if (sources.isEmpty()) return null
        return Card.Items(queries.joinToString(", ").ifBlank { "web_search" }, sources.map { (url, title) ->
            Card.Item(title ?: domainOf(url), domainOf(url), CardAction.Open(url))
        })
    }

    /** `Fetched <url> (HTTP <status>)`, dsh's untrusted-content notice, then the page as markdown. */
    private fun webFetch(args: JsonObject?, result: String?, meta: JsonObject?): Card? {
        val url = web(meta?.str("url") ?: args?.str("url")) ?: return null
        val body = result.orEmpty().lineSequence().drop(1).filterNot { it.startsWith(UNTRUSTED_NOTICE) }.toList()
        return link(url, body)
    }

    /** `URL: …`, `Title: …`, then the page text (BrowserTools.READ_JS). */
    private fun browserRead(result: String?): Card? {
        val lines = result.orEmpty().lines()
        val url = web(lines.firstOrNull { it.startsWith("URL: ") }?.removePrefix("URL: ")) ?: return null
        val title = lines.firstOrNull { it.startsWith("Title: ") }?.removePrefix("Title: ")?.trim()
        val text = lines.dropWhile { !it.startsWith("Title: ") }.drop(1).takeWhile { it != "--- interactive ---" }
        return (link(url, text) as Card.Link).let { if (!title.isNullOrBlank()) it.copy(title = title) else it }
    }

    private fun link(url: String, body: List<String>): Card {
        val heading = body.firstOrNull { HEADING.matches(it) }?.let { HEADING.find(it)!!.groupValues[1].trim() }
        val summary = body.map { it.trim() }.firstOrNull { it.length >= 20 && !it.startsWith("#") && !it.startsWith("![") && !it.startsWith("|") && !it.startsWith("```") }
            ?.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")?.replace(Regex("[*_`]"), "")?.let { if (it.length > SUMMARY_CHARS) it.take(SUMMARY_CHARS) + "…" else it }
        return Card.Link(url, heading, summary, listOf(CardAction.Open(url), CardAction.Copy(url)))
    }

    /** `meta`: {operation: create | update, path, diffs: [{oldText, newText}]} (dsh-tool-fs); detail is the lines added / removed. */
    private fun fileEdit(name: String, args: JsonObject?, meta: JsonObject?): Card? {
        val path = meta?.str("path") ?: args?.str("file_path") ?: args?.str("path") ?: return null
        val created = meta?.str("operation") == "create" || (name == "write" && meta == null) || (name == "str_replace_editor" && args?.str("command") == "create")
        if (name == "str_replace_editor" && args?.str("command") !in setOf("create", "str_replace", "insert")) return null
        var added = 0; var removed = 0
        val diffs = meta?.get("diffs") as? JsonArray
        diffs?.forEach { d ->
            val o = d as? JsonObject ?: return@forEach
            removed += lines(o.str("oldText")); added += lines(o.str("newText"))
        }
        if (diffs == null && !created) {
            removed = lines(args?.str("old_string") ?: args?.str("old_str")); added = lines(args?.str("new_string") ?: args?.str("new_str"))
        }
        if (created && added == 0) added = lines(args?.str("content") ?: args?.str("file_text"))
        val detail = when {
            added == 0 && removed == 0 -> null
            removed == 0 -> "+$added"
            else -> "+$added −$removed"
        }
        return Card.File(path.substringAfterLast('/'), path, created = created, detail = detail, actions = listOf(CardAction.Open(path), CardAction.Share(path = path)))
    }

    private fun lines(text: String?): Int = text?.takeIf { it.isNotEmpty() }?.trimEnd('\n')?.count { it == '\n' }?.plus(1) ?: 0

    private const val UNTRUSTED_NOTICE = "External web content follows."
    private const val SUMMARY_CHARS = 200
    private val SOURCE_LINE = Regex("^- \\[([^\\]]*)]\\((https?://[^)\\s]+)\\)", RegexOption.MULTILINE)
    private val HEADING = Regex("^#{1,3}\\s+(.+)$")
}
