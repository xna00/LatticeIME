// NineKeyKeyboard.kt — 中文九键键盘 Compose 组件树（移植自 web/src/ui/NineKeys.tsx + CandArea/PinyinCol/helpers 的渲染层）。
//   AI 重排生效时按 rerankedOrder 渲染（displayCands），点击映射真实索引；AI 按钮开/关。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xna.lattice.core.engineCurrentChunk
import com.xna.lattice.core.engineCurrentInit
import com.xna.lattice.core.enginePicks
import com.xna.lattice.core.engineRest
import com.xna.lattice.core.initialOf
import com.xna.lattice.core.initialsOf
import com.xna.lattice.core.keyHint
import com.xna.lattice.core.syllablesOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val shape = RoundedCornerShape(KEY_RADIUS_DP.dp)

/** 九键键盘根：候选区（可展开成面板）+ 键区 + 底行（纯 285dp 内容；底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun NineKeyKeyboard(
    controller: NineKeyController,
    onNum: () -> Unit = {},
    onToggleKb: () -> Unit = {},
    onSymbols: () -> Unit = {},
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
) {
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().background(KbColors.Bg)
                .height(KB_TOTAL_H_DP.dp).padding(GAP_DP.dp),
            verticalArrangement = Arrangement.spacedBy(GAP_DP.dp),
        ) {
            val candModifier = if (controller.candExpanded) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth().height(CAND_BAR_H_DP.dp)
            }
            CandArea(controller, candModifier, onHideKb)
            if (!controller.candExpanded) {
                Row(
                    Modifier.fillMaxWidth().height(KEY_AREA_H_DP.dp),
                    horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp),
                ) {
                    PinyinCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                    Grid(controller, Modifier.weight(0.7f).fillMaxHeight())
                    FuncCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                }
                Bottom(controller, onNum, onToggleKb, onSymbols, Modifier.fillMaxWidth().height(KEY_H_DP.dp))
            }
        }
        // 悬浮拼音串气泡：候选栏上方左贴边，不占布局流（对齐百度：候选行/键行位置不动）。
        if (controller.hasPinyin && !controller.candExpanded) {
            PinyinBubble(controller, Modifier.align(Alignment.TopStart).padding(start = GAP_DP.dp))
        }
    }
}

// ---- 候选区（拼音串 + 候选行/面板；空态 → 联想行/工具条） ----

@Composable
fun CandArea(controller: NineKeyController, modifier: Modifier, onHideKb: () -> Unit = {}) {
    if (controller.hasPinyin) {
        // 拼音串已移到悬浮气泡（键盘根 Box），候选行/面板独占候选栏，不占流。
        Box(modifier) {
            when {
                controller.es.cands.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text("（无匹配）", fontSize = 14.sp, color = Color(0xFFAAAAAA)) }
                controller.candExpanded -> ExpandedPanel(controller, Modifier.fillMaxSize())
                else -> CollapsedCand(controller, Modifier.fillMaxSize())
            }
        }
    } else if (controller.suggestions.isNotEmpty()) {
        Box(modifier) { AssocRow(controller) }
    } else {
        Box(modifier) { ToolButtons(controller, onHideKb) }
    }
}

/** 拼音串气泡：已确认音节（汉字优先）+ 未确认 rest 读音（空格转 '）。悬浮于候选栏上方，不占流。 */
@Composable
fun PinyinBubble(controller: NineKeyController, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFE5E6E7))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val picks = enginePicks(controller.es)
        picks.forEachIndexed { idx, p ->
            if (idx > 0) Text("'", color = KbColors.CandText, fontSize = 12.sp)
            Text(p.hanzi ?: p.syl, color = KbColors.CandBlue, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
        val rest = engineRest(controller.es)
        if (rest.isNotEmpty()) {
            if (picks.isNotEmpty()) Text("'", color = KbColors.CandText, fontSize = 12.sp)
            Text(
                restDisplay(controller.es, controller.scheme, controller.rerankedOrder).replace(" ", "'"),
                color = KbColors.CandText, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 收起态候选行：横向滚动候选 + 展开箭头。 */
@Composable
fun CollapsedCand(controller: NineKeyController, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 重排生效时按 rerankedOrder 渲染（显示序）；点击映射回真实候选索引。
            val shown = displayCands(controller.es, controller.rerankedOrder)
            shown.forEachIndexed { i, c ->
                val realIdx = controller.rerankedOrder?.get(i) ?: i
                Text(
                    c.text,
                    fontSize = 16.5.sp,
                    color = if (i == 0) KbColors.CandBlue else KbColors.CandText,
                    fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.clickable { controller.commitAt(realIdx) },
                )
            }
        }
        Box(
            Modifier.width(30.dp).fillMaxHeight().clickable { controller.tap(); controller.expandCandidates(true) },
            contentAlignment = Alignment.Center,
        ) { Text("⌄", fontSize = 14.sp, color = KbColors.Chevron) }
    }
}

/** 展开面板：拼音列（可 pin/pick）+ 返回 + 候选换行网格。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpandedPanel(controller: NineKeyController, modifier: Modifier) {
    Row(modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.weight(0.15f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(GAP_DP.dp), // 返回与拼音列留键隙（对齐底行"符"的间距）
        ) {
            // 返回 = 拼音格的 1 格高（拼音列 4 格 + 返回 1 格 = 5 等分）。
            PinyinCol(controller, Modifier.weight(4f).fillMaxWidth())
            KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.tap(); controller.expandCandidates(false) }) {
                Text("返回", fontSize = 14.625.sp, color = KbColors.CandText)
            }
        }
        FlowRow(
            Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val shown = displayCands(controller.es, controller.rerankedOrder)
            shown.forEachIndexed { i, c ->
                val realIdx = controller.rerankedOrder?.get(i) ?: i
                Text(
                    c.text,
                    fontSize = 16.5.sp,
                    color = KbColors.CandText,
                    modifier = Modifier.clickable { controller.commitAt(realIdx) }.padding(horizontal = 4.dp, vertical = 2.dp),
                )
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
        Text("联", fontSize = 11.25.sp, color = Color(0xFF9E9EA6), modifier = Modifier.padding(horizontal = 2.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            controller.suggestions.forEach { w ->
                Text(w, fontSize = 16.5.sp, color = KbColors.CandText, modifier = Modifier.clickable { controller.commitAssoc(w) })
            }
        }
        Text("×", fontSize = 18.sp, color = Color(0xFF9E9EA6), modifier = Modifier.clickable { controller.tap(); controller.closeSuggestions() })
    }
}

/** 空态工具条：声韵开关 + AI（模型就绪后可用；状态栏显示 ready/loading/failed）+ 收起键盘。 */
@Composable
fun ToolButtons(controller: NineKeyController, onHideKb: () -> Unit = {}) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("⌨", fontSize = 16.sp, color = Color(0xFF5B5F66))
        Text(
            "声韵",
            fontSize = 11.25.sp,
            color = if (controller.keyHints) KbColors.Blue else Color(0xFF9E9EA6),
            fontWeight = if (controller.keyHints) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clickable { controller.toggleHints() }.padding(horizontal = 6.dp, vertical = 4.dp),
        )
        Text(
            "AI",
            fontSize = 11.25.sp,
            color = if (controller.aiRerank) KbColors.Blue else Color(0xFF9E9EA6),
            fontWeight = if (controller.aiRerank) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clickable { controller.toggleAiRerank() }.padding(horizontal = 6.dp, vertical = 4.dp),
        )
        // 收起键盘（与系统键盘收起图标一致的 chevron-down）。
        Box(
            Modifier.size(28.dp)
                .clickable { onHideKb() }
                .semantics { contentDescription = "收起键盘" },
            contentAlignment = Alignment.Center,
        ) {
            HideKeyboardIcon(Modifier.size(14.dp))
        }
    }
}

/** 收起键盘图标：向下 chevron（与系统收起键一致的样式）。 */
@Composable
private fun HideKeyboardIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val w = size.width
        val h = size.height
        val color = Color(0xFF5B5F66)
        drawLine(color, Offset(w * 0.2f, h * 0.35f), Offset(w * 0.5f, h * 0.68f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.8f, h * 0.35f), Offset(w * 0.5f, h * 0.68f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

// ---- 键区 ----

/** 九键字母面板：数字 + 字母（可选声韵提示）。 */
@Composable
fun Grid(controller: NineKeyController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        for (row in 0..2) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp),
            ) {
                for (col in 0..2) {
                    val d = (row * 3 + col + 1).toString()
                    GridKey(d, controller, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
fun GridKey(d: String, controller: NineKeyController, modifier: Modifier) {
    KeySurface(modifier, KbColors.Key, onClick = { controller.onKey(d) }) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(d, fontSize = 9.75.sp, color = KbColors.Sub, modifier = Modifier.padding(top = 6.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                GridKeyContent(d, controller)
            }
        }
    }
}

/** 键面内容：声韵 hint（声母蓝/韵母灰）或字母标签（无 hint）。 */
@Composable
fun GridKeyContent(d: String, controller: NineKeyController) {
    val h = keyHint(controller.scheme, d)
    if (!controller.keyHints || h == null) {
        val label = GRID_LABELS[d]
        if (label != null) Text(label, fontSize = 18.sp, color = KbColors.Text)
    } else {
        val parts = h.split("|")
        val ini = parts.getOrElse(0) { "" }
        val fin = parts.getOrElse(1) { "" }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (ini.isNotEmpty()) Text(ini, fontSize = 10.125.sp, color = KbColors.CandBlue)
            if (fin.isNotEmpty()) Text(fin, fontSize = 10.125.sp, color = KbColors.Sub)
        }
    }
}

/** 功能列：退格 / 重输 / 0（可选声韵提示）。 */
@Composable
fun FuncCol(controller: NineKeyController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { controller.backspace() }) {
            BackspaceIcon()
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.tap(); controller.clearAll() }) {
            Text("重输", fontSize = 16.125.sp, color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.onKey("0") }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("0", fontSize = 16.125.sp, color = KbColors.CandText)
                val h = keyHint(controller.scheme, "0")
                if (controller.keyHints && h != null) {
                    val parts = h.split("|")
                    Text(parts.getOrElse(0) { "" } + parts.getOrElse(1) { "" }, fontSize = 7.5.sp, color = KbColors.Sub)
                }
            }
        }
    }
}

/** 拼音列：缓冲空→常用符号；有完整音节块→该块音节；否则→声母。每项固定 1/4 高、顶对齐，超出可上下滚动（对齐 web）。 */
@Composable
fun PinyinCol(controller: NineKeyController, modifier: Modifier) {
    val rest = engineRest(controller.es)
    // (label, 动作) 列表：符号 / 音节 / 声母（空声母显示"零"）。
    val items: List<Pair<String, () -> Unit>> =
        if (rest.isEmpty()) {
            COMMON_SYMBOLS.map { ch -> ch to { controller.symbol(ch) } }
        } else {
            val chunk = engineCurrentChunk(controller.es)
            val init = engineCurrentInit(controller.es)
            if (chunk != null) {
                syllablesOf(controller.scheme, chunk, 8)
                    .filter { init == null || initialOf(controller.scheme, it) == init }
                    .map { syl -> syl to { controller.pick(syl) } }
            } else {
                initialsOf(controller.scheme, rest)
                    .map { ini -> (if (ini == "") "零" else ini) to { controller.pin(ini) } }
            }
        }
    LazyColumn(
        modifier.clip(shape).background(KbColors.Gray).padding(4.dp),
    ) {
        items(items) { (label, action) ->
            Box(
                Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable { action() },
                contentAlignment = Alignment.Center,
            ) {
                // 全角标点墨迹在 em 格左半（排版惯例），容器居中后视觉偏左 ~12px，右移补偿。
                val shift = if (label in COMMON_SYMBOLS) Modifier.offset(x = 3.5.dp) else Modifier
                Text(label, fontSize = 14.625.sp, color = KbColors.CandText, modifier = shift)
            }
        }
    }
}

/** 底行：符 | 123 | 空格 | 中/英 | 确认（蓝）。 */
@Composable
fun Bottom(
    controller: NineKeyController,
    onNum: () -> Unit,
    onToggleKb: () -> Unit,
    onSymbols: () -> Unit,
    modifier: Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); onSymbols() }) {
            Text("符", fontSize = 16.5.sp, color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); onNum() }) {
            Text("123", fontSize = 16.5.sp, color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(3.49f).fillMaxHeight(), KbColors.Key, onClick = { controller.space() }) {
            MicIcon()
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); onToggleKb() }) {
            Text("中/英", fontSize = 16.5.sp, color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1.61f).fillMaxHeight(), KbColors.Blue, onClick = { controller.confirmPinyin() }) {
            Text("确认", fontSize = 16.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ---- 通用键面（圆角 + 按压反馈） ----

@Composable
fun KeySurface(
    modifier: Modifier,
    bg: Color,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier.clip(shape).background(if (pressed) darken(bg) else bg)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 长按连续重复键面（退格）：单击立即删除一次；长按 500ms 后每 60ms 连续重复，松手取消。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RepeatKeySurface(
    modifier: Modifier,
    bg: Color,
    onPress: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 单击由 onClick 立即处理（快速 tap 的 pressed 状态可能来不及触发协程）；
    // 长按（>500ms）由 pressed 循环接管：每 60ms 连续重复。
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(500)
            while (isActive) {
                onPress()
                delay(60)
            }
        }
    }
    Box(
        modifier.clip(shape).background(if (pressed) darken(bg) else bg)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = { onPress() },
                onLongClick = { },
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

private fun darken(c: Color): Color = Color(
    (c.red * 0.94f).coerceIn(0f, 1f),
    (c.green * 0.94f).coerceIn(0f, 1f),
    (c.blue * 0.94f).coerceIn(0f, 1f),
    c.alpha,
)

// ---- 图标（Canvas 近似 web SVG） ----

/** 退格图标：五边形 + ×（web BACKSPACE_ICON viewBox -28 -16 52 32）。 */
@Composable
fun BackspaceIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        val path = Path().apply {
            moveTo(w * 0.077f, h * 0.156f)
            lineTo(w * 0.615f, h * 0.156f)
            lineTo(w * 0.865f, h * 0.5f)
            lineTo(w * 0.615f, h * 0.844f)
            lineTo(w * 0.077f, h * 0.844f)
            close()
        }
        drawPath(path, color = KbColors.CandText, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(KbColors.CandText, Offset(w * 0.385f, h * 0.344f), Offset(w * 0.615f, h * 0.656f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(KbColors.CandText, Offset(w * 0.615f, h * 0.344f), Offset(w * 0.385f, h * 0.656f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

/** 麦克风图标（web MIC_ICON viewBox -24 -28 48 60）：胶囊 + 杯弧 + 底座。 */
@Composable
fun MicIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        val color = KbColors.CandText
        // 胶囊（收音头）
        drawRoundRect(
            color, topLeft = Offset(w * 0.25f, h * 0.067f), size = Size(w * 0.5f, h * 0.5f),
            cornerRadius = CornerRadius(w * 0.25f), style = Stroke(width = stroke),
        )
        // 杯弧（下半圆）
        val r = w * 0.396f
        val cx = w * 0.5f
        val cy = h * 0.5f
        drawArc(
            color, startAngle = 0f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(cx - r, cy - r), size = Size(r * 2f, r * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        // 底座
        drawLine(color, Offset(cx, h * 0.783f), Offset(cx, h * 0.9f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.271f, h * 0.9f), Offset(w * 0.729f, h * 0.9f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}
