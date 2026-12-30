package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType

/** Event: when (large), what, how it repeats and where. */
@Composable
internal fun EventCard(card: Card.Event) {
    val c = Dsh.colors
    val context = LocalContext.current
    val time = remember(card) { CardText.whenOf(context, card) }
    CardColumn {
        CardTitle(if (card.at != null && card.location == null && card.time?.length == 5) R.drawable.dsw_alarm_clock_outline else R.drawable.dsw_clock_outline, card.title)
        time?.let { Text(it, style = DshType.base16m, color = c.labelPrimary) }
        listOfNotNull(card.repeat, card.location).forEach { Text(it, style = DshType.xs13, color = c.labelTertiary) }
    }
}
