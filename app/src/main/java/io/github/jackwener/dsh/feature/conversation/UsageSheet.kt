package io.github.jackwener.dsh.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.data.Settings
import io.github.jackwener.dsh.core.designsystem.BtnSize
import io.github.jackwener.dsh.core.designsystem.BtnVariant
import io.github.jackwener.dsh.core.designsystem.DButton
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.Fmt
import io.github.jackwener.dsh.core.designsystem.Radius
import io.github.jackwener.dsh.core.designsystem.SettingsCard
import io.github.jackwener.dsh.core.designsystem.SettingsRow
import io.github.jackwener.dsh.core.session.ModelRef
import io.github.jackwener.dsh.core.session.SessionCost

/** The "+" menu's 用量 line (#91): the conversation's tokens and, once some model has a price, the estimate. */
@Composable
fun usageSummary(cost: SessionCost): String {
    val tokens = Fmt.tokens(cost.usage.total.total)
    val amounts = cost.amounts
    return if (amounts.isEmpty()) stringResource(R.string.usage_cmd_desc, tokens)
    else stringResource(R.string.usage_cmd_desc_cost, tokens, Fmt.money(amounts))
}

/** A model as the sheet names it: DeepSeek's display name, else the id and the provider it ran on. */
@Composable
private fun modelName(ref: ModelRef?, settings: Settings): String = when {
    ref == null -> stringResource(R.string.usage_unknown_model)
    ref.isDeepSeek -> modelLabel(ref.model)
    else -> "${ref.model} · ${settings.providers.firstOrNull { it.id == ref.provider }?.name ?: ref.provider}"
}

/**
 * 用量 (#91): the conversation's tokens (input with its cache reads, output with its reasoning,
 * subagents included) and the estimated cost per model at the prices set in 设置 → 模型服务. Live:
 * [cost] follows the log as turns finish. [onPrices] opens those settings (null: not offered).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageSheet(cost: SessionCost, settings: Settings, remote: Boolean, onPrices: (() -> Unit)?, onDismiss: () -> Unit) {
    val c = Dsh.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val u = cost.usage.total
    ModalBottomSheet(onDismiss, sheetState = sheet, containerColor = c.bgLayer2,
        shape = Radius.panel.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp)),
        scrimColor = c.scrim, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.85f).dp).verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.usage_sheet_title), style = DshType.s14m, color = c.labelPrimary)
            if (cost.usage.isEmpty) {
                Text(stringResource(R.string.usage_empty), style = DshType.xs13, color = c.labelTertiary)
                return@Column
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Figure(stringResource(R.string.usage_input), Fmt.tokens(u.input))
                Figure(stringResource(R.string.usage_cached), Fmt.tokens(u.cacheRead))
                Figure(stringResource(R.string.usage_output), Fmt.tokens(u.output))
            }
            val details = listOfNotNull(
                u.cacheHitRate?.let { stringResource(R.string.usage_cache_hit_short, Fmt.percent(it)) },
                u.cacheWrite.takeIf { it > 0 }?.let { stringResource(R.string.usage_cache_write, Fmt.tokens(it)) },
                u.reasoning.takeIf { it > 0 }?.let { stringResource(R.string.usage_reasoning_part, Fmt.tokens(it)) },
                stringResource(R.string.usage_requests, cost.usage.requests),
                cost.usage.subagents.takeIf { !it.isEmpty }?.let { stringResource(R.string.usage_subagents, Fmt.tokens(it.total)) },
            )
            Text(details.joinToString(" · "), style = DshType.xxs12, color = c.labelTertiary)

            val amounts = cost.amounts
            Text(stringResource(R.string.usage_cost_estimate), style = DshType.xs13m, color = c.labelSecondary)
            Text(if (amounts.isEmpty()) stringResource(R.string.usage_cost_none) else "≈ " + Fmt.money(amounts),
                style = if (amounts.isEmpty()) DshType.xs13 else DshType.l20, color = if (amounts.isEmpty()) c.labelTertiary else c.labelPrimary)
            SettingsCard {
                cost.models.forEachIndexed { i, m ->
                    val tokens = stringResource(R.string.usage_model_tokens, Fmt.tokens(m.usage.usage.input), Fmt.tokens(m.usage.usage.output))
                    SettingsRow(modelName(m.usage.ref, settings), tokens, divider = i > 0, trailing = {
                        val v = m.cost
                        Text(if (v != null) Fmt.money(v, m.price!!.currency) else stringResource(R.string.usage_unpriced),
                            style = if (v != null) DshType.mono12 else DshType.xxs12, color = if (v != null) c.labelPrimary else c.labelTertiary)
                    })
                }
            }
            Text(stringResource(R.string.usage_cost_note) + if (remote) " " + stringResource(R.string.usage_remote_note) else "",
                style = DshType.xxs12, color = c.labelTertiary)
            if (onPrices != null && cost.unpriced.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                DButton(stringResource(R.string.usage_set_prices), { onDismiss(); onPrices() }, variant = BtnVariant.Outline, size = BtnSize.Sm)
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: String) = Column {
    Text(value, style = DshType.l20, color = Dsh.colors.labelPrimary)
    Text(label, style = DshType.xxs12, color = Dsh.colors.labelTertiary)
}
