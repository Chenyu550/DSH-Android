package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType

/** Facts: a title, the value that matters most drawn large, then label / value rows. */
@Composable
internal fun FactsCard(card: Card.Facts) {
    val c = Dsh.colors
    CardColumn {
        CardTitle(R.drawable.dsw_gauge_outline, card.title)
        card.emphasis?.let { Text(it, style = DshType.l20, color = c.labelPrimary) }
        card.rows.forEach { f ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (f.label.isNotEmpty()) Text(f.label, Modifier.widthIn(min = 64.dp, max = 140.dp), style = DshType.xs13, color = c.labelTertiary)
                Text(f.value, Modifier.weight(1f), style = DshType.xs13, color = c.labelPrimary, maxLines = 8)
            }
        }
    }
}
