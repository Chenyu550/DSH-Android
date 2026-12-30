package io.github.jackwener.dsh.core.extensions

import io.github.jackwener.dsh.core.engine.RpcJson
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

// ---- plugin panels (#103, ENGINE-CONTRACT §2.9) --------------------------------------------------
//
// A plugin declares pages at run time (engine service `androidPanel`); the app lists them
// (`android/ext/page/list`), opens one (`page/open` → first frame, then `android.ext.page` pushes),
// closes it and sends actions (`android/ext/action`). A frame is a whole tree of a closed node set;
// the engine already bounds it, the app bounds it again ([PanelTree.LIMITS]) and draws only what it knows.

/** A plugin page as `android/ext/page/list` lists it. [entry]: where the app offers it. */
@Serializable
data class PanelPage(
    val id: String,
    val plugin: String = "",
    val title: LocalizedText = LocalizedText(emptyMap()),
    val icon: String? = null,
    val entry: String = ENTRY_DETAIL,
) {
    val displayTitle: String get() = title.get().ifBlank { id.substringAfterLast('.') }

    companion object {
        /** An 打开面板 row on the plugin's detail page. */
        const val ENTRY_DETAIL = "plugin-detail"
        /** A row in the conversation drawer's 插件面板 group (and on the detail page). */
        const val ENTRY_SIDEBAR = "sidebar"
        /** Reached only from another page's link. */
        const val ENTRY_NONE = "none"

        /** The list, entry by entry: one the app cannot read is left out, not the whole list. */
        fun listOf(result: JsonElement): List<PanelPage> =
            ((result as? JsonObject)?.get("pages") as? JsonArray).orEmpty().mapNotNull { el ->
                runCatching { RpcJson.decodeFromJsonElement(serializer(), el) }.getOrNull()?.takeIf { it.id.isNotBlank() }
            }
    }
}

/** What a control sends back: [event] with the handler's own [value] (buttons, list items) or the control's. */
data class PanelHandler(val event: String, val value: JsonElement? = null)

enum class PanelTextStyle { Title, Body, Caption }
enum class PanelButtonVariant { Primary, Secondary, Danger, Ghost }

/** The closed node set; anything else is [Unsupported] (shown as "unsupported: <type>"). */
sealed interface PanelNode {
    data class Column(val children: List<PanelNode>) : PanelNode
    data class Row(val children: List<PanelNode>) : PanelNode
    data class Card(val title: String?, val children: List<PanelNode>) : PanelNode
    data class Text(val text: String, val style: PanelTextStyle = PanelTextStyle.Body) : PanelNode
    data class Markdown(val markdown: String) : PanelNode
    /** [url]: http(s), `file:` or an absolute path; [attachment]: a dsh attachment id (`sha256:…`). */
    data class Image(val url: String?, val attachment: String?, val alt: String?, val width: Int = 0, val height: Int = 0) : PanelNode
    /** [page]: a page to open on tap (the app navigates itself); [onClick]: an action instead / as well. */
    data class ListItem(val id: String?, val title: String, val subtitle: String?, val trailing: String?, val onClick: PanelHandler?, val page: String?, val enabled: Boolean = true) : PanelNode
    data class Switch(val id: String?, val title: String?, val subtitle: String?, val checked: Boolean, val onChange: PanelHandler?, val enabled: Boolean = true) : PanelNode
    /** A [secret] input never carries its value back; [filled] says one is set. */
    data class Input(val id: String?, val title: String?, val placeholder: String?, val value: String, val secret: Boolean, val filled: Boolean,
                     val multiline: Boolean, val onChange: PanelHandler?, val enabled: Boolean = true) : PanelNode
    data class Choice(val id: String?, val title: String?, val options: List<Option>, val selected: List<String>, val multiple: Boolean,
                      val onChange: PanelHandler?, val enabled: Boolean = true) : PanelNode {
        data class Option(val value: String, val label: String)
    }
    data class Button(val id: String?, val text: String, val variant: PanelButtonVariant, val onClick: PanelHandler?, val enabled: Boolean = true) : PanelNode
    /** [value] 0..1, null = indeterminate. */
    data class Progress(val value: Float?, val text: String?) : PanelNode
    data class Unsupported(val type: String) : PanelNode
}

/** A parsed tree; [truncated]: the engine or the app cut it at [PanelTree.LIMITS]. */
data class ParsedPanel(val root: PanelNode?, val truncated: Boolean)

object PanelTree {
    data class Limits(val nodes: Int = 512, val depth: Int = 16, val text: Int = 8192, val options: Int = 64)
    val LIMITS = Limits()

    /**
     * The node tree of a frame, texts in [language]. Bounded like the engine bounds it (a newer or a
     * misbehaving engine never makes the screen unbounded): at most [Limits.nodes] nodes, containers below
     * [Limits.depth] show "…", texts at most [Limits.text] characters. Unknown types become [PanelNode.Unsupported],
     * a node without a type is dropped.
     */
    fun parse(tree: JsonElement?, language: String, limits: Limits = LIMITS): ParsedPanel {
        var count = 0
        var truncated = false
        fun cap(s: String) = if (s.length > limits.text) s.take(limits.text) else s
        fun text(el: JsonElement?): String? = when (el) {
            is JsonPrimitive -> el.takeIf { it.isString }?.content
            is JsonObject -> LocalizedTextSerializer.fromMap(el).takeIf { it.values.isNotEmpty() }?.get(language)
            else -> null
        }?.let(::cap)
        fun handler(el: JsonElement?): PanelHandler? = when (el) {
            is JsonPrimitive -> el.contentOrNull?.takeIf { el.isString && it.isNotEmpty() }?.let { PanelHandler(it) }
            is JsonObject -> (el["event"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
                ?.let { PanelHandler(it, el["value"]?.takeIf { v -> v !is JsonNull }) }
            else -> null
        }
        fun visit(el: JsonElement?, depth: Int): PanelNode? {
            val o = when (el) {
                is JsonObject -> el
                is JsonPrimitive -> if (el.isString) JsonObject(mapOf("type" to JsonPrimitive("Text"), "text" to el)) else return null
                else -> return null
            }
            val type = (o["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() } ?: return null
            if (count >= limits.nodes) { truncated = true; return null }
            count++
            fun s(k: String) = text(o[k])
            fun b(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
            val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false
            fun children(): List<PanelNode> {
                val kids = (o["children"] as? JsonArray).orEmpty()
                if (depth >= limits.depth) {
                    if (kids.isEmpty() || count >= limits.nodes) return emptyList()
                    count++
                    return listOf(PanelNode.Text("…", PanelTextStyle.Caption))
                }
                val out = ArrayList<PanelNode>()
                for (k in kids) {
                    visit(k, depth + 1)?.let(out::add)
                    if (truncated) break
                }
                return out
            }
            return when (type) {
                "Column" -> PanelNode.Column(children())
                "Row" -> PanelNode.Row(children())
                "Card" -> PanelNode.Card(s("title"), children())
                "Text" -> PanelNode.Text(s("text").orEmpty(), when ((o["style"] as? JsonPrimitive)?.contentOrNull) {
                    "title" -> PanelTextStyle.Title; "caption" -> PanelTextStyle.Caption; else -> PanelTextStyle.Body
                })
                "Markdown" -> PanelNode.Markdown(s("markdown") ?: s("text").orEmpty())
                "Image" -> {
                    val url = (o["url"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val attachment = (o["attachment"] as? JsonPrimitive)?.contentOrNull?.takeIf { ATTACHMENT.matches(it) }
                    val web = url?.takeIf { WEB.containsMatchIn(it) || it.startsWith("/") || it.startsWith("file://", ignoreCase = true) }
                    if (web == null && attachment == null) PanelNode.Text(s("alt") ?: "[image]", PanelTextStyle.Caption)
                    else PanelNode.Image(if (attachment == null) web else null, attachment, s("alt"),
                        (o["width"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0, (o["height"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0)
                }
                "ListItem" -> PanelNode.ListItem(id, s("title").orEmpty(), s("subtitle"), s("trailing"), handler(o["onClick"]),
                    (o["page"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }, enabled)
                "Switch" -> PanelNode.Switch(id, s("title"), s("subtitle"), b("checked"), handler(o["onChange"]), enabled)
                "Input" -> {
                    val secret = b("secret")
                    PanelNode.Input(id, s("title"), s("placeholder"), if (secret) "" else (o["value"] as? JsonPrimitive)?.contentOrNull?.let(::cap).orEmpty(),
                        secret, secret && b("filled"), b("multiline"), handler(o["onChange"]), enabled)
                }
                "Choice" -> {
                    val options = (o["options"] as? JsonArray).orEmpty().take(limits.options).mapNotNull { op ->
                        when (op) {
                            is JsonPrimitive -> op.contentOrNull?.takeIf { op.isString }?.let { PanelNode.Choice.Option(it, it) }
                            is JsonObject -> (op["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { v -> PanelNode.Choice.Option(v, text(op["label"]) ?: v) }
                            else -> null
                        }
                    }.distinctBy { it.value }
                    val values = options.map { it.value }.toSet()
                    val multiple = b("multiple")
                    val selected = when (val sel = o["selected"]) {
                        is JsonArray -> sel.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        is JsonPrimitive -> listOfNotNull(sel.contentOrNull)
                        else -> emptyList()
                    }.filter { it in values }.distinct().let { if (multiple) it else it.take(1) }
                    PanelNode.Choice(id, s("title"), options, selected, multiple, handler(o["onChange"]), enabled)
                }
                "Button" -> PanelNode.Button(id, s("text") ?: s("title").orEmpty(), when ((o["variant"] as? JsonPrimitive)?.contentOrNull) {
                    "secondary" -> PanelButtonVariant.Secondary; "danger" -> PanelButtonVariant.Danger; "ghost" -> PanelButtonVariant.Ghost; else -> PanelButtonVariant.Primary
                }, handler(o["onClick"]), enabled)
                "Progress" -> PanelNode.Progress((o["value"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { !b("indeterminate") && it.isFinite() }
                    ?.toFloat()?.coerceIn(0f, 1f), s("text"))
                else -> PanelNode.Unsupported(type.take(64))
            }
        }
        val root = visit(tree, 1)
        return ParsedPanel(root, truncated)
    }

    private val ATTACHMENT = Regex("sha256:[a-f0-9]{64}")
    private val WEB = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
}

/**
 * One `android.ext.page` push or `page/open` answer: a tree, an [error] (the plugin's render failed), or
 * [gone] (the plugin stopped). [revision] grows per page within one engine process.
 */
data class PanelFrame(
    val pageId: String,
    val revision: Long,
    val root: PanelNode? = null,
    val truncated: Boolean = false,
    val error: UserError? = null,
    val gone: Boolean = false,
) {
    companion object {
        /** [o] as a frame; null when it names no page. A `{error}` without a revision (unknown page) is [gone]. */
        fun of(o: JsonObject, language: String, pageId: String? = null): PanelFrame? {
            val id = (o["pageId"] as? JsonPrimitive)?.contentOrNull ?: pageId ?: return null
            val revision = (o["revision"] as? JsonPrimitive)?.longOrNull
            val error = (o["error"] as? JsonObject)?.let { runCatching { RpcJson.decodeFromJsonElement(UserError.serializer(), it) }.getOrNull() }
            if (revision == null) return PanelFrame(id, 0, error = error, gone = error?.code == UNKNOWN_PAGE || error == null)
            if ((o["gone"] as? JsonPrimitive)?.booleanOrNull == true) return PanelFrame(id, revision, gone = true)
            if (error != null || o["tree"] == null) return PanelFrame(id, revision, error = error ?: UserError("panel-failed"))
            val parsed = PanelTree.parse(o["tree"], language)
            if (parsed.root == null) return PanelFrame(id, revision, error = UserError("panel-failed"))
            return PanelFrame(id, revision, parsed.root, parsed.truncated || (o["truncated"] as? JsonPrimitive)?.booleanOrNull == true)
        }

        const val UNKNOWN_PAGE = "panel-unknown-page"
    }
}

/**
 * Which frames a page shows: within one engine generation only a newer revision than the one on screen
 * (a push and the `page/open` answer can cross); a new generation (the engine restarted) starts over.
 */
class PanelRevisions {
    private var generation = -1
    private var revision = -1L

    fun accept(frame: PanelFrame, generation: Int): Boolean {
        if (generation != this.generation) { this.generation = generation; revision = -1 }
        if (frame.revision <= revision) return false
        revision = frame.revision
        return true
    }

    fun reset() { generation = -1; revision = -1 }
}

/**
 * The app's view of the running engine's panel pages: the list (kept across app starts, so the drawer
 * shows them before the engine runs) and the frames the engine pushes, for whichever screen has that page open.
 */
class PanelStore(private val client: ExtensionsClient, private val cache: File? = null) {
    private val _pages = MutableStateFlow(cache?.let(::readCache).orEmpty())
    val pages: StateFlow<List<PanelPage>> = _pages.asStateFlow()
    private val _frames = MutableSharedFlow<JsonObject>(extraBufferCapacity = 64)
    /** `android.ext.page` notifications (raw; the screen parses its own page's in its language). */
    val frames: SharedFlow<JsonObject> = _frames.asSharedFlow()

    /** Asks the engine (it is running); keeps the last list when it cannot say. */
    suspend fun refresh(): List<PanelPage>? = runCatching { client.panelPages() }.getOrNull()?.also(::set)

    fun onNotification(method: String, params: JsonObject) {
        when (method) {
            ExtMethods.N_PAGE -> _frames.tryEmit(params)
            ExtMethods.N_PAGES -> set(PanelPage.listOf(params))
        }
    }

    private fun set(pages: List<PanelPage>) {
        if (pages == _pages.value) return
        _pages.value = pages
        cache?.let { f ->
            runCatching {
                val tmp = File(f.path + ".tmp")
                tmp.writeText(RpcJson.encodeToString(ListSerializer(PanelPage.serializer()), pages))
                tmp.renameTo(f)
            }
        }
    }

    private fun readCache(f: File): List<PanelPage>? =
        runCatching { RpcJson.decodeFromString(ListSerializer(PanelPage.serializer()), f.readText()) }.getOrNull()
}
