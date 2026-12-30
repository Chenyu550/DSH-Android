package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType

/** Place: the address (else the coordinates), coordinates and accuracy below. */
@Composable
internal fun PlaceCard(card: Card.Place) {
    val c = Dsh.colors
    val coords = "%.5f, %.5f".format(java.util.Locale.US, card.lat, card.lng)
    CardColumn {
        CardTitle(R.drawable.dsw_goal_outline, card.name ?: stringResource(R.string.card_kind_place))
        Text(card.address ?: coords, style = DshType.s14, color = c.labelPrimary)
        Text(listOfNotNull(coords.takeIf { card.address != null }, card.accuracyM?.let { stringResource(R.string.card_accuracy, it) }).joinToString(" · "),
            style = DshType.xxs12, color = c.labelTertiary)
    }
}
