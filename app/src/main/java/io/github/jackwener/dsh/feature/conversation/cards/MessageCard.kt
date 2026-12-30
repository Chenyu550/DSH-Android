package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.Radius

/** Message: to whom over what, the text as a bubble, and how it went. */
@Composable
internal fun MessageCard(card: Card.Message) {
    val c = Dsh.colors
    val context = LocalContext.current
    CardColumn {
        CardTitle(R.drawable.dsw_paper_plane_outline, stringResource(R.string.card_message_to, card.to), "${card.channel} · ${CardText.status(context, card.status)}")
        Text(card.text, Modifier.fillMaxWidth().clip(Radius.md).background(c.bubble).padding(horizontal = 10.dp, vertical = 6.dp),
            style = DshType.xs13, color = if (card.status == "failed") c.error else c.labelPrimary, maxLines = 12)
    }
}
