package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.engine.RpcJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatImagesTest {
    private fun md(t: String) = ReplyPart.Markdown(t)
    private fun imgs(vararg i: Pair<String, String>) = ReplyPart.Images(i.map { MdImage(it.first, it.second) })

    @Test fun `a markdown image becomes an image where it stands (#102)`() {
        val parts = MarkdownImages.split("看这只猫：\n\n![猫](https://example.com/cat.gif)\n\n可爱吧")
        assertEquals(listOf(md("看这只猫："), imgs("https://example.com/cat.gif" to "猫"), md("可爱吧")), parts)
    }

    @Test fun `an image inside a sentence cuts the paragraph and neighbours share a row`() {
        val parts = MarkdownImages.split("前 ![a](https://x/a.png) ![b](https://x/b.png) 后")
        assertEquals(listOf(md("前 "), imgs("https://x/a.png" to "a", "https://x/b.png" to "b"), md(" 后")), parts)
    }

    @Test fun `data URIs, file paths and relative paths are images, other schemes stay text`() {
        val data = "data:image/png;base64,iVBORw0KGgo="
        assertEquals(listOf(imgs(data to "")), MarkdownImages.split("![]($data)"))
        assertEquals(listOf(imgs("/sdcard/a.png" to "x", "chart.png" to "y", "file:///tmp/b.webp" to "z")),
            MarkdownImages.split("![x](/sdcard/a.png)\n![y](chart.png)\n![z](file:///tmp/b.webp)"))
        val js = "![x](javascript:alert(1))"
        assertEquals(listOf(md(js)), MarkdownImages.split(js))
    }

    @Test fun `images in code stay text`() {
        val text = "```md\n![a](https://x/a.png)\n```\n\n`![b](https://x/b.png)`"
        assertEquals(listOf(md(text)), MarkdownImages.split(text))
    }

    @Test fun `an image in a list leaves the list whole and follows it`() {
        val parts = MarkdownImages.split("- one ![a](https://x/a.png)\n- two\n\nend")
        assertEquals(listOf(md("- one \n- two"), imgs("https://x/a.png" to "a"), md("end")), parts)
    }

    @Test fun `an image inside a link replaces the link`() {
        assertEquals(listOf(imgs("https://x/badge.svg" to "ci")), MarkdownImages.split("[![ci](https://x/badge.svg)](https://ci)"))
    }

    @Test fun `text without images is one part`() {
        assertEquals(listOf(md("**hi** [link](https://x)")), MarkdownImages.split("**hi** [link](https://x)"))
        assertTrue(MarkdownImages.split("  ").isEmpty())
    }

    @Test fun `local images resolve against the engine's files, a remote conversation's are elsewhere`() {
        val local = ImageScope(remote = false, dshHome = File("/d/dsh-home"), home = File("/d/home"), cwd = "/d/home/proj")
        assertEquals(ImageSource.Local(File("/d/home/proj/out/chart.png")), local.resolve("./out/chart.png"))
        assertEquals(ImageSource.Local(File("/d/home/a.png")), local.resolve("~/a.png"))
        assertEquals(ImageSource.Local(File("/tmp/a b.png")), local.resolve("file:///tmp/a%20b.png"))
        assertEquals(ImageSource.Web("https://x/a.png"), local.resolve("https://x/a.png"))
        assertNull(local.resolve("content://x/1"))
        val sha = "a".repeat(64)
        val att = AttachmentImage("sha256:$sha", "image/png", 10, 20, "s.png")
        assertEquals(ImageSource.Local(File("/d/dsh-home/attachments/v1/objects/aa/$sha")), local.resolve(att))
        assertNull(local.resolve(att.copy(id = "sha256:../../etc")))

        val remote = local.copy(remote = true)
        assertEquals(ImageSource.Elsewhere("s.png"), remote.resolve(att))
        assertEquals(ImageSource.Elsewhere("/srv/a.png"), remote.resolve("/srv/a.png"))
        assertEquals(ImageSource.Web("https://x/a.png"), remote.resolve("https://x/a.png"))
    }

    private fun ev(seq: Long, type: String, json: String) = LoggedEvent(seq, type, seq * 1000, RpcJson.parseToJsonElement(json) as JsonObject)
    private val ref = """{"attachmentId":"sha256:${"b".repeat(64)}","mediaType":"image/gif","bytes":9,"width":240,"height":200,"name":"cat.gif"}"""

    @Test fun `image blocks of tool results, assistant messages and user messages are projected`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""),
            ev(1, "user/message", """{"source":{"kind":"user"},"id":"m1","content":[{"type":"text","text":"hi"},{"type":"image","attachment":$ref}]}"""),
            ev(2, "tool/call", """{"callId":"c1","name":"send_meme","arguments":"{}"}"""),
            ev(3, "tool/result", """{"message":{"toolCallId":"c1","content":[{"type":"text","text":"sent"},{"type":"image","attachment":$ref}]}}"""),
            ev(4, "assistant/message", """{"message":{"content":[{"type":"image","attachment":$ref}]}}"""),
            ev(5, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
        )
        val turn = Projector.conversation(events, running = false).turns.single()
        val expected = AttachmentImage("sha256:${"b".repeat(64)}", "image/gif", 240, 200, "cat.gif")
        assertEquals(listOf(expected), turn.user!!.imageRefs)
        assertEquals(listOf(expected), turn.blocks.filterIsInstance<Block.Tool>().single().images)
        // An image-only message is still the reply.
        assertEquals(listOf(expected), turn.reply!!.images)
        assertEquals("", turn.reply!!.text)
    }
}
