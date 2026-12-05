// CandidateArea.kt — 候选区（自 NineKeyKeyboard 拆出）：拼音串气泡 + 候选行/面板 + 联想行 + 空态工具条。
//   九键候选/拼音/联想/工具条的渲染；状态与动作在 NineKeyController，展示辅助在 Helpers.kt。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xna.lattice.R
import com.xna.lattice.core.enginePicks
import com.xna.lattice.core.engineRest

/** 候选栏：有拼音→候选行/面板；无拼音有联想或剪贴板候选→联想行（含剪贴板候选项）；否则→空态工具条。
 *  剪贴板候选 = LocalClipboardStore.current.latestClip（复制时设置，激活读取，用过/收起/输入重置）。 */
@Composable
fun CandArea(
    controller: NineKeyController,
    modifier: Modifier,
    onHideKb: () -> Unit = {},
    openPanel: (KbPanel) -> Unit = {},
) {
    val gapX9 = kbMetrics().gapX9.dp
    // 剪贴板候选源：服务在 Compose 根提供（LatticeImeService）；null = 未启用（测试可不包 provider）。
    val clipStore = LocalClipboardStore.current
    // 开始输入（有拼音）→ 重置剪贴板候选（正常打字后不再纠缠；下次复制重新出现）。
    LaunchedEffect(controller.hasPinyin) {
        if (controller.hasPinyin) clipStore?.latestClip = null
    }
    val clip = clipStore?.latestClip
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
    } else if (controller.suggestions.isNotEmpty() || clip != null) {
        Box(modifier.padding(horizontal = gapX9)) { AssocRow(controller) }
    } else {
        Box(modifier) {
            ToolButtons(
                openPanel = { p -> controller.tap(); openPanel(p) },
                onHideKb = { controller.tap(); onHideKb() },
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

/** 上屏后联想行（替换空态工具条）：点词上屏（链式联想），× 收起。
 *  LocalClipboardStore.current 非空且 latestClip 非空 → 其后追加剪贴板候选项（`贴` + 文本，点按粘贴并重置，× 收起并重置）；
 *  仅剪贴板候选（无联想）时行前缀为 `贴`（替换空态工具条，见 CandArea 分支）。 */
@Composable
fun AssocRow(controller: NineKeyController) {
    val hasAssoc = controller.suggestions.isNotEmpty()
    val clipStore = LocalClipboardStore.current
    val clipText = clipStore?.latestClip
    Row(
        Modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasAssoc) Text("联", fontSize = fixedSp(11.25f), color = Color(0xFF9E9EA6), modifier = Modifier.padding(start = 2.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 与候选栏词样式对齐：字号 21.4f、首词 CandBlue+Normal 其余 CandText+Light、间距 5+5=10（无 gap）、
            // 整行高可点；「联」前缀 + × 收起为联想行特有。
            if (hasAssoc) controller.suggestions.forEachIndexed { i, w ->
                Box(
                    Modifier.fillMaxHeight().clickable { controller.commitAssoc(w) }.padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(w, fontSize = fixedSp(21.4f),
                        color = if (i == 0) KbColors.CandBlue else KbColors.CandText,
                        fontWeight = if (i == 0) FontWeight.Normal else FontWeight.Light)
                }
            }
            if (clipText != null) ClipCand(clipText, onPaste = {
                controller.pasteClipText(clipText)
                clipStore?.latestClip = null
            })
        }
        // × 触控盒：满行高 + 横向 8dp（视觉位置不变）。剪贴板候选收起 + 联想收起（都有则并列）。
        // 剪贴板 × = 重置 latestClip（下次复制重新出现）；联想 × = closeSuggestions（剪贴板候选不受影响）。
        if (clipText != null) Box(
            Modifier.fillMaxHeight().clickable { controller.tap(); clipStore?.latestClip = null }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6))
        }
        if (hasAssoc) Box(
            Modifier.fillMaxHeight().clickable { controller.tap(); controller.closeSuggestions() }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6))
        }
    }
}

/** 剪贴板候选项：`贴` 前缀（灰，同 `联`）+ 文本（可省略），整行高可点 → onPaste（粘贴并消费）。 */
@Composable
private fun ClipCand(text: String, onPaste: () -> Unit) {
    Row(
        Modifier.fillMaxHeight().clickable(onClick = onPaste).padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("贴", fontSize = fixedSp(11.25f), color = Color(0xFF9E9EA6), modifier = Modifier.padding(end = 2.dp))
        Text(text, fontSize = fixedSp(21.4f), color = KbColors.CandBlue, fontWeight = FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 空态工具条：百度九键功能条复刻（图标集；emoji 图标接 onEmoji，其余功能暂缓，仅最右收起键生效）。
 *  声韵/AI 开关已移至 MainActivity（ImeSettings 总线，见 ImeStatusBus.keyHints/aiRerank）。
 *  onCursor = 光标控制面板开关（百度 `‹I›`），不传则不接（无操作）。
 *  左右各留 10dp 内边距（首图标左缘 ≈96px，对齐百度基准）、7 个等宽槽均分其余宽度；
 *  图标在各槽内居中，与按压阴影同心（点击区/阴影都等于整槽，满行）。 */
@Composable
fun ToolButtons(
    openPanel: (KbPanel) -> Unit,
    onHideKb: () -> Unit = {},
) {
    // 顺序即百度工具条顺序；未接功能的键传空动作（占槽但仍出按压反馈，7 个按钮观感一致）。
    // 面板类工具（设置/表情/光标/语音）统一由 openPanel 派生；语音门控由调用方决定（voice 恒非空）。
    val tools = listOf(
        Tool(R.drawable.bd_toolbar_menu, "设置") { openPanel(KbPanel.Settings) },
        Tool(R.drawable.bd_toolbar_keyboard, "键盘"),
        Tool(R.drawable.bd_toolbar_emoji, "表情") { openPanel(KbPanel.Emoji) },
        Tool(R.drawable.bd_toolbar_cursor, "光标控制") { openPanel(KbPanel.Cursor) },
        Tool(R.drawable.bd_toolbar_voice, "语音") { openPanel(KbPanel.Voice) },
        Tool(R.drawable.bd_toolbar_read, "朗读"),
        Tool(R.drawable.bd_toolbar_collapse, "收起键盘", onHideKb),
    )
    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        tools.forEach { t ->
            ToolSlot(Modifier.weight(1f), onClick = t.onClick, desc = t.desc) { ToolIcon(t.icon) }
        }
    }
}

/** 顶栏：有剪贴板候选（最新复制文本）则独占显示「贴」候选（点贴=粘贴、× 收起清除），否则显示工具条。
 *  供不走 CandArea 的面板（QWERTY/123 等）复用，使复制内容候选在这些面板也可用（行为对齐九键 AssocRow 剪贴板分支）。 */
@Composable
fun ToolBarWithClip(
    controller: NineKeyController,
    openPanel: (KbPanel) -> Unit,
    onHideKb: () -> Unit = {},
) {
    val clipStore = LocalClipboardStore.current
    val clipText = clipStore?.latestClip
    if (clipText != null) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                ClipCand(clipText, onPaste = {
                    controller.pasteClipText(clipText)
                    clipStore?.latestClip = null
                })
            }
            // × = 收起并重置最新复制文本（下次复制重新出现），同九键 AssocRow 的剪贴板 × 行为。
            Box(
                Modifier.fillMaxHeight().clickable { controller.tap(); clipStore?.latestClip = null }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6)) }
        }
    } else {
        ToolButtons(openPanel, onHideKb)
    }
}

/** 工具条一项：图标 + 无障碍描述 + 点击动作（未实现的功能给空动作，保留按压反馈）。 */
private class Tool(val icon: Int, val desc: String?, val onClick: () -> Unit = {})

/** 工具条按钮槽：等宽（weight 由调用方给）× 整行高，整槽可点（按压阴影=整槽，图标居中同心）。 */
@Composable
private fun ToolSlot(
    modifier: Modifier,
    onClick: () -> Unit,
    desc: String? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.fillMaxHeight()
            .clickable { onClick() }
            .semantics { if (desc != null) contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { content() }
}
