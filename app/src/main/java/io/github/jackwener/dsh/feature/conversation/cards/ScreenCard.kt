package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.ShotStore
import io.github.jackwener.dsh.core.designsystem.ChatImage
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.session.ImageSource

/** Screen: a key moment of the run (a hand-off): on which app, what happened, its picture when there is one. */
@Composable
internal fun ScreenCard(card: Card.Screen) {
    val c = Dsh.colors
    val context = LocalContext.current
    val host = LocalCardHost.current
    val thumb = remember(card, host?.sessionId) { card.file?.let { f -> host?.let { ShotStore.file(context, it.sessionId, f) } }?.let { ImageSource.Local(it) } }
    CardColumn {
        CardTitle(R.drawable.dsw_user_outline, card.app ?: stringResource(R.string.card_kind_screen))
        Text(card.did, style = DshType.xs13, color = c.labelPrimary)
        thumb?.let { ChatImage(it, card.app, maxHeight = 180.dp) }
    }
}
