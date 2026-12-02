// NineKeyKeyboard.kt — 中文九键键盘 Compose 组件树（移植自 web/src/ui/NineKeys.tsx + CandArea/PinyinCol/helpers 的渲染层）。
//   AI 重排生效时按 rerankedOrder 渲染（displayCands），点击映射真实索引；AI 按钮开/关。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

import com.xna.lattice.R
import com.xna.lattice.ImeStatusBus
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
import kotlin.math.abs

internal val shape = RoundedCornerShape(KEY_RADIUS_DP.dp)

/** 九键键盘根：候选区（可展开成面板）+ 键区 + 底行（纯 285dp 内容；底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun NineKeyKeyboard(
    controller: NineKeyController,
    /** 切面板（Deps.openPanel 集中覆盖面板来源栈规则；九键内部切换前自己 clearAll，不塞给 Deps）。 */
    setPanel: (KbPanel) -> Unit,
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    // 九键切面板前清空拼音/候选（九键的事九键管）。
    val open: (KbPanel) -> Unit = { p -> controller.clearAll(); setPanel(p) }
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().background(KbColors.Bg)
                .height(m.totalH.dp),
            // 候选栏→键区间距用 candGap（百度候选栏几乎贴键区 4px），键区上缘与 26 键对齐。
            // 横向 padding 已下放到各键区（根容器不 pad，避免共享全宽工具条受键区间隙影响而抖动）。
            verticalArrangement = Arrangement.spacedBy(m.candGap.dp),
        ) {
            val candModifier = if (controller.candExpanded) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth().height(m.candH.dp)
            }
            CandArea(controller, candModifier, onHideKb, open)
            if (!controller.candExpanded) {
                // 键区：3 网格行 + 底行，行间用 gapY9（百度数字键纵隙）；键区整体 weight 撑满 = 26 键键区高。
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(m.gapY9.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                        horizontalArrangement = Arrangement.spacedBy(gapX),
                    ) {
                        PinyinCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                        Grid(controller, Modifier.weight(0.7f).fillMaxHeight())
                        FuncCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                    }
                    // 底行与网格行同高（百度数字行高 rowH9，非 QWERTY 行高 keyH）。
                    Bottom(controller, open, Modifier.fillMaxWidth().height(m.rowH9.dp).padding(horizontal = gapX))
                }
            }
        }
    }
}

// ---- 候选区（拼音串 + 候选行/面板；空态 → 联想行/工具条） ----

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
                onHideKb,
                onEmoji = { openPanel(KbPanel.Emoji) },
                onSettings = { openPanel(KbPanel.Settings) },
                onCursor = { openPanel(KbPanel.Cursor) },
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
                            val realIdx = item?.let { controller.rerankedOrder?.get(ri * 4 + ci) ?: (ri * 4 + ci) }
                            Box(
                                Modifier.weight(1f).fillMaxHeight().background(Color.White)
                                    .then(if (item != null) Modifier.clickable { controller.commitAt(realIdx!!) } else Modifier)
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
        ToolIcon(R.drawable.bd_toolbar_keyboard)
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
        ToolIcon(R.drawable.bd_toolbar_voice)
        ToolIcon(R.drawable.bd_toolbar_read)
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
private fun ToolIcon(res: Int, modifier: Modifier = Modifier) {
    Image(
        painterResource(res), contentDescription = null,
        modifier = modifier.size(21.dp),
    )
}

// ---- 键区 ----

/** 九键字母面板：数字 + 字母（可选声韵提示）。 */
@Composable
fun Grid(controller: NineKeyController, modifier: Modifier) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(m.gapY9.dp)) {
        for (row in 0..2) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gapX),
            ) {
                for (col in 0..2) {
                    val d = (row * 3 + col + 1).toString()
                    GridKey(d, controller, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

/** 九键数字键：点按 → 拼音组合；上划 → 直接上屏该数字。手势同 QwertyKey（垂直主导、>12dp 阈值）。 */
@Composable
fun GridKey(d: String, controller: NineKeyController, modifier: Modifier) {
    var pressed by remember { mutableStateOf(false) }
    // 上划阈值 ≈ 1/4 键高（约 12dp），上滑 + 垂直主导才触发（避免横滑/抖动误触）。
    val swipeThresh = with(LocalDensity.current) { 12.dp.toPx() }
    Box(
        modifier.clip(shape).background(if (pressed) darken(KbColors.Key) else KbColors.Key)
            .pointerInput(d) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    var swiped = false
                    var totalDy = 0f
                    var totalDx = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first { it.id == down.id }
                        if (change.changedToUp()) {
                            if (!swiped) controller.onKey(d) // 未上划 → 点按（拼音组合）
                            pressed = false
                            break
                        }
                        totalDy += change.positionChange().y
                        totalDx += change.positionChange().x
                        if (!swiped && totalDy < -swipeThresh && abs(totalDy) > abs(totalDx)) {
                            swiped = true
                            controller.digit(d) // 上划 → 直接上屏数字
                            pressed = false
                        }
                        if (swiped) change.consume()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val h = keyHint(controller.scheme, d)
        if (controller.keyHints && h != null) {
            // 声韵提示：声母上 / 数字中 / 韵母下。键分 3 等份 + 字号随键高缩放（声韵 0.22、数字 0.21，数字灰）
            // → 小屏/高密度（keyH 小）也不截断，且数字较小、以声韵母为主。
            val parts = h.split("|")
            val ini = parts.getOrElse(0) { "" }
            val fin = parts.getOrElse(1) { "" }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val kh = maxHeight.value
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (ini.isNotEmpty()) Text(ini, fontSize = fixedSp(kh * 0.22f), color = KbColors.CandBlue)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(d, fontSize = fixedSp(kh * 0.21f), color = KbColors.Sub)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (fin.isNotEmpty()) Text(fin, fontSize = fixedSp(kh * 0.22f), color = KbColors.Text)
                    }
                }
            }
        } else {
            // 无声韵提示：数字上 / 字母标签中。
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(d, fontSize = fixedSp(9.75f), color = KbColors.Sub, modifier = Modifier.padding(top = 6.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val label = GRID_LABELS[d]
                    if (label != null) Text(label, fontSize = fixedSp(18f), color = KbColors.Text)
                }
            }
        }
    }
}

/** 功能列：退格 / 重输 / 0（可选声韵提示）。 */
@Composable
fun FuncCol(controller: NineKeyController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(kbMetrics().gapY9.dp)) {
        RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { controller.backspace() }, onSwipeUp = { controller.clearInputField() }) {
            BackspaceIcon()
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.tap(); controller.clearAll() }) {
            Text("重输", fontSize = fixedSp(16.125f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.onKey("0") }) {
            val h = keyHint(controller.scheme, "0")
            if (controller.keyHints && h != null) {
                // 与网格键同款：键分 3 等份 + 字号随键高缩放（数字 0.20 灰、声韵 0.17，窄键更小）→ 居中不偏上、小屏不截断。
                val parts = h.split("|")
                val ini = parts.getOrElse(0) { "" }
                val fin = parts.getOrElse(1) { "" }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val kh = maxHeight.value
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (ini.isNotEmpty()) Text(ini, fontSize = fixedSp(kh * 0.17f), color = KbColors.CandBlue)
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("0", fontSize = fixedSp(kh * 0.20f), color = KbColors.Sub)
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (fin.isNotEmpty()) Text(fin, fontSize = fixedSp(kh * 0.17f), color = KbColors.Text)
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("0", fontSize = fixedSp(16.125f), color = KbColors.CandText)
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
                Text(label, fontSize = fixedSp(14.625f), color = KbColors.CandText, modifier = shift)
            }
        }
    }
}

/** 中/英切换键标签：激活语言字大/黑、未激活字小/灰（对齐百度实拍：激活≈14.7sp、未激活≈5.2sp、
 *  灰 #666768）。单 Text + AnnotatedString 多字号 span，同一基线渲染（Row 底对齐对不同字号盒度量不可靠）。 */
@Composable
fun LangToggleLabel(activeCn: Boolean, modifier: Modifier = Modifier) {
    val gray = Color(0xFF666768)
    val big = fixedSp(14.7f)
    val small = fixedSp(5.2f)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontSize = if (activeCn) big else small, color = if (activeCn) KbColors.CandText else gray)) { append("中") }
            withStyle(SpanStyle(fontSize = small, color = gray)) { append("/") }
            withStyle(SpanStyle(fontSize = if (activeCn) small else big, color = if (activeCn) gray else KbColors.CandText)) { append("英") }
        },
        modifier = modifier,
    )
}

/** 底行：符 | 123 | 空格 | 中/英 | 确认（蓝）。 */
@Composable
fun Bottom(
    controller: NineKeyController,
    openPanel: (KbPanel) -> Unit,
    modifier: Modifier,
) {
    val gapX = kbMetrics().gapX9.dp
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gapX)) {
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Symbols) }) {
            Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Num) }) {
            Text("123", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(3.49f).fillMaxHeight(), KbColors.Key, onClick = { controller.space() }) {
            MicIcon()
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Qwerty) }) {
            LangToggleLabel(activeCn = true) // 九键=中文态：中 激活
        }
        // 右下键随态切换（百度）：有拼音=确认；无拼音=输入框动作（搜索/发送/前往…），无动作则回车箭头。
        val imeAction by ImeStatusBus.imeAction
        val actionLabel = if (controller.hasPinyin) null else editorActionLabel(imeAction)
        KeySurface(Modifier.weight(1.61f).fillMaxHeight(), KbColors.Blue, onClick = { controller.confirmPinyin() }) {
            when {
                controller.hasPinyin ->
                    Text("确认", fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                actionLabel != null ->
                    Text(actionLabel, fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                else ->
                    Image(
                        painterResource(R.drawable.bd_enter), contentDescription = null,
                        modifier = Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White),
                    )
            }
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

/** 长按连续重复键面（退格）：单击立即删除一次；长按 500ms 后每 60ms 连续重复，松手取消。
 *  onSwipeUp 非空时支持上划手势（垂直主导 + 向上超阈值）→ 触发回调（如退格上划清空输入框）；
 *  上划不触发单击/长按重复。 */
@Composable
fun RepeatKeySurface(
    modifier: Modifier,
    bg: Color,
    onPress: () -> Unit,
    onSwipeUp: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var longPressed by remember { mutableStateOf(false) }
    // 上划阈值 ≈ 16dp（约 1/4 键高）：垂直主导且向上超阈值才触发，避免横滑/抖动误触。
    val swipeThresh = with(LocalDensity.current) { 16.dp.toPx() }
    // 长按重复：pressed 期间 500ms 后每 60ms 一次；pressed 结束（松手/上划）自动取消。
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(500)
            longPressed = true
            while (isActive) {
                onPress()
                delay(60)
            }
        } else {
            longPressed = false
        }
    }
    Box(
        modifier.clip(shape).background(if (pressed) darken(bg) else bg)
            .pointerInput(onSwipeUp, onPress) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    longPressed = false
                    var swiped = false
                    var totalDy = 0f
                    var totalDx = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.changedToUp()) {
                            if (!swiped && !longPressed) onPress() // 未划动且未长按 → 单击删除一次
                            pressed = false
                            break
                        }
                        totalDy += change.positionChange().y
                        totalDx += change.positionChange().x
                        // 上划（垂直主导 + 向上超阈值）→ onSwipeUp，不触发点击/长按。
                        if (onSwipeUp != null && !swiped && abs(totalDy) > abs(totalDx) && totalDy < -swipeThresh) {
                            swiped = true
                            change.consume()
                            pressed = false
                            onSwipeUp()
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

internal fun darken(c: Color): Color = Color(
    (c.red * 0.94f).coerceIn(0f, 1f),
    (c.green * 0.94f).coerceIn(0f, 1f),
    (c.blue * 0.94f).coerceIn(0f, 1f),
    c.alpha,
)

// ---- 图标（百度 PNG drawable，见 docs/baidu-keyboard-layout.md §3.6）----

/** 退格图标：百度空心描边五边形 + ×（bd_delete 蓝灰 #8898B0），tint 近黑对齐实机 v35。 */
@Composable
fun BackspaceIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Image(painterResource(R.drawable.bd_delete), contentDescription = null,
        modifier = modifier, colorFilter = ColorFilter.tint(Color(0xFF232323)))
}

/** 空格/语音图标（百度 ic_input_voice_t：深色麦克风 + 浅灰圆角括弧）。 */
@Composable
fun MicIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Image(painterResource(R.drawable.bd_voice), contentDescription = null, modifier = modifier)
}

// ---- 光标控制面板（工具栏 `‹I›` toggle；百度光标面板复刻：方向盘 + 选择 + 剪贴板）----

/** 光标控制面板（KbPanel.Cursor 分发）：header（标题+返回）+ 内容（方向盘 + 选择 + 剪贴板）。
 *  打开/关闭自动复位面板状态（DisposableEffect）：清拼音组合 + 复位选择/剪贴板态，无需调用方/openPanel 处理。 */
@Composable
fun CursorPanel(controller: NineKeyController, onClose: () -> Unit) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    // 面板自管状态：进入/离开自动复位（下次打开干净；不残留上次选择/剪贴板展开）。
    DisposableEffect(Unit) {
        controller.resetCursorPanel()
        onDispose { controller.resetCursorPanel() }
    }
    PanelShell {
        OverlayHeader("光标控制", onClose)
        Spacer(Modifier.height(m.candGap.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
            verticalArrangement = Arrangement.spacedBy(m.gapY9.dp),
        ) {
            // 剪贴板历史行（「剪贴板」按钮展开；横向滚动候选 + × 关闭）。
            if (controller.clipHistoryOpen && controller.clipHistory.isNotEmpty()) {
                ClipHistoryRow(controller, Modifier.fillMaxWidth().height(m.candH.dp))
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                // 左半：方向盘 + 底部行首/行尾（左半 ≈ 2/3 宽，对齐百度 0.67:0.33）。
                Column(Modifier.weight(2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    WheelPad(controller, Modifier.weight(3.8f).fillMaxWidth())
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Key, onClick = { controller.cursorHome() }) {
                            LineEndIcon(leading = true)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Key, onClick = { controller.cursorEnd() }) {
                            LineEndIcon(leading = false)
                        }
                    }
                }
                // 右半：3×2 网格（全选/退格、复制/回车、粘贴/剪贴板），灰底。
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { controller.cursorSelectAll() }) {
                            Text("全选", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        RepeatKeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onPress = { controller.cursorBackspace() }, onSwipeUp = { controller.clearInputField() }) {
                            BackspaceIcon()
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { controller.cursorCopy() }) {
                            Text("复制", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { controller.cursorEnter() }) {
                            Image(
                                painterResource(R.drawable.bd_enter), contentDescription = null,
                                modifier = Modifier.size(20.dp), colorFilter = ColorFilter.tint(KbColors.CandText),
                            )
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { controller.cursorPaste() }) {
                            Text("粘贴", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { controller.toggleClipHistory() }) {
                            Text(
                                "剪贴板", fontSize = fixedSp(14.625f),
                                color = if (controller.clipHistoryOpen) KbColors.Blue else KbColors.CandText,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 方向盘：大圆 + ∧∨‹› 移光标 + 圆心「开始选择」（选择模式 toggle）。 */
@Composable
fun WheelPad(controller: NineKeyController, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dia = minOf(maxWidth.value, maxHeight.value) * 0.82f
        val circle = dia.dp
        Box(Modifier.size(circle).clip(CircleShape).background(Color(0xFFF4F4F4)), contentAlignment = Alignment.Center) {
            CursorArrow(CursorDir.Up, { controller.cursorMove(CursorDir.Up) },
                Modifier.align(Alignment.TopCenter).padding(top = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Down, { controller.cursorMove(CursorDir.Down) },
                Modifier.align(Alignment.BottomCenter).padding(bottom = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Left, { controller.cursorMove(CursorDir.Left) },
                Modifier.align(Alignment.CenterStart).padding(start = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Right, { controller.cursorMove(CursorDir.Right) },
                Modifier.align(Alignment.CenterEnd).padding(end = (dia * 0.07f).dp))
            // 圆心「开始选择」按钮：选择模式高亮（蓝底白字）。
            val sel = controller.cursorSelecting
            Box(
                Modifier.size(circle * 0.46f).clip(CircleShape)
                    .background(if (sel) KbColors.Blue else Color.White)
                    .border(1.dp, if (sel) KbColors.Blue else Color(0xFFD8D8D8), CircleShape)
                    .clickable { controller.toggleCursorSelect() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (sel) "取消选择" else "开始选择",
                    fontSize = fixedSp(dia * 0.082f),
                    color = if (sel) Color.White else Color(0xFF666768),
                )
            }
        }
    }
}

/** 方向盘方向箭头（V 形粗折线；点击移动光标一格）。 */
@Composable
private fun CursorArrow(dir: CursorDir, onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick)
            .semantics { contentDescription = "移动光标" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val sw = 2.6.dp.toPx()
            val c = KbColors.Chevron
            val cx = size.width / 2f
            val cy = size.height / 2f
            val reach = minOf(size.width, size.height) * 0.34f
            val half = reach * 0.62f
            when (dir) {
                CursorDir.Up -> {
                    drawLine(c, Offset(cx - reach, cy + half), Offset(cx, cy - half), sw, StrokeCap.Round)
                    drawLine(c, Offset(cx, cy - half), Offset(cx + reach, cy + half), sw, StrokeCap.Round)
                }
                CursorDir.Down -> {
                    drawLine(c, Offset(cx - reach, cy - half), Offset(cx, cy + half), sw, StrokeCap.Round)
                    drawLine(c, Offset(cx, cy + half), Offset(cx + reach, cy - half), sw, StrokeCap.Round)
                }
                CursorDir.Left -> {
                    drawLine(c, Offset(cx + half, cy - reach), Offset(cx - half, cy), sw, StrokeCap.Round)
                    drawLine(c, Offset(cx - half, cy), Offset(cx + half, cy + reach), sw, StrokeCap.Round)
                }
                CursorDir.Right -> {
                    drawLine(c, Offset(cx - half, cy - reach), Offset(cx + half, cy), sw, StrokeCap.Round)
                    drawLine(c, Offset(cx + half, cy), Offset(cx - half, cy + reach), sw, StrokeCap.Round)
                }
            }
        }
    }
}

/** 行首/行尾图标（竖线 + 箭头；leading=行首 `|←`，否则行尾 `→|`）。 */
@Composable
private fun LineEndIcon(leading: Boolean, modifier: Modifier = Modifier.size(30.dp, 20.dp)) {
    Canvas(modifier) {
        val sw = 2.6.dp.toPx()
        val c = KbColors.Chevron
        val inset = 3.dp.toPx()
        val midY = size.height / 2f
        val wing = 8.dp.toPx()
        if (leading) {
            // |←：竖线左，箭头尖朝左。
            drawLine(c, Offset(inset, inset), Offset(inset, size.height - inset), sw, StrokeCap.Round)
            val tipX = inset + 15.dp.toPx()
            drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY - wing * 0.72f), sw, StrokeCap.Round)
            drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY + wing * 0.72f), sw, StrokeCap.Round)
            drawLine(c, Offset(tipX, midY), Offset(tipX + wing * 1.5f, midY), sw, StrokeCap.Round)
        } else {
            // →|：箭头尖朝右，竖线右。
            drawLine(c, Offset(size.width - inset, inset), Offset(size.width - inset, size.height - inset), sw, StrokeCap.Round)
            val tipX = size.width - inset - 15.dp.toPx()
            drawLine(c, Offset(tipX, midY), Offset(tipX - wing, midY - wing * 0.72f), sw, StrokeCap.Round)
            drawLine(c, Offset(tipX, midY), Offset(tipX - wing, midY + wing * 0.72f), sw, StrokeCap.Round)
            drawLine(c, Offset(tipX, midY), Offset(tipX - wing * 1.5f, midY), sw, StrokeCap.Round)
        }
    }
}

/** 剪贴板历史行（「剪贴板」按钮展开）：横向滚动条目，点击粘贴该条；× 关闭。 */
@Composable
private fun ClipHistoryRow(controller: NineKeyController, modifier: Modifier) {
    Row(
        modifier.clip(shape).background(KbColors.Gray).padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            controller.clipHistory.forEach { t ->
                Box(
                    Modifier.fillMaxHeight().clickable { controller.cursorPasteHistory(t) }.padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t, fontSize = fixedSp(16f), color = KbColors.CandText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(
            Modifier.width(30.dp).fillMaxHeight().clickable { controller.closeClipHistory() }
                .semantics { contentDescription = "关闭剪贴板" },
            contentAlignment = Alignment.Center,
        ) {
            Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6))
        }
    }
}
