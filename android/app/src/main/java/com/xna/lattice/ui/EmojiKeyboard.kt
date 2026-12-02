// EmojiKeyboard.kt — emoji 面板（移植自 web/src/ui/EmojiKeyboard.tsx）：左分类 tab + 右 8 列网格 + 「最近」LRU 持久化。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** emoji 面板：左分类 tab（8 类等分）+ 右 8 列网格（白底圆角无细线、整格可点）。「最近」置首并持久化。 */
@Composable
fun EmojiKeyboard(host: NineKeyHost, onClose: () -> Unit) {
    val context = LocalContext.current
    var category by remember { mutableStateOf(0) }
    var recent by remember { mutableStateOf(loadEmojiRecent(context)) }
    val baseCats = rememberEmojiCats()
    // 「最近」显示快照：点击只更新 LRU（持久化），不即时重排；切回「最近」tab 时才刷新。
    var recentShown by remember { mutableStateOf<List<SymItem>>(emojiRecentDefault(recent, baseCats)) }
    val cats = remember(recentShown, baseCats) {
        listOf(SymbolCat("最近", 8, recentShown)) + baseCats
    }
    val cat = cats.getOrNull(category)
    val m = kbMetrics()
    val gapX = m.gapX.dp
    // 点击上屏 + 记录最近（去重置顶、持久化）。显示由 recentShown 快照决定，界面不乱跳。
    fun tap(item: SymItem) {
        host.vibrate()
        host.commitText(item.text)
        val next = (listOf(item.text) + recent.filter { it != item.text }).take(24)
        if (next != recent) { recent = next; saveEmojiRecent(context, next) }
    }
    PanelShell {
        OverlayHeader("表情", onClose, vibrate = { host.vibrate() })
        Spacer(Modifier.height(m.candGap.dp))
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(start = gapX, end = gapX),
            horizontalArrangement = Arrangement.spacedBy(gapX),
        ) {
            Column(Modifier.weight(0.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(m.gapY.dp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(KEY_RADIUS_DP.dp)).background(KbColors.Gray).padding(4.dp),
                ) {
                    itemsIndexed(cats) { i, c ->
                        val sel = i == category
                        Box(
                            Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable {
                                host.vibrate(); category = i
                                if (i == 0) recentShown = emojiRecentDefault(recent, baseCats) // 切回最近：刷新快照
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(c.label, fontSize = fixedSp(14.625f),
                                color = if (sel) KbColors.Blue else KbColors.CandText,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
            // 右列：8 列 emoji 网格（白底圆角卡片、无细线、整格可点、长组合省略）。
            Column(
                Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
            ) {
                val cardShape = RoundedCornerShape(11.dp)
                val cols = cat?.cols ?: 8
                val rows = (cat?.items ?: emptyList()).chunked(cols)
                Column(Modifier.fillMaxWidth().clip(cardShape).background(Color.White)) {
                    rows.forEach { rowItems ->
                        Row(Modifier.fillMaxWidth().height(44.dp)) {
                            repeat(cols) { ci ->
                                val item = rowItems.getOrNull(ci)
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().background(Color.White)
                                        .then(if (item != null) Modifier.clickable { tap(item) } else Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (item != null) {
                                        Text(item.text, fontSize = fixedSp(22f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val EMOJI_RECENT_KEY = "emoji_recent"

private fun emojiRecentDefault(recent: List<String>, baseCats: List<SymbolCat>): List<SymItem> =
    if (recent.isEmpty()) (baseCats.firstOrNull()?.items ?: emptyList()) else recent.map { SymItem(it) }

private fun loadEmojiRecent(context: android.content.Context): List<String> =
    runCatching {
        Json.decodeFromString<List<String>>(
            context.getSharedPreferences(RECENT_PREF, 0).getString(EMOJI_RECENT_KEY, "[]") ?: "[]",
        )
    }.getOrElse { emptyList() }

private fun saveEmojiRecent(context: android.content.Context, list: List<String>) {
    context.getSharedPreferences(RECENT_PREF, 0).edit()
        .putString(EMOJI_RECENT_KEY, Json.encodeToString<List<String>>(list)).apply()
}
