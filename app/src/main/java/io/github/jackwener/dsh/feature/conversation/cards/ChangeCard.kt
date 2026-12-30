package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.Tag
import io.github.jackwener.dsh.core.designsystem.Tone

/** Change: the item, old → new; once undone the new value is struck through and the card says 已撤销. */
@Composable
internal fun ChangeCard(card: Card.Change, undone: Boolean) {
    val c = Dsh.colors
    CardColumn {
        CardTitle(R.drawable.dsw_sliders_two_outline, card.item)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            card.from?.let {
                Text(it, style = DshType.s14, color = c.labelTertiary)
                Text("→", style = DshType.s14, color = c.labelTertiary)
            }
            Text(card.to, style = DshType.base16m, color = if (undone) c.labelTertiary else c.labelPrimary,
                textDecoration = if (undone) TextDecoration.LineThrough else null)
            if (undone) Tag(stringResource(R.string.card_undone), Tone.Warn)
        }
        if (undone && card.from != null) Text(stringResource(R.string.card_undone_detail, card.from!!), style = DshType.xxs12, color = c.labelTertiary)
    }
}
