// CandidateArea.kt — 候选区（自 NineKeyKeyboard 拆出）：拼音串气泡 + 候选行/面板 + 联想行 + 空态工具条。
//   九键候选/拼音/联想/工具条的渲染；状态与动作在 NineKeyController，展示辅助在 Helpers.kt。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xna.lattice.R
import com.xna.lattice.core.enginePicks
import com.xna.lattice.core.engineRest

/** 候选栏：有拼音→候选行/面板；无拼音有联想→联想行；否则→空态工具条。 */
@Composable
fun CandArea(controller: NineKeyController, modifier: Modifier, onHideKb: () -> Unit = {}, openPanel: (KbPanel) -> Unit = {}) {
    val gapX9 = kbMetrics().gapX9.dp
    if (controller.hasPinyin) {
        // 拼音串已移到悬浮气泡（键盘根 Box），候选行/面板独占候选栏，不占流。
        Box(modifier.padding(horizontal = gapX9)) {
            when {
                controller.es.cands.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text("（无匹配）", fontSize = fixedSp(14f), color = Color(0xFFAAAAAA)) }
                controller.candExpanded -> ExpandedPanel(controller, Modifier.fillMaxSize())
                else -> CollapsedCand(controller, Modifier.fillMaxSize())
            }
        }
    } else if (controller.suggestions.isNotEmpty()) {
        Box(modifier.padding(horizontal = gapX9)) { AssocRow(controller) }
    } else {
        Box(modifier) {
            ToolButtons(
                onHideKb = { controller.tap(); onHideKb() },
                onEmoji = { controller.tap(); openPanel(KbPanel.Emoji) },
                onSettings = { controller.tap(); openPanel(KbPanel.Settings) },
                onCursor = { controller.tap(); openPanel(KbPanel.Cursor) },
            )
        } // 工具条全宽（自定内边距，不受键区间隙影响）
    }
}

/** 拼音串气泡：已确认音节（汉字优先）+ 未确认 rest 读音（空格转 '）。悬浮于候选栏上方，不占流。
 *  自决显示内容：仅九键有拼音串时渲染（展开候选仍显示，百度实拍 bd_c10 顶部「wo」）；否则空。 */
@Composable
fun PinyinBubble(controller: NineKeyController, modifier: Modifier) {
    if (!controller.hasPinyin) return
    // 形状对齐百度：仅右上角圆角（左缘贴屏幕、下缘贴面板顶，标签页式），其余直角。
    Row(
        modifier.clip(RoundedCornerShape(topEnd = 6.dp)).background(Color(0xFFE5E6E7))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val picks = enginePicks(controller.es)
        picks.forEachIndexed { idx, p ->
            if (idx > 0) Text("'", color = KbColors.CandText, fontSize = fixedSp(12f))
            Text(p.hanzi ?: p.syl, color = KbColors.CandBlue, fontWeight = FontWeight.SemiBold, fontSize = fixedSp(12f))
        }
        val rest = engineRest(controller.es)
        if (rest.isNotEmpty()) {
            if (picks.isNotEmpty()) Text("'", color = KbColors.CandText, fontSize = fixedSp(12f))
            Text(
                restDisplay(controller.es, controller.scheme, controller.rerankedOrder).replace(" ", "'"),
                color = KbColors.CandText, fontSize = fixedSp(12f), maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 收起态候选行：横向滚动候选 + 展开箭头。 */
@Composable
fun CollapsedCand(controller: NineKeyController, modifier: Modifier) {
    // 展开箭头右侧留白对齐百度（30dp 触控盒 + 8.5dp 外边距，实拍 › 中心 x≈1340 与百度对齐）。
    Row(modifier.padding(end = 8.5.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 重排生效时按 rerankedOrder 渲染（显示序）；点击映射回真实候选索引。
            // 字号/字重对齐百度（cand1.cnd STYLE160/210：FONT_SIZE=57→21.4sp；首候选无字重=400、其余 300）。
            // 无容器 padding/无 gap：词对称内边距 5+5=10（等价原 spacedBy10），边缘留白=单侧 5；整行高可点。
            val shown = displayCands(controller.es, controller.rerankedOrder)
            shown.forEachIndexed { i, c ->
                val realIdx = controller.rerankedOrder?.get(i) ?: i
                Box(
                    Modifier.fillMaxHeight().clickable { controller.commitAt(realIdx) }.padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        c.text,
                        fontSize = fixedSp(21.4f),
                        color = if (i == 0) KbColors.CandBlue else KbColors.CandText,
                        fontWeight = if (i == 0) FontWeight.Normal else FontWeight.Light,
                    )
                }
            }
        }
        Box(
            Modifier.width(30.dp).fillMaxHeight().clickable { controller.tap(); controller.expandCandidates(true) }
                .semantics { contentDescription = "展开候选" },
            contentAlignment = Alignment.Center,
        ) {
            // 展开箭头：右向 › （对齐百度），实拍 33×60px≈9.4×17dp、描边≈2.4dp、圆头。
            Canvas(Modifier.size(11.dp, 19.dp)) {
                val sw = 2.4.dp.toPx()
                val inset = 2.dp.toPx()
                val midY = size.height / 2f
                val xl = inset
                val xr = size.width - inset
                drawLine(KbColors.Chevron, Offset(xl, inset), Offset(xr, midY), sw, StrokeCap.Round)
                drawLine(KbColors.Chevron, Offset(xr, midY), Offset(xl, size.height - inset), sw, StrokeCap.Round)
            }
        }
    }
}

/** 展开面板：拼音列（可 pin/pick）+ 返回 + 候选方格（同符号面板：4 列白底格、1px 细线、整格可点）。 */
@Composable
fun ExpandedPanel(controller: NineKeyController, modifier: Modifier) {
    Row(modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.weight(0.15f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(kbMetrics().gapY9.dp), // 返回与拼音列留键隙
        ) {
            // 返回 = 拼音格的 1 格高（拼音列 4 格 + 返回 1 格 = 5 等分）。
            PinyinCol(controller, Modifier.weight(4f).fillMaxWidth())
            KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.tap(); controller.expandCandidates(false) }) {
                Text("返回", fontSize = fixedSp(14.625f), color = KbColors.CandText)
            }
        }
        // 候选方格：共享 1px 细灰分隔线（对齐符号面板），整格可点；长词省略。
        Column(
            Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp),
        ) {
            val shown = displayCands(controller.es, controller.rerankedOrder)
            val line = Color(0xFFE4E4E4)
            val lineW = with(LocalDensity.current) { 1.toDp() } // 1 物理像素细线
            // 网格卡片圆角对齐百度符号面板（实测 r≈30px≈11dp）：clip 使格底不溢出 + 圆角描边。
            val cardShape = RoundedCornerShape(11.dp)
            Column(Modifier.fillMaxWidth().clip(cardShape).border(lineW, line, cardShape)) {
                shown.chunked(4).forEachIndexed { ri, rowCands ->
                    if (ri > 0) Box(Modifier.fillMaxWidth().height(lineW).background(line))
                    Row(Modifier.fillMaxWidth().height(48.dp)) {
                        repeat(4) { ci ->
                            if (ci > 0) Box(Modifier.width(lineW).fillMaxHeight().background(line))
                            val item = rowCands.getOrNull(ci)
                            Box(
                                Modifier.weight(1f).fillMaxHeight().background(Color.White)
                                    .then(if (item != null) Modifier.clickable {
                                        controller.commitAt(controller.rerankedOrder?.get(ri * 4 + ci) ?: (ri * 4 + ci))
                                    } else Modifier)
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item != null) {
                                    Text(item.text, fontSize = fixedSp(16.5f), color = KbColors.CandText,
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

/** 上屏后联想行：替换空态工具条；点词上屏（链式联想），× 收起。 */
@Composable
fun AssocRow(controller: NineKeyController) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("联", fontSize = fixedSp(11.25f), color = Color(0xFF9E9EA6), modifier = Modifier.padding(start = 2.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 与候选栏词样式对齐：字号 21.4f、首词 CandBlue+Normal 其余 CandText+Light、间距 5+5=10（无 gap）、
            // 整行高可点；「联」前缀 + × 收起为联想行特有。
            controller.suggestions.forEachIndexed { i, w ->
                Box(
                    Modifier.fillMaxHeight().clickable { controller.commitAssoc(w) }.padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(w, fontSize = fixedSp(21.4f),
                        color = if (i == 0) KbColors.CandBlue else KbColors.CandText,
                        fontWeight = if (i == 0) FontWeight.Normal else FontWeight.Light)
                }
            }
        }
        // × 触控盒：满行高 + 横向 8dp（视觉位置不变）。
        Box(
            Modifier.fillMaxHeight().clickable { controller.tap(); controller.closeSuggestions() }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6))
        }
    }
}

/** 空态工具条：百度九键功能条复刻（图标集；emoji 图标接 onEmoji，其余功能暂缓，仅最右收起键生效）。
 *  声韵/AI 开关已移至 MainActivity（ImeSettings 总线，见 ImeStatusBus.keyHints/aiRerank）。
 *  onCursor = 光标控制面板开关（百度 `‹I›`），不传则不接（无操作）。 */
@Composable
fun ToolButtons(
    onHideKb: () -> Unit = {},
    onEmoji: () -> Unit = {},
    onSettings: () -> Unit = {},
    onCursor: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 25.2.dp), // 根容器不再加键区间隙，工具条自定内边距使首图标对齐百度 x≈96px
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // 设置入口（百度工具条第 1 图标菜单；28dp 触控盒）。
        Box(
            Modifier.size(28.dp)
                .clickable { onSettings() }
                .semantics { contentDescription = "设置" },
            contentAlignment = Alignment.Center,
        ) {
            ToolIcon(R.drawable.bd_toolbar_menu)
        }
        ToolIcon(R.drawable.bd_toolbar_keyboard, desc = "键盘")
        // emoji 入口（百度工具条第 3 图标笑脸；28dp 触控盒）。
        Box(
            Modifier.size(28.dp)
                .clickable { onEmoji() }
                .semantics { contentDescription = "表情" },
            contentAlignment = Alignment.Center,
        ) {
            ToolIcon(R.drawable.bd_toolbar_emoji)
        }
        // 光标控制面板开关（百度工具条第 4 图标 `‹I`；toggle 打开/关闭，进入态图标高亮）。
        Box(
            Modifier.size(28.dp)
                .then(if (onCursor != null) Modifier.clickable { onCursor() } else Modifier)
                .semantics { contentDescription = "光标控制" },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.bd_toolbar_cursor), contentDescription = null,
                modifier = Modifier.size(21.dp),
            )
        }
        ToolIcon(R.drawable.bd_toolbar_voice, desc = "语音")
        ToolIcon(R.drawable.bd_toolbar_read, desc = "朗读")
        // 收起键盘（百度工具条最右 chevron；功能保留）。
        Box(
            Modifier.size(28.dp)
                .clickable { onHideKb() }
                .semantics { contentDescription = "收起键盘" },
            contentAlignment = Alignment.Center,
        ) {
            ToolIcon(R.drawable.bd_toolbar_collapse)
        }
    }
}

/** 工具条图标（百度 PNG 复用；先只放图标不接功能）。 */
@Composable
private fun ToolIcon(res: Int, modifier: Modifier = Modifier, desc: String? = null) {
    Image(
        painterResource(res), contentDescription = desc,
        modifier = modifier.size(21.dp),
    )
}
