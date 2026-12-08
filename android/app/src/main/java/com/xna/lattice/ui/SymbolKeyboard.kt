// SymbolKeyboard.kt — 符号面板（移植自 web/src/ui/SymbolKeyboard.tsx）：左分类 + 右符号网格 + 「最近」LRU 持久化。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 独立符号面板（左分类按钮可滚 + 返回 / 右列符号网格滚动）。分类为面板自身状态；「最近」置首并持久化。 */
@Composable
fun SymbolKeyboard(host: NineKeyHost, onClose: () -> Unit) {
    val context = LocalContext.current
    var category by remember { mutableStateOf(0) }
    var recent by remember { mutableStateOf(loadRecentSymbols(context)) }
    val baseCats = rememberSymbolCats()
    // 成对符号在「最近」也需光标回退：recent 只存文本，重建 SymItem 时从分类项补回 cursorBack。
    val cbByText = remember(baseCats) { baseCats.flatMap { it.items }.associate { it.text to it.cursorBack } }
    // 「最近」显示快照：点击只更新 LRU（持久化），不即时重排；切回「最近」tab 时才刷新。
    var recentShown by remember { mutableStateOf<List<SymItem>>(recentDefault(recent, cbByText)) }
    // 「最近」置首：空时回退默认常用（百度同款）。持久化上限 24，LRU 置顶。
    val cats = remember(recentShown, baseCats) {
        listOf(SymbolCat("最近", 4, recentShown)) + baseCats
    }
    val cat = cats.getOrNull(category)
    val m = kbMetrics()
    val gapX = m.gapX.dp
    // 点击上屏 + 记录最近（去重置顶、持久化）。显示由 recentShown 快照决定，界面不乱跳。
    fun tap(item: SymItem) {
        host.vibrate()
        host.commitText(item.text, item.cursorBack)
        val next = (listOf(item.text) + recent.filter { it != item.text }).take(24)
        if (next != recent) { recent = next; saveRecentSymbols(context, next) }
    }
    PanelShell {
        // 顶部 4dp 留白（与展开面板 Row(padding(4)) 一致）：分类卡/网格不贴面板顶。
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(start = gapX, end = gapX, top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(gapX),
        ) {
            // 左列：分类选择器（灰底圆角卡 + 1/4 视高项、超出可滚；对齐百度）。
            // 已知差异：tab 的 clickable 在 LazyColumn 内，按压反馈被 Compose 延迟 ~100ms（防滑动闪），
            // 快按常无变暗（实测 60ms 帧 3/6 命中），与滚动容器外的按键/返回不一致；暂保持默认。
            Column(Modifier.weight(0.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(m.gapY.dp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(KEY_RADIUS_DP.dp)).background(KbColors.Gray).padding(4.dp),
                ) {
                    // key=分类标签（最近/常用/符号类别各自唯一）：切分类时按身份复用。
                    itemsIndexed(cats, key = { _, c -> c.label }) { i, c ->
                        val sel = i == category
                        Box(
                            Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable {
                                host.vibrate(); category = i
                                if (i == 0) recentShown = recentDefault(recent, cbByText) // 切回最近：刷新快照
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(c.label, fontSize = fixedSp(14.625f),
                                color = if (sel) KbColors.Blue else KbColors.CandText,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                KeySurface(Modifier.fillMaxWidth().height((m.keyH * 0.95f).dp), KbColors.Gray, onClick = { host.vibrate(); onClose() }) {
                    Text("返回", fontSize = fixedSp(15f), color = KbColors.CandText)
                }
            }
            // 右列：符号网格（cols 列白底格 + 共享 1px 细灰分隔线 + 整格可点 + 长项省略；表情 2 列）。
            // 顶部留白已由 Row 提供，此处不再 pad top（否则与左列顶部错开 4dp）。
            Column(
                Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
            ) {
                val cellH = m.keyH.dp
                val line = Color(0xFFE4E4E4)
                val lineW = with(LocalDensity.current) { 1.toDp() } // 1 物理像素细线
                // 网格卡片圆角对齐百度（实测 r≈30px≈11dp）：clip 使格底不溢出 + 圆角描边。
                val cardShape = RoundedCornerShape(11.dp)
                val cols = cat?.cols ?: 4
                val itemFont = if (cols == 2) 18f else 21f // 表情颜文字较长，字号略小
                val rows = (cat?.items ?: emptyList()).chunked(cols)
                Column(Modifier.fillMaxWidth().clip(cardShape).border(lineW, line, cardShape)) {
                    rows.forEachIndexed { ri, rowItems ->
                        if (ri > 0) Box(Modifier.fillMaxWidth().height(lineW).background(line))
                        Row(Modifier.fillMaxWidth().height(cellH)) {
                            repeat(cols) { ci ->
                                if (ci > 0) Box(Modifier.width(lineW).fillMaxHeight().background(line))
                                // 整格可点（clickable 挂格子 Box，非仅字形）；空格不挂 clickable。
                                val item = rowItems.getOrNull(ci)
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().background(Color.White)
                                        .then(if (item != null) Modifier.clickable { tap(item) } else Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (item != null) {
                                        Text(item.text, fontSize = fixedSp(itemFont), color = KbColors.CandText,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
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

// ---- 「最近」符号：SharedPreferences 持久化（LRU 上限 24，空回退默认常用） ----

private const val RECENT_MAX = 24
/** 符号/emoji「最近」共用 prefs 文件（各用不同 key：recent / emoji_recent）。 */
internal const val RECENT_PREF = "lattice_symbols"
private const val RECENT_KEY = "recent"

/** 默认常用（最近空时展示；与百度「最近」初始一致，常用中文标点）。 */
private val DEFAULT_RECENT = listOf("，", "。", "、", "？", "！", "：", "；", "…", "—", "～", "《》", "（）")

internal fun recentDefault(recent: List<String>, cbByText: Map<String, Int>): List<SymItem> {
    val list = if (recent.isEmpty()) DEFAULT_RECENT else recent
    // cursorBack 从分类项补回（recent 只存文本；成对项须保留回中，未知符号 0）。
    return list.map { SymItem(it, cbByText[it] ?: 0) }
}

private fun loadRecentSymbols(context: android.content.Context): List<String> =
    runCatching {
        Json.decodeFromString<List<String>>(
            context.getSharedPreferences(RECENT_PREF, 0).getString(RECENT_KEY, "[]") ?: "[]",
        )
    }.getOrElse { emptyList() }

private fun saveRecentSymbols(context: android.content.Context, list: List<String>) {
    context.getSharedPreferences(RECENT_PREF, 0).edit()
        .putString(RECENT_KEY, Json.encodeToString<List<String>>(list)).apply()
}
