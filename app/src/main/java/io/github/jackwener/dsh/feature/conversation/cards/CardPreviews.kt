package io.github.jackwener.dsh.feature.conversation.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.CardAction
import io.github.jackwener.dsh.core.capability.UndoLedger
import io.github.jackwener.dsh.core.data.ThemeMode
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshTheme

/** One of each card type (docs/RESULT-CARDS.md §2), for the light and dark previews below. */
internal val SampleCards: List<Card> = listOf(
    Card.Facts("设备状态", listOf(Card.Fact("电量", "87% · 充电中"), Card.Fact("网络", "wifi (Home)"), Card.Fact("勿扰", "关")), emphasis = "87%"),
    Card.Items("联系人 · 张", listOf(Card.Item("张三", "138 0013 8000", CardAction.Open("tel:13800138000")), Card.Item("张伟", "139 0000 0000")),
        total = 26, actions = listOf(CardAction.Copy("张三: 138 0013 8000"))),
    Card.Media("call_0.png", width = 1080, height = 2400, actions = listOf(CardAction.Play, CardAction.Share())),
    Card.File("report.md", "/storage/emulated/0/Documents/report.md", 2_340, "text/markdown", created = true, detail = "+42",
        actions = listOf(CardAction.Open("/storage/emulated/0/Documents/report.md"), CardAction.Share(path = "/storage/emulated/0/Documents/report.md"))),
    Card.Place(31.2304, 121.4737, "当前位置", "上海市黄浦区人民大道 200 号", 12, listOf(CardAction.Navigate(31.2304, 121.4737), CardAction.Copy("上海市黄浦区人民大道 200 号"))),
    Card.Event("起床", at = 1_766_000_000_000, time = "07:30", repeat = "每周 一 二 三 四 五", actions = listOf(CardAction.Open("action:android.intent.action.SHOW_ALARMS"))),
    Card.Change("媒体音量", "30%", "80%", undoable = true, actions = listOf(CardAction.Undo)),
    Card.Message("妈妈", "我晚上七点到家。", "短信", "sent", listOf(CardAction.Open("sms:10086"))),
    Card.Link("https://example.com/news/1", "示例新闻标题", "这是一段从网页正文里摘出的第一句话，用来说明这个页面讲了什么。",
        listOf(CardAction.Open("https://example.com/news/1"), CardAction.Copy("https://example.com/news/1"))),
    Card.Screen("请登录你的淘宝账号 — 你已处理好", "淘宝"),
)

@Composable
private fun SampleCardsColumn(mode: ThemeMode) = DshTheme(mode) {
    CompositionLocalProvider(LocalCardHost provides CardHost("preview", remote = false, ask = {}, openAutomation = {}, canUndo = { true },
        undo = { UndoLedger.Outcome.Gone })) {
        Column(Modifier.background(Dsh.colors.bgBase).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SampleCards.forEachIndexed { i, card -> ResultCard(card, "c$i", undone = false, turnEnd = System.currentTimeMillis()) }
        }
    }
}

@Preview(name = "Result cards · light", heightDp = 2200)
@Composable
private fun CardsLightPreview() = SampleCardsColumn(ThemeMode.Light)

@Preview(name = "Result cards · dark", heightDp = 2200)
@Composable
private fun CardsDarkPreview() = SampleCardsColumn(ThemeMode.Dark)
