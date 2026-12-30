package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.Tag
import io.github.jackwener.dsh.core.designsystem.Tone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp

/** File: name, 新建 / size / what changed, and where it is (on the computer, for a remote conversation). */
@Composable
internal fun FileCard(card: Card.File) {
    val c = Dsh.colors
    val context = LocalContext.current
    val remote = LocalCardHost.current?.remote == true
    CardColumn {
        CardTitle(if (card.mime == "inode/directory") R.drawable.dsw_folder_open_outline else R.drawable.dsw_deliver_doc, card.name)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (card.created) Tag(stringResource(R.string.card_file_new), Tone.Success)
            card.detail?.let { d ->
                // "+12 −3": the lines an edit added and removed.
                if (d.startsWith("+")) DiffCount(d) else Text(d, style = DshType.xxs12, color = c.labelTertiary)
            }
            card.size?.let { Text(CardText.size(context, it), style = DshType.xxs12, color = c.labelTertiary) }
        }
        Text(if (remote) stringResource(R.string.card_on_computer, card.path) else card.path, style = DshType.mono11, color = c.labelTertiary,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DiffCount(d: String) {
    val c = Dsh.colors
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        d.split(' ').forEach { part -> Text(part, style = DshType.mono11, color = if (part.startsWith("+")) c.success else c.error) }
    }
}
