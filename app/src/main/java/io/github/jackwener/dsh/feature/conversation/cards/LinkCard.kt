package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType

/** Link: the page's title, its domain, a line of what it says. */
@Composable
internal fun LinkCard(card: Card.Link) {
    val c = Dsh.colors
    CardColumn {
        CardTitle(R.drawable.dsw_globe_outline, card.domain)
        card.title?.let { Text(it, style = DshType.s14m, color = c.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        card.summary?.let { Text(it, style = DshType.xs13, color = c.labelTertiary, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }
}
