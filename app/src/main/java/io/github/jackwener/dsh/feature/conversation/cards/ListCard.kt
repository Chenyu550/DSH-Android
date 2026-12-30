package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.CardAction
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.Radius
import io.github.jackwener.dsh.core.designsystem.pressable
import kotlinx.coroutines.launch

/** Lists show their first rows; 展开 shows the rest of what was kept, and the total says how many there are in all. */
private const val FOLDED_ROWS = 5

/** List: title and count, rows of title + subtitle; a row with an action (dial, open the file, the page) is tappable. */
@Composable
internal fun ListCard(card: Card.Items) {
    val c = Dsh.colors
    val context = LocalContext.current
    val host = LocalCardHost.current
    val scope = rememberCoroutineScope()
    var all by rememberSaveable(card) { mutableStateOf(false) }
    val rows = if (all) card.items else card.items.take(FOLDED_ROWS)
    CardColumn {
        CardTitle(R.drawable.dsw_flat_list_outline, card.title, stringResource(R.string.card_items_n, card.total))
        rows.forEach { item ->
            val open = (item.action as? CardAction.Open)?.takeIf { CardActions.opens(it.target, host) }
            val copy = item.action as? CardAction.Copy
            val click: (() -> Unit)? = when {
                open != null -> ({ scope.launch { CardActions.open(context, open.target, host) } })
                copy != null -> ({ CardActions.copy(context, copy.text) })
                else -> null
            }
            Column(Modifier.fillMaxWidth().then(if (click != null) Modifier.pressable(click, Radius.sm) else Modifier).padding(vertical = 3.dp, horizontal = 2.dp)) {
                Text(item.title, style = DshType.xs13, color = if (click != null) c.link else c.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, style = DshType.xxs12, color = c.labelTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
        val hidden = card.items.size - rows.size
        val beyond = card.total - card.items.size
        if (hidden > 0) Text(stringResource(R.string.card_show_all, hidden), Modifier.pressable({ all = true }, Radius.sm).padding(vertical = 2.dp),
            style = DshType.xxs12, color = c.labelSecondary)
        else if (beyond > 0) Text(stringResource(R.string.card_more_n, beyond), style = DshType.xxs12, color = c.labelTertiary)
    }
}
