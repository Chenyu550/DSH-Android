package io.github.jackwener.dsh.core.extensions

import io.github.jackwener.dsh.core.engine.RpcJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plugin panels (#103): tree parsing, limits, unknown types, frames and revision order. */
class PanelsTest {
    private fun json(s: String) = RpcJson.parseToJsonElement(s)
    private fun parse(s: String, lang: String = "en") = PanelTree.parse(json(s), lang)

    @Test fun parsesTheClosedNodeSet() {
        val p = parse("""
            {"type":"Column","children":[
              {"type":"Text","text":{"en":"Memory","zh":"记忆"},"style":"title"},
              {"type":"Card","title":"Engine","children":[
                {"type":"Text","text":"v0.5 · healthy","style":"caption"},
                {"type":"Button","id":"chk","text":"Check","variant":"secondary","onClick":{"event":"check-update"}}
              ]},
              {"type":"ListItem","id":"nav","title":"Docs","subtitle":"Active","trailing":"3","page":"dsh-mnemon.docs","onClick":"x"},
              {"type":"Switch","id":"sw","title":"Auto","checked":true,"onChange":"auto","enabled":false},
              {"type":"Input","id":"in","title":"Name","value":"bob","placeholder":"name","onChange":"name"},
              {"type":"Input","id":"key","value":"leak","secret":true,"filled":true,"onChange":"key"},
              {"type":"Choice","id":"c","options":["a",{"value":"b","label":{"en":"Bee","zh":"蜜蜂"}}],"selected":"b","onChange":"pick"},
              {"type":"Choice","id":"m","multiple":true,"options":["a","b","c"],"selected":["c","zz","a"],"onChange":"pick"},
              {"type":"Progress","value":0.47,"text":"tool 47%"},
              {"type":"Progress"},
              {"type":"Markdown","markdown":"**hi**"},
              {"type":"Image","url":"https://x.test/a.png","alt":"chart","width":640,"height":480},
              {"type":"Image","attachment":"sha256:${"a".repeat(64)}"},
              {"type":"Row","children":["plain",{"type":"Button","id":"r","text":"Refresh","onClick":{"event":"refresh","value":3}}]}
            ]}
        """, lang = "zh-CN")
        val root = p.root as PanelNode.Column
        assertFalse(p.truncated)
        val k = root.children
        assertEquals(PanelNode.Text("记忆", PanelTextStyle.Title), k[0])
        val card = k[1] as PanelNode.Card
        assertEquals("Engine", card.title)
        assertEquals(PanelNode.Button("chk", "Check", PanelButtonVariant.Secondary, PanelHandler("check-update")), card.children[1])
        assertEquals(PanelNode.ListItem("nav", "Docs", "Active", "3", PanelHandler("x"), "dsh-mnemon.docs"), k[2])
        assertEquals(PanelNode.Switch("sw", "Auto", null, true, PanelHandler("auto"), enabled = false), k[3])
        assertEquals("bob", (k[4] as PanelNode.Input).value)
        val secret = k[5] as PanelNode.Input
        assertTrue(secret.secret && secret.filled)
        assertEquals("", secret.value)
        val c = k[6] as PanelNode.Choice
        assertEquals(listOf("a" to "a", "b" to "蜜蜂"), c.options.map { it.value to it.label })
        assertEquals(listOf("b"), c.selected)
        assertEquals(listOf("c", "a"), (k[7] as PanelNode.Choice).selected)
        assertEquals(0.47f, (k[8] as PanelNode.Progress).value!!, 0.001f)
        assertNull((k[9] as PanelNode.Progress).value)
        assertEquals(PanelNode.Markdown("**hi**"), k[10])
        assertEquals(PanelNode.Image("https://x.test/a.png", null, "chart", 640, 480), k[11])
        assertEquals("sha256:${"a".repeat(64)}", (k[12] as PanelNode.Image).attachment)
        val row = k[13] as PanelNode.Row
        assertEquals(PanelNode.Text("plain"), row.children[0])
        assertEquals(PanelHandler("refresh", JsonPrimitive(3)), (row.children[1] as PanelNode.Button).onClick)
    }

    @Test fun unknownTypesBecomeUnsupportedAndUntypedNodesAreDropped() {
        val p = parse("""{"type":"Column","children":[{"type":"Chart","data":[1,2],"children":[{"type":"Text","text":"x"}]},{"text":"no type"},7,null,{"type":"Text","text":"ok"}]}""")
        val k = (p.root as PanelNode.Column).children
        assertEquals(listOf(PanelNode.Unsupported("Chart"), PanelNode.Text("ok")), k)
        assertNull(parse("""{"children":[]}""").root)
        assertNull(PanelTree.parse(null, "en").root)
    }

    @Test fun imagesOnlyFromWebFilesAndAttachments() {
        val p = parse("""{"type":"Column","children":[{"type":"Image","url":"javascript:alert(1)","alt":"a"},{"type":"Image","url":"/data/x.png"},{"type":"Image","attachment":"sha256:zz"}]}""")
        val k = (p.root as PanelNode.Column).children
        assertEquals(PanelNode.Text("a", PanelTextStyle.Caption), k[0])
        assertEquals("/data/x.png", (k[1] as PanelNode.Image).url)
        assertEquals(PanelNode.Text("[image]", PanelTextStyle.Caption), k[2])
    }

    @Test fun nodeLimitTruncates() {
        val tree = buildJsonObject {
            put("type", "Column")
            put("children", buildJsonArray { repeat(700) { i -> add(buildJsonObject { put("type", "Text"); put("text", "t$i") }) } })
        }
        val p = PanelTree.parse(tree, "en")
        assertTrue(p.truncated)
        assertEquals(PanelTree.LIMITS.nodes - 1, (p.root as PanelNode.Column).children.size)
        // A small limit, as a misbehaving engine might exceed any.
        val small = PanelTree.parse(tree, "en", PanelTree.Limits(nodes = 10))
        assertEquals(9, (small.root as PanelNode.Column).children.size)
    }

    @Test fun depthLimitCollapsesToEllipsis() {
        var tree: JsonObject = buildJsonObject { put("type", "Text"); put("text", "bottom") }
        repeat(30) { val inner = tree; tree = buildJsonObject { put("type", "Column"); put("children", JsonArray(listOf(inner))) } }
        var node = PanelTree.parse(tree, "en").root
        var depth = 1
        while (node is PanelNode.Column && node.children.firstOrNull() is PanelNode.Column) { node = node.children.first(); depth++ }
        assertEquals(PanelTree.LIMITS.depth, depth)
        assertEquals(listOf(PanelNode.Text("…", PanelTextStyle.Caption)), (node as PanelNode.Column).children)
    }

    @Test fun textIsCapped() {
        val p = PanelTree.parse(buildJsonObject { put("type", "Markdown"); put("markdown", "x".repeat(20_000)) }, "en")
        assertEquals(PanelTree.LIMITS.text, (p.root as PanelNode.Markdown).markdown.length)
    }

    @Test fun framesAndErrors() {
        val ok = PanelFrame.of(json("""{"pageId":"p.a","revision":3,"tree":{"type":"Text","text":"hi"},"truncated":true}""").jsonObject, "en")!!
        assertEquals(3L, ok.revision)
        assertEquals(PanelNode.Text("hi"), ok.root)
        assertTrue(ok.truncated)
        val failed = PanelFrame.of(json("""{"pageId":"p.a","revision":4,"error":{"code":"panel-failed","message":"p's panel failed: boom"}}""").jsonObject, "en")!!
        assertNull(failed.root)
        assertEquals("panel-failed", failed.error!!.code)
        val gone = PanelFrame.of(json("""{"pageId":"p.a","revision":5,"gone":true}""").jsonObject, "en")!!
        assertTrue(gone.gone)
        // page/open of a page that is not there: no revision.
        val unknown = PanelFrame.of(json("""{"error":{"code":"panel-unknown-page","message":"gone"}}""").jsonObject, "en", pageId = "p.a")!!
        assertTrue(unknown.gone)
        assertEquals("p.a", unknown.pageId)
        // A tree the app cannot read at all is an error frame, not a crash.
        assertEquals("panel-failed", PanelFrame.of(json("""{"pageId":"p.a","revision":6,"tree":{"nope":1}}""").jsonObject, "en")!!.error!!.code)
        assertNull(PanelFrame.of(json("""{"revision":1}""").jsonObject, "en"))
    }

    @Test fun revisionsOrderFramesPerGeneration() {
        val r = PanelRevisions()
        fun f(rev: Long) = PanelFrame("p.a", rev, PanelNode.Text("$rev"))
        assertTrue(r.accept(f(2), generation = 1))
        // A push that crossed the newer open answer is dropped.
        assertFalse(r.accept(f(1), generation = 1))
        assertFalse(r.accept(f(2), generation = 1))
        assertTrue(r.accept(f(5), generation = 1))
        // The engine restarted: its revisions start over.
        assertTrue(r.accept(f(1), generation = 2))
        assertFalse(r.accept(f(1), generation = 2))
        r.reset()
        assertTrue(r.accept(f(1), generation = 2))
    }

    @Test fun pageListReadsEntryByEntry() {
        val pages = PanelPage.listOf(json("""{"pages":[
            {"id":"dsh-mnemon.status","plugin":"dsh-mnemon","title":{"en":"Memory","zh":"记忆系统"},"icon":"memory","entry":"sidebar"},
            {"id":"x.y","title":"Y"},
            {"title":"no id"},
            "junk"
        ]}"""))
        assertEquals(listOf("dsh-mnemon.status", "x.y"), pages.map { it.id })
        assertEquals(PanelPage.ENTRY_SIDEBAR, pages[0].entry)
        assertEquals("记忆系统", pages[0].title.get("zh-CN"))
        assertEquals(PanelPage.ENTRY_DETAIL, pages[1].entry)
        assertEquals("y", PanelPage("x.y").displayTitle)
        assertEquals(emptyList<PanelPage>(), PanelPage.listOf(JsonPrimitive("nope")))
    }
}
