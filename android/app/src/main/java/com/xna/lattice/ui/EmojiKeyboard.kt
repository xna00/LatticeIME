// EmojiKeyboard.kt — emoji 面板（移植自 web/src/ui/EmojiKeyboard.tsx）：分类 tab 上移 header 中间（宽 tab 横向滚动）
//   + 右 8 列网格全宽 + 「最近」LRU 持久化。左列分类已移除（分类进 header），网格回归全宽更大。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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

/** emoji 面板：header 分类 tab（宽 tab 横向滚动，选中蓝）+ 全宽 8 列网格（白底圆角无细线、整格可点）。
 *  「最近」置首并持久化；左列分类已上移 header，网格占满全宽。 */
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
        KeyFeedback.tap()
        host.commitText(item.text)
        val next = (listOf(item.text) + recent.filter { it != item.text }).take(24)
        if (next != recent) { recent = next; saveEmojiRecent(context, next) }
    }
    // 分类 tab 切换（header）：震动 + 切分类；切回「最近」刷新快照。
    fun selectCat(i: Int) {
        KeyFeedback.tap(); category = i
        if (i == 0) recentShown = emojiRecentDefault(recent, baseCats)
    }
    PanelShell {
        OverlayHeader("表情", onClose, vibrate = { KeyFeedback.tap() }, center = {
            // 分类 tab 横条：宽 tab（52dp）+ 横向滚动（能滚所以不必挤窄），选中蓝字；整 header 高可点。
            // 已知差异：clickable 位于滚动容器内时，Compose 会把按压反馈延迟 ~100ms（避免滑动时闪），
            // 快按常整段被吞、无变暗（实测按下 60ms 帧 2/6 命中；同 HeaderAction 的「返回」在滚动容器外 6/6）。
            // 视觉与其余按键一致，暂不改为显式按压态（如需改：MutableInteractionSource + indication = null）。
            Row(
                Modifier.fillMaxWidth().fillMaxHeight().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                cats.forEachIndexed { i, c ->
                    val sel = i == category
                    HeaderAction(onClick = { selectCat(i) }, modifier = Modifier.width(52.dp)) {
                        Text(c.label, fontSize = fixedSp(12.75f),
                            color = if (sel) KbColors.Blue else KbColors.CandText,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        })
        Spacer(Modifier.height(m.candGap.dp))
        // emoji 网格全宽（分类已上移 header，左列移除；8 列每格更宽）。
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(start = gapX, end = gapX)
                .verticalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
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
