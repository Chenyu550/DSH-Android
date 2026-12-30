package io.github.jackwener.dsh.feature.conversation.cards

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.ShotStore
import io.github.jackwener.dsh.core.designsystem.ChatImage
import io.github.jackwener.dsh.core.designsystem.ImageViewer
import io.github.jackwener.dsh.core.session.ImageSource
import androidx.compose.material3.Text
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType

/** The card's file in its conversation's card folder ([ShotStore]). */
internal fun mediaSource(context: Context, sessionId: String, card: Card.Media): ImageSource? =
    ShotStore.file(context, sessionId, card.file)?.let { ImageSource.Local(it) }

/** Media: the image as the chat shows images (#102: sized from its pixels, tap for the viewer with 分享 / 保存). */
@Composable
internal fun MediaCard(card: Card.Media, viewer: Boolean, onViewer: (Boolean) -> Unit) {
    val context = LocalContext.current
    val host = LocalCardHost.current
    val source = remember(card, host?.sessionId) { host?.let { mediaSource(context, it.sessionId, card) } }
    CardColumn {
        ChatImage(source, card.caption, pixels = card.width to card.height, maxHeight = 260.dp)
        card.caption?.let { Text(it, style = DshType.xxs12, color = Dsh.colors.labelTertiary, maxLines = 2) }
    }
    if (viewer && source != null) ImageViewer(source, card.caption) { onViewer(false) }
}
