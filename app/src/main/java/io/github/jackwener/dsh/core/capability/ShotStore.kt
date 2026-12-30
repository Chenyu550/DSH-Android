package io.github.jackwener.dsh.core.capability

import android.content.Context
import android.util.Base64
import java.io.File

/**
 * Images returned by device tools (screenshots, browser captures), kept per session and call so
 * the conversation and trajectory views can show them inline. dsh itself only keeps an
 * attachment reference in the event log. Also the files of result cards (Media, Screen thumbnails,
 * docs/RESULT-CARDS.md §1): a card names its file, the folder goes with the conversation.
 */
object ShotStore {
    private fun dir(context: Context, sessionId: String) = File(context.filesDir, "shots/${sessionId.replace('/', '_')}")

    /** Saves [images]; returns the names of the files written (for a card, [file]). */
    fun save(context: Context, sessionId: String, callId: String, images: List<Content.Image>): List<String> {
        if (sessionId.isEmpty() || callId.isEmpty() || images.isEmpty()) return emptyList()
        val d = dir(context, sessionId).apply { mkdirs() }
        return images.mapIndexedNotNull { i, img ->
            val ext = img.mimeType.substringAfter('/').ifBlank { "png" }
            val name = "${safe(callId)}_$i.$ext"
            runCatching { File(d, name).writeBytes(Base64.decode(img.base64, Base64.DEFAULT)); name }.getOrNull()
        }
    }

    /** A card's file ([Card.Media.file], [Card.Screen.file]) in [sessionId]'s folder; null for a name that leaves it. */
    fun file(context: Context, sessionId: String, name: String): File? =
        name.takeIf { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }?.let { File(dir(context, sessionId), it) }

    fun files(context: Context, sessionId: String, callId: String): List<File> {
        val prefix = safe(callId) + "_"
        return dir(context, sessionId).listFiles { f -> f.name.startsWith(prefix) }?.sortedBy { it.name } ?: emptyList()
    }

    fun deleteSession(context: Context, sessionId: String) { dir(context, sessionId).deleteRecursively() }

    /** A forked conversation (#2) shows its inherited tool calls' screenshots too. */
    fun copySession(context: Context, from: String, to: String) {
        dir(context, from).takeIf { it.isDirectory }?.let { runCatching { it.copyRecursively(dir(context, to), overwrite = true) } }
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.-]"), "_")
}
