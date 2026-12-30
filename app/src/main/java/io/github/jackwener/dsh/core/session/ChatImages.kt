package io.github.jackwener.dsh.core.session

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import java.io.File

// ---- images in the chat (#102) ------------------------------------------------------------------

/**
 * An image dsh keeps in its attachment store: an `image` content block's `attachment` (what the user
 * attached, what a tool returned, e.g. a plugin's sticker or read_image, and, forward-compatibly, what
 * the model sent). [width] / [height]: the stored image's pixels, known before it loads.
 */
data class AttachmentImage(val id: String, val mediaType: String?, val width: Int, val height: Int, val name: String?) {
    /** The SHA-256 of a well-formed id (`sha256:<64 hex>`), else null. */
    val sha256: String? get() = ID.matchEntire(id)?.groupValues?.get(1)

    companion object {
        private val ID = Regex("sha256:([a-f0-9]{64})")

        fun of(block: JsonObject): AttachmentImage? {
            if (block.s("type") != "image") return null
            val a = block.o("attachment") ?: return null
            val id = a.s("attachmentId") ?: return null
            return AttachmentImage(id, a.s("mediaType"), a.i("width") ?: 0, a.i("height") ?: 0, a.s("name"))
        }

        /** The image blocks of a dsh content array, in order. */
        fun allOf(content: JsonElement?): List<AttachmentImage> =
            (content as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::of) }.orEmpty()
    }
}

/** A markdown image: its address as written and its alt text. */
data class MdImage(val url: String, val alt: String)

/** A reply cut around its images: markdown runs, and rows of images (images next to each other share one). */
sealed interface ReplyPart {
    data class Markdown(val text: String) : ReplyPart
    data class Images(val images: List<MdImage>) : ReplyPart
}

/**
 * Markdown images taken out of the text so the chat shows them as images (tap to view, loading and
 * failed states) rather than through the markdown renderer's inline placeholders. An image in a
 * top-level paragraph is shown where it stands (the paragraph is cut around it); one nested in a list,
 * quote or table is taken out of it and shown after that block, which keeps the block's structure.
 * Images in code, reference-style images and addresses that are not images ([ImageLinks.supported])
 * stay in the text.
 */
object MarkdownImages {
    private val parser = MarkdownParser(GFMFlavourDescriptor())
    private val CODE = setOf(MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_SPAN, MarkdownElementTypes.HTML_BLOCK)
    private val LINKS = setOf(MarkdownElementTypes.INLINE_LINK, MarkdownElementTypes.FULL_REFERENCE_LINK, MarkdownElementTypes.SHORT_REFERENCE_LINK)

    private class Found(val image: MdImage, val start: Int, val end: Int, val block: ASTNode)

    fun split(text: String): List<ReplyPart> {
        // Cheap exit for the common reply without any image syntax.
        if (!text.contains("![")) return if (text.isBlank()) emptyList() else listOf(ReplyPart.Markdown(text))
        val found = mutableListOf<Found>()
        // [block]: the top-level block the node is in.
        fun visit(node: ASTNode, block: ASTNode, link: ASTNode?) {
            if (node.type in CODE) return
            if (node.type == MarkdownElementTypes.IMAGE) {
                val image = imageOf(text, node) ?: return
                // An image inside a link (`[![badge](img)](href)`) replaces the whole link.
                val span = link ?: node
                found += Found(image, span.startOffset, span.endOffset, block)
                return
            }
            val inLink = if (node.type in LINKS) node else link
            node.children.forEach { visit(it, block, inLink) }
        }
        val root = parser.buildMarkdownTreeFromString(text)
        root.children.forEach { top -> visit(top, top, null) }
        if (found.isEmpty()) return if (text.isBlank()) emptyList() else listOf(ReplyPart.Markdown(text))

        val parts = mutableListOf<ReplyPart>()
        val buf = StringBuilder()
        fun flush() {
            val t = buf.toString()
            buf.setLength(0)
            if (t.isNotBlank()) parts += ReplyPart.Markdown(t.trim('\n'))
        }
        fun emit(images: List<MdImage>) {
            flush()
            val last = parts.lastOrNull()
            if (last is ReplyPart.Images) parts[parts.lastIndex] = ReplyPart.Images(last.images + images) else parts += ReplyPart.Images(images)
        }
        var cursor = 0
        var i = 0
        while (i < found.size) {
            val f = found[i]
            if (f.block.type == MarkdownElementTypes.PARAGRAPH) {
                buf.append(text, cursor, f.start)
                cursor = f.end
                emit(listOf(f.image))
                i++
            } else {
                // Every image of this nested block, taken out; the block stays whole, its images follow it.
                val pending = mutableListOf<MdImage>()
                while (i < found.size && found[i].block === f.block) {
                    buf.append(text, cursor, found[i].start)
                    cursor = found[i].end
                    pending += found[i].image
                    i++
                }
                buf.append(text, cursor, f.block.endOffset)
                cursor = f.block.endOffset
                emit(pending)
            }
        }
        buf.append(text, cursor, text.length)
        flush()
        return parts
    }

    private fun imageOf(text: String, image: ASTNode): MdImage? {
        val link = image.children.firstOrNull { it.type == MarkdownElementTypes.INLINE_LINK } ?: return null
        val dest = link.children.firstOrNull { it.type == MarkdownElementTypes.LINK_DESTINATION } ?: return null
        val url = text.substring(dest.startOffset, dest.endOffset).trim().removeSurrounding("<", ">")
        if (!ImageLinks.supported(url)) return null
        val alt = link.children.firstOrNull { it.type == MarkdownElementTypes.LINK_TEXT }
            ?.let { text.substring(it.startOffset, it.endOffset).removeSurrounding("[", "]").trim() }.orEmpty()
        return MdImage(url, alt)
    }
}

/** Where an image's bytes are, as the phone can reach them. */
sealed interface ImageSource {
    data class Web(val url: String) : ImageSource
    /** A `data:image/…` URI. */
    data class Data(val uri: String) : ImageSource
    data class Local(val file: File) : ImageSource
    /** On the computer a remote conversation (#51) runs on: the phone cannot read it. [label]: its name or path. */
    data class Elsewhere(val label: String) : ImageSource
}

/**
 * How a conversation's images resolve. [remote]: it runs on a computer over SSH (its files and attachments
 * are there); [dshHome], [home]: the local engine's `DSH_HOME` and `HOME`; [cwd]: the working directory
 * when it changed from home (relative paths resolve against it).
 */
data class ImageScope(val remote: Boolean, val dshHome: File?, val home: File?, val cwd: String? = null) {
    fun resolve(image: AttachmentImage): ImageSource? {
        if (remote) return ImageSource.Elsewhere(image.name ?: image.id)
        val sha = image.sha256 ?: return null
        val root = dshHome ?: return null
        return ImageSource.Local(File(root, "attachments/v1/objects/${sha.take(2)}/$sha"))
    }

    fun resolve(url: String): ImageSource? = when (ImageLinks.kind(url)) {
        ImageLinks.Kind.Web -> ImageSource.Web(url)
        ImageLinks.Kind.Data -> ImageSource.Data(url)
        ImageLinks.Kind.File -> runCatching { java.net.URI(url).path }.getOrNull()?.let(::path)
        ImageLinks.Kind.Path -> path(url)
        null -> null
    }

    private fun path(p: String): ImageSource? {
        if (remote) return ImageSource.Elsewhere(p)
        val f = when {
            p.startsWith("/") -> File(p)
            p.startsWith("~/") -> File(home ?: return null, p.removePrefix("~/"))
            else -> File(cwd?.let(::File) ?: home ?: return null, p.removePrefix("./"))
        }
        return ImageSource.Local(f.normalize())
    }
}

object ImageLinks {
    enum class Kind { Web, Data, File, Path }
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    fun kind(url: String): Kind? {
        val u = url.trim()
        if (u.isEmpty() || u.any { it == '\n' }) return null
        val lower = u.lowercase()
        return when {
            lower.startsWith("https://") || lower.startsWith("http://") -> Kind.Web
            lower.startsWith("data:image/") -> Kind.Data
            lower.startsWith("file:/") -> Kind.File
            u.startsWith("//") -> null
            SCHEME.containsMatchIn(u) -> null
            else -> Kind.Path
        }
    }

    fun supported(url: String) = kind(url) != null
}
