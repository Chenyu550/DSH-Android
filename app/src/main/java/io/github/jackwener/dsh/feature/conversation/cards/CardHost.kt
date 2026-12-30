package io.github.jackwener.dsh.feature.conversation.cards

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.FileProvider
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.CardAction
import io.github.jackwener.dsh.core.capability.UndoLedger
import io.github.jackwener.dsh.core.designsystem.copyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What a conversation lets its result cards do (docs/RESULT-CARDS.md §3). [remote]: the conversation runs on a
 * computer (#51), so paths on its cards are there, not on the phone; [ask] fills the composer (null: no
 * composer, e.g. the inspector); [openAutomation] shows the automation page.
 */
class CardHost(
    val sessionId: String,
    val remote: Boolean,
    val ask: ((String) -> Unit)?,
    val openAutomation: (() -> Unit)?,
    val canUndo: (callId: String) -> Boolean,
    val undo: suspend (callId: String) -> UndoLedger.Outcome,
)

val LocalCardHost = staticCompositionLocalOf<CardHost?> { null }

/** The local operations behind card actions: intents, clipboard, share sheet. None goes through the model. */
object CardActions {
    /** Whether [target] (an [CardAction.Open] target) can be opened here: a remote conversation's files are on the computer. */
    fun opens(target: String, host: CardHost?): Boolean = when {
        target == AUTOMATION -> host?.openAutomation != null
        target.startsWith("/") -> host?.remote != true
        else -> true
    }

    fun copy(context: Context, text: String) = copyText(context, text)

    suspend fun open(context: Context, target: String, host: CardHost?) {
        if (target == AUTOMATION) { host?.openAutomation?.invoke(); return }
        if (!allowed(target)) return failed(context)
        val intent = when {
            target.startsWith("/") -> fileIntent(context, File(target)) ?: return failed(context)
            target.startsWith("app:") -> context.packageManager.getLaunchIntentForPackage(target.removePrefix("app:")) ?: return failed(context)
            target.startsWith("action:") -> Intent(target.removePrefix("action:"))
            target.startsWith("category:") -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, target.removePrefix("category:"))
            target.startsWith("tel:") -> Intent(Intent.ACTION_DIAL, Uri.parse(target))
            target.startsWith("sms:") -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + target.removePrefix("sms:")))
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(target))
        }
        start(context, intent)
    }

    suspend fun share(context: Context, path: String?, text: String?) {
        val send = Intent(Intent.ACTION_SEND)
        if (path != null) {
            val uri = withContext(Dispatchers.IO) { shareable(context, File(path)) } ?: return failed(context)
            send.setType(mimeOf(File(path)) ?: "application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.orEmpty())
        start(context, Intent.createChooser(send, null))
    }

    fun navigate(context: Context, a: CardAction.Navigate) {
        val q = "${a.lat},${a.lng}" + (a.label?.let { "(${Uri.encode(it)})" } ?: "")
        start(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:${a.lat},${a.lng}?q=$q")))
    }

    /** The undo outcome as the user reads it (null: it worked, the card says so). */
    fun undoMessage(context: Context, o: UndoLedger.Outcome): String? = when (o) {
        is UndoLedger.Outcome.Done -> null
        UndoLedger.Outcome.TooEarly -> context.getString(R.string.card_undo_running)
        UndoLedger.Outcome.Expired, UndoLedger.Outcome.Gone -> context.getString(R.string.card_undo_expired)
        is UndoLedger.Outcome.Changed -> context.getString(R.string.card_undo_changed)
        is UndoLedger.Outcome.Failed -> context.getString(R.string.card_undo_failed, o.message)
    }

    private const val AUTOMATION = "dsh:automation"
    private val SCHEMES = setOf("http", "https", "geo", "mailto", "tel", "sms")
    private val PREFIXES = listOf("/", "app:", "action:", "category:", "content://com.android.calendar/", "content://call_log/")

    /**
     * What a card may open: web pages, maps, dialer and messages, the system pages the app's own tools name, files.
     * A derived card's link comes from the web or the model, so no file:, content:, intent: or app schemes.
     */
    fun allowed(target: String): Boolean = PREFIXES.any { target.startsWith(it) } ||
        target.substringBefore(':', "").lowercase() in SCHEMES

    private fun start(context: Context, intent: Intent) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: ActivityNotFoundException) { failed(context) }
        catch (e: SecurityException) { failed(context) }
    }

    private fun failed(context: Context) = Toast.makeText(context, R.string.card_open_failed, Toast.LENGTH_SHORT).show()

    private fun mimeOf(f: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())

    /** A folder opens in the system file manager; a file in the app for its type. */
    private suspend fun fileIntent(context: Context, f: File): Intent? {
        if (f.isDirectory) {
            val root = Environment.getExternalStorageDirectory().path
            if (!f.path.startsWith("$root/") && f.path != root) return null
            val doc = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + f.path.removePrefix(root).trimStart('/'))
            return Intent(Intent.ACTION_VIEW).setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val uri = withContext(Dispatchers.IO) { shareable(context, f) } ?: return null
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(f) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * A content URI other apps can read: shared storage directly (FileProvider), a file in the app's own storage
     * (the engine's home) through a copy in the cache.
     */
    private fun shareable(context: Context, f: File): Uri? {
        if (!f.isFile) return null
        val authority = "${context.packageName}.files"
        runCatching { return FileProvider.getUriForFile(context, authority, f) }
        // Of the app's own storage only the engine's home (where its tools write) is handed out.
        val home = io.github.jackwener.dsh.core.platform.Workspace.home(context).canonicalPath
        if (!f.canonicalPath.startsWith("$home/")) return null
        return runCatching {
            val dir = File(context.cacheDir, "shared-files").apply { mkdirs() }
            val copy = File(dir, f.name).apply { f.copyTo(this, overwrite = true) }
            FileProvider.getUriForFile(context, authority, copy)
        }.getOrNull()
    }
}
