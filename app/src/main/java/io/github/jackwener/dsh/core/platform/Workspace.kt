package io.github.jackwener.dsh.core.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * The agent's working directory, one for the whole app (#76): `<filesDir>/home`, the engine's HOME
 * and every conversation's starting directory. App-private storage, so it keeps working without
 * storage permissions and with Node's hard links and locks, and is reachable from outside through
 * [WorkspaceProvider] (the system Files app's "DSH" root, any app's file picker) without copies.
 * A conversation can work in a subfolder of it (dsh's per-session working directory), or, with all-files
 * access, in any folder on shared storage (#92): only that conversation's directory moves there, the
 * engine's HOME and state stay here.
 *
 * Document ids are [ROOT_ID] and `home/<relative path>`; nothing outside home resolves, also not
 * through a symlink inside it.
 */
object Workspace {
    const val ROOT_ID = "home"

    fun home(context: Context): File = File(context.filesDir, "home")

    fun authority(context: Context): String = "${context.packageName}.workspace"

    /** The file of [docId] under [home], or null when it names nothing inside home. */
    fun fileOf(home: File, docId: String): File? {
        if (docId == ROOT_ID) return home.takeIf { inside(home, it) }
        if (!docId.startsWith("$ROOT_ID/")) return null
        val rel = docId.removePrefix("$ROOT_ID/")
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        val file = File(home, rel)
        return file.takeIf { inside(home, it) }
    }

    /** The document id of [file] (a path under [home]), or null outside it. */
    fun docIdOf(home: File, file: File): String? {
        if (!inside(home, file)) return null
        val base = home.absoluteFile.normalize().path
        val path = file.absoluteFile.normalize().path
        if (path == base) return ROOT_ID
        if (path.startsWith("$base/")) return "$ROOT_ID/" + path.removePrefix("$base/")
        val cBase = runCatching { home.canonicalPath }.getOrNull() ?: return null
        val cPath = runCatching { file.canonicalPath }.getOrNull() ?: return null
        return if (cPath == cBase) ROOT_ID else "$ROOT_ID/" + cPath.removePrefix("$cBase/")
    }

    /** [file] is [home] or below it, also after resolving symlinks. */
    fun inside(home: File, file: File): Boolean {
        val base = runCatching { home.canonicalPath }.getOrNull() ?: return false
        val path = runCatching { file.canonicalPath }.getOrNull() ?: return false
        return path == base || path.startsWith("$base/")
    }

    /** [path] as the user sees it: `~` for home, `~/a/b` below it, else as is. */
    fun displayPath(home: String, path: String): String {
        val h = home.trimEnd('/')
        return when {
            path.trimEnd('/') == h -> "~"
            path.startsWith("$h/") -> "~/" + path.removePrefix("$h/").trimEnd('/')
            else -> path
        }
    }

    fun rootUri(context: Context): Uri = DocumentsContract.buildRootUri(authority(context), ROOT_ID)

    fun rootDocumentUri(context: Context): Uri = DocumentsContract.buildDocumentUri(authority(context), ROOT_ID)

    /** The file behind a document or tree [uri] of this provider (a picked file or folder), else null. */
    fun fileOfUri(context: Context, uri: Uri): File? {
        if (uri.authority != authority(context)) return null
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull() ?: return null
        return fileOf(home(context), docId)
    }

    /** The system's documents provider for shared storage (internal storage and SD cards). */
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** A folder picked for a conversation (#92): in DSH (app storage) or on shared storage (needs all-files access). */
    sealed interface PickedDir {
        val dir: File
        data class Home(override val dir: File) : PickedDir
        data class Shared(override val dir: File) : PickedDir
    }

    /** The folder behind a tree [uri] from the system folder picker; null for a provider without real paths (cloud, Downloads). */
    fun pickedDir(context: Context, uri: Uri): PickedDir? {
        fileOfUri(context, uri)?.let { return PickedDir.Home(it) }
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull() ?: return null
        return externalPathOf(docId, primaryStorage().path) { volumeDir(context, it) }?.let { PickedDir.Shared(File(it)) }
    }

    /**
     * The real path of an external-storage document id: `primary:a/b` → `<primary>/a/b`, `home:a` →
     * `<primary>/Documents/a` (the "Documents" root some phones show), `<volume uuid>:a` → that SD card's
     * directory ([volume]).
     */
    fun externalPathOf(docId: String, primary: String, volume: (String) -> String?): String? {
        val colon = docId.indexOf(':')
        if (colon <= 0) return null
        val rel = docId.substring(colon + 1).trim('/')
        if (rel.split('/').any { it == ".." }) return null
        val base = when (val root = docId.substring(0, colon)) {
            "primary" -> primary
            "home" -> "$primary/Documents"
            else -> volume(root)
        }?.trimEnd('/') ?: return null
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    /** The external-storage document id of [path] ([volumes]: SD card uuid → directory), the inverse of [externalPathOf]. */
    fun externalDocIdOf(path: String, primary: String, volumes: Map<String, String>): String? {
        val p = path.trimEnd('/')
        return (mapOf("primary" to primary.trimEnd('/')) + volumes.mapValues { it.value.trimEnd('/') }).entries
            .firstOrNull { (_, dir) -> p == dir || p.startsWith("$dir/") }
            ?.let { (root, dir) -> "$root:" + p.removePrefix(dir).trimStart('/') }
    }

    /** Where the folder picker opens for the conversation's current [path]: its folder in DSH or on shared storage. */
    fun pickerStart(context: Context, path: String?): Uri {
        val home = home(context)
        docIdOf(home, File(path ?: home.path))?.let { return DocumentsContract.buildDocumentUri(authority(context), it) }
        val volumes = sdCards(context)
        return path?.let { externalDocIdOf(it, primaryStorage().path, volumes) }
            ?.let { DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, it) } ?: rootDocumentUri(context)
    }

    private fun primaryStorage(): File = android.os.Environment.getExternalStorageDirectory()

    /** Mounted SD cards / USB drives: uuid → directory (`/storage/<uuid>`, where Android mounts public volumes). */
    private fun sdCards(context: Context): Map<String, String> =
        runCatching { context.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes }.getOrDefault(emptyList())
            .filter { !it.isPrimary && it.uuid != null }
            .associate { v -> v.uuid!! to ((if (android.os.Build.VERSION.SDK_INT >= 30) v.directory?.path else null) ?: "/storage/${v.uuid}") }

    private fun volumeDir(context: Context, uuid: String): String? = sdCards(context)[uuid] ?: "/storage/$uuid"

    /** Why a conversation cannot work in [path] now (#92), or null when it can. The selection is kept either way. */
    enum class Unavailable { NeedsAllFilesAccess, Missing }

    /**
     * [path] on shared storage needs all-files access ([allFilesAccess]); any directory must exist
     * ([isDirectory]): an unmounted SD card, a deleted or renamed folder.
     */
    fun unavailable(path: String, allFilesAccess: Boolean, isDirectory: (String) -> Boolean): Unavailable? = when {
        onSharedStorage(path) && !allFilesAccess -> Unavailable.NeedsAllFilesAccess
        !isDirectory(path) -> Unavailable.Missing
        else -> null
    }

    /** Under /storage, /sdcard or /mnt (shared storage, SD cards), not the app's own storage. */
    fun onSharedStorage(path: String): Boolean =
        listOf("/storage", "/sdcard", "/mnt").any { path == it || path.startsWith("$it/") }

    /**
     * Opens the workspace in the system Files app (DocumentsUI shows a root on ACTION_VIEW of its
     * root URI); false when no app takes it.
     */
    fun openInFiles(context: Context): Boolean {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(rootUri(context), DocumentsContract.Root.MIME_TYPE_ITEM)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { context.startActivity(view); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
    }
}
