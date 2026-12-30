package io.github.jackwener.dsh.core.designsystem

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.request.ImageRequest
import coil3.size.Precision
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.session.ImageScope
import io.github.jackwener.dsh.core.session.ImageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// ---- images in the chat (#102) ------------------------------------------------------------------

/** How the conversation on screen resolves its images (local engine or a remote computer). */
val LocalImageScope = staticCompositionLocalOf { ImageScope(remote = false, dshHome = null, home = null) }

/** Longest side, in pixels, an inline image is decoded at; the viewer decodes at [VIEWER_PX]. */
private const val THUMB_PX = 900
private const val VIEWER_PX = 2560

/** The Coil model of an image the phone can load, else null. */
fun ImageSource.model(): Any? = when (this) {
    is ImageSource.Web -> url
    is ImageSource.Data -> uri
    is ImageSource.Local -> file
    is ImageSource.Elsewhere -> null
}

/**
 * Display size of an image of [w] × [h] pixels: one pixel per dp (a sticker keeps its size, a photo
 * shrinks), scaled down to fit [maxW] × [maxH], never up (but at least 24 dp a side, to be tappable).
 */
fun fitImage(w: Int, h: Int, maxW: Dp, maxH: Dp): DpSize {
    if (w <= 0 || h <= 0) return DpSize(160.dp, 120.dp)
    val scale = minOf(1f, maxW.value / w, maxH.value / h)
    return DpSize(Math.round(w * scale).coerceAtLeast(24).dp, Math.round(h * scale).coerceAtLeast(24).dp)
}

/**
 * An image in the chat: sized from its pixels ([pixels] when known before loading, e.g. a dsh attachment,
 * else once loaded), a quiet placeholder while it loads, a failed row with 重试, a note for one the phone
 * cannot reach (a remote conversation's file). Tap opens the viewer. GIF / WebP animate.
 */
@Composable
fun ChatImage(source: ImageSource?, alt: String?, modifier: Modifier = Modifier, pixels: Pair<Int, Int>? = null,
              maxWidth: Dp = Dp.Infinity, maxHeight: Dp = 320.dp) {
    val c = Dsh.colors
    val model = source?.model()
    if (model == null) {
        ImageNote(if (source is ImageSource.Elsewhere) stringResource(R.string.image_remote, source.label) else stringResource(R.string.image_unavailable, alt.orEmpty()), modifier)
        return
    }
    val context = LocalContext.current
    val request = remember(model) { ImageRequest.Builder(context).data(model).size(THUMB_PX).precision(Precision.INEXACT).build() }
    val painter = rememberAsyncImagePainter(request)
    val state by painter.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        val s = state
        if (s is AsyncImagePainter.State.Error) {
            ImageNote(stringResource(R.string.image_failed, alt?.takeIf { it.isNotBlank() } ?: stringResource(R.string.image)), onClick = { painter.restart() })
            return@BoxWithConstraints
        }
        val loaded = (s as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize?.takeIf { it.width > 0 && it.height > 0 }
        val px = pixels?.takeIf { it.first > 0 && it.second > 0 } ?: loaded?.let { it.width.toInt() to it.height.toInt() }
        val size = px?.let { fitImage(it.first, it.second, minOf(maxWidth, this.maxWidth), maxHeight) } ?: DpSize(160.dp, 120.dp)
        val label = alt?.takeIf { it.isNotBlank() } ?: stringResource(R.string.image)
        Box(Modifier.size(size).clip(Radius.md).background(c.bgModule).border(Hairline, c.borderL2, Radius.md)
            .clickable(enabled = s is AsyncImagePainter.State.Success, onClickLabel = label) { open = true }, contentAlignment = Alignment.Center) {
            Image(painter, label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (s !is AsyncImagePainter.State.Success) Spinner(14.dp)
        }
    }
    if (open) ImageViewer(source, alt) { open = false }
}

/** A one-line note in place of an image that cannot be shown; with [onClick] (重试) it is pressable. */
@Composable
private fun ImageNote(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = Dsh.colors
    Row(modifier.widthIn(max = 320.dp).clip(Radius.md).background(c.bgModule).border(Hairline, c.borderL2, Radius.md)
        .then(if (onClick != null) Modifier.pressable(onClick, Radius.md) else Modifier).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DIcon(R.drawable.dsw_warning_outline, size = 14.dp, tint = c.labelTertiary)
        Text(text, style = DshType.xs13, color = c.labelTertiary)
    }
}

/** dsh ImageLightbox: black 88 % mask, pinch to zoom, tap to close; 分享 and 保存 (to Pictures/DSH-Android). */
@Composable
fun ImageViewer(source: ImageSource, alt: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val state = rememberTransformableState { z, p, _ -> scale = (scale * z).coerceIn(1f, 6f); offset += p }
        val model = source.model()
        val request = remember(model) { ImageRequest.Builder(context).data(model).size(VIEWER_PX).precision(Precision.INEXACT).build() }
        val painter = rememberAsyncImagePainter(request)
        val loading = painter.state.collectAsState().value
        Box(Modifier.fillMaxSize().background(Color(0xE0000000)).clickable { onDismiss() }, contentAlignment = Alignment.Center) {
            Image(painter, alt, Modifier.fillMaxSize().transformable(state)
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }, contentScale = ContentScale.Fit)
            if (loading is AsyncImagePainter.State.Loading) Spinner(20.dp, Color.White)
            Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconBtn(R.drawable.dsw_share_outline, { scope.launch { ImageFiles.share(context, source) } }, size = 40.dp, iconSize = 20.dp, tint = Color.White,
                    contentDescription = stringResource(R.string.share))
                IconBtn(R.drawable.dsw_download_outline, { scope.launch { ImageFiles.save(context, source) } }, size = 40.dp, iconSize = 20.dp, tint = Color.White,
                    contentDescription = stringResource(R.string.save))
                IconBtn(R.drawable.dsw_close_outline, onDismiss, size = 40.dp, iconSize = 20.dp, tint = Color.White, contentDescription = stringResource(R.string.close))
            }
        }
    }
}

/** 保存 / 分享 of a chat image: its original bytes (not the decoded bitmap), so a GIF stays animated. */
object ImageFiles {
    private const val FOLDER = "DSH-Android"

    /** The image type of [bytes] from its signature (PNG, JPEG, GIF, WebP), else null. */
    fun sniff(bytes: ByteArray): String? {
        fun at(i: Int, vararg b: Int) = bytes.size >= i + b.size && b.indices.all { bytes[i + it] == b[it].toByte() }
        return when {
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "image/png"
            at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            at(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif"
            at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
            else -> null
        }
    }

    fun extension(mime: String) = when (mime) { "image/png" -> "png"; "image/gif" -> "gif"; "image/webp" -> "webp"; else -> "jpg" }

    /** The bytes of a `data:` URI (base64 or percent-encoded), else null. */
    fun dataBytes(uri: String): ByteArray? {
        val comma = uri.indexOf(',').takeIf { it > 0 } ?: return null
        val payload = uri.substring(comma + 1)
        return runCatching {
            if (uri.substring(0, comma).endsWith(";base64", ignoreCase = true)) Base64.decode(payload, Base64.DEFAULT)
            else java.net.URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray()
        }.getOrNull()
    }

    private suspend fun bytes(context: Context, source: ImageSource): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                is ImageSource.Local -> source.file.readBytes()
                is ImageSource.Data -> dataBytes(source.uri)
                is ImageSource.Web -> {
                    // Coil's disk cache has it once it showed; else fetch it again.
                    val loader = SingletonImageLoader.get(context)
                    loader.diskCache?.openSnapshot(source.url)?.use { snap -> loader.diskCache!!.fileSystem.read(snap.data) { readByteArray() } }
                        ?: (URL(source.url).openConnection() as HttpURLConnection).run {
                            connectTimeout = 15_000; readTimeout = 30_000
                            try { inputStream.use { it.readBytes() } } finally { disconnect() }
                        }
                }
                is ImageSource.Elsewhere -> null
            }
        }.getOrNull()
    }

    suspend fun save(context: Context, source: ImageSource) {
        val data = bytes(context, source)
        val ok = data != null && withContext(Dispatchers.IO) {
            runCatching {
                val mime = sniff(data) ?: "image/jpeg"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "dsh-${System.currentTimeMillis()}.${extension(mime)}")
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore refused the image")
                resolver.openOutputStream(uri)?.use { it.write(data) } ?: error("MediaStore gave no stream")
            }.isSuccess
        }
        Toast.makeText(context, if (ok) context.getString(R.string.image_saved, "${Environment.DIRECTORY_PICTURES}/$FOLDER") else context.getString(R.string.image_save_failed),
            Toast.LENGTH_SHORT).show()
    }

    suspend fun share(context: Context, source: ImageSource) {
        val data = bytes(context, source)
        val file = data?.let {
            withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "shared-images").apply { deleteRecursively(); mkdirs() }
                    File(dir, "image.${extension(sniff(it) ?: "image/jpeg")}").apply { writeBytes(it) }
                }.getOrNull()
            }
        }
        if (file == null) { Toast.makeText(context, R.string.image_save_failed, Toast.LENGTH_SHORT).show(); return }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(sniff(data) ?: "image/*").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * Coil's network client over HttpURLConnection, the stack the app's other requests use: it follows
 * Android's proxy for the default network (EngineProxy) and adds no OkHttp to the APK.
 */
class UrlConnectionClient : NetworkClient {
    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (response: NetworkResponse) -> T): T = withContext(Dispatchers.IO) {
        val c = URL(request.url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = request.method
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            request.headers.asMap().forEach { (k, vs) -> vs.forEach { c.addRequestProperty(k, it) } }
            val sent = System.currentTimeMillis()
            val code = c.responseCode
            val headers = NetworkHeaders.Builder().apply { c.headerFields.forEach { (k, vs) -> if (k != null) vs.forEach { add(k, it) } } }.build()
            val stream = if (code >= 400) c.errorStream else c.inputStream
            block(NetworkResponse(code, sent, System.currentTimeMillis(), headers, stream?.source()?.buffer()?.let { NetworkResponseBody(it) }, c))
        } finally {
            c.disconnect()
        }
    }
}
