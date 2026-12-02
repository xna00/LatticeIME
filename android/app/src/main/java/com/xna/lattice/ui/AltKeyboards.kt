// AltKeyboards.kt — 英文 QWERTY / 数字 / 符号 面板（移植自 web/src/ui/Qwerty.tsx + NumKeyboard.tsx + SymbolKeyboard.tsx）。
//   三个面板均纯 editor 上屏（直接 host.commitText/backspaceChar），不碰九键 es。
//   键盘面板切换（KbPanel）由 LatticeImeRoot 持有；num/symbols 为覆盖面板，记住来源供「返回」。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

import com.xna.lattice.ImeStatusBus
import com.xna.lattice.ImeSettings
import com.xna.lattice.R
import kotlin.math.abs
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 键盘面板类型（web Keyboard：9keys/qwerty/num/symbols/emoji/settings；光标控制/剪贴板为 IME 面板）。 */
enum class KbPanel { Nine, Qwerty, Num, Symbols, Emoji, Settings, Cursor, Clip }

/** QWERTY 行2 缩进 = 横隙 × 此系数：使行2 键宽 = 行1 键宽 → s 落在 w/e 中线（标准阶梯错位）。
 *  推导 indent=(W-GX)/20=3.5503·GX（W=屏宽、GX=横隙）；随宽度缩放保持 s=(w+e)/2。 */
private const val ROW2_INDENT_GX = 3.5503f
/** 行3 ⇧/⌫ 键与字母键的 weight 比（旧 1.618→1.582）：使 z 中心对齐 s（横隙改小后重校）。 */
private const val SHIFT_WEIGHT = 1.582f

/** 百度键盘底部留白（底行下缘→屏幕底）：mars 110px/3.5≈31.4dp（9键 31.4 / 26键 30.6）。
 *  晶格默认改用此值（原系统 gesture nav 48dp 偏大），底部对齐百度。
 *  调试覆盖：ImeStatusBus.navHeightDp > 0 时改用该值（MainActivity 输入框可调）。 */
private const val BAIDU_NAV_H_DP = 31.4f

/** ⇧ 状态（web ShiftMode）：off↔lock（点一下直接锁定大写，再点回小写）。 */
private enum class ShiftMode { Off, Lock }

/** 键盘底部留白：默认百度对齐值（BAIDU_NAV_H_DP）；调试覆盖 ImeStatusBus.navHeightDp > 0 时用该值。
 *  IME 窗口 fitSides 不含 BOTTOM、不接收 bottom nav inset，故用百度固定值而非系统 nav（偏大）。 */
@Composable
fun navBarBottomDp(): Dp {
    val override = ImeStatusBus.navHeightDp.value
    return if (override > 0f) override.dp else BAIDU_NAV_H_DP.dp
}

/** 键盘根壳：背景 + 动态总高（百度分数链，各面板共用；纯内容，底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun PanelShell(content: @Composable ColumnScope.() -> Unit) {
    val m = kbMetrics()
    Column(
        Modifier.fillMaxWidth().background(KbColors.Bg)
            .height(m.totalH.dp),
        // 横向 padding 已下放到各键区（根容器不 pad，避免共享全宽工具条受键区间隙影响而抖动）。
        // 间距由各面板显式 Spacer 控制：候选栏→键区用 candGap（百度贴键区），键区→底行用 gapY。
        content = content,
    )
}

/** 点开面板统一 header：高 = 原工具栏行高（candH，「原来工具栏的位置是 header 的位置」），左标题 + 右返回按钮。
 *  覆盖面板（表情/设置/光标控制）顶部统一用；返回 = onBack（弹来源栈回原面板 / 关闭光标面板）。 */
@Composable
fun OverlayHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val m = kbMetrics()
    Row(
        modifier.fillMaxWidth().height(m.candH.dp).padding(horizontal = 25.2.dp), // 左右内边距与工具条一致（首内容对齐百度）
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, fontSize = fixedSp(16.5f), color = KbColors.CandText, fontWeight = FontWeight.SemiBold)
        // 返回按钮（28dp 触控盒，右对齐；内容描述供 kdump/无障碍）。
        Box(
            Modifier.size(28.dp)
                .clickable { onBack() }
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            BackArrowIcon()
        }
    }
}

/** 返回箭头图标（←，左尖 + 横线；对齐工具条图标大小）。 */
@Composable
private fun BackArrowIcon(modifier: Modifier = Modifier.size(21.dp)) {
    Canvas(modifier) {
        val sw = 2.4.dp.toPx()
        val c = KbColors.CandText
        val midY = size.height / 2f
        val tipX = size.width * 0.34f
        val wing = 7.dp.toPx()
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY - wing * 0.72f), sw, StrokeCap.Round)
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY + wing * 0.72f), sw, StrokeCap.Round)
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing * 1.6f, midY), sw, StrokeCap.Round)
    }
}

// ---- 英文 QWERTY ----

/** 英文 QWERTY 键盘（ascii 直上屏）。⇧ 状态为面板自身 UI 状态（每次挂载回 off）。 */
@Composable
fun QwertyKeyboard(
    host: NineKeyHost,
    controller: NineKeyController,
    /** 切面板（Deps.openPanel 集中覆盖面板来源栈规则）。 */
    setPanel: (KbPanel) -> Unit,
    onHideKb: () -> Unit = {},
) {
    val m = kbMetrics()
    val gapX = m.gapX.dp
    val imeAction by ImeStatusBus.imeAction
    val actionLabel = editorActionLabel(imeAction)
    var shift by remember { mutableStateOf(ShiftMode.Off) }
    val upper = shift != ShiftMode.Off
    val letter: (String) -> String = { if (upper) it.uppercase() else it }
    val pressKey: (String) -> Unit = { ch ->
        host.vibrate()
        host.commitText(ch)
    }
    // 上划输入上标符号、下划输入大写字母：均直接上屏（不触发 shift 回退）。
    val swipeChar: (String) -> Unit = { s -> host.vibrate(); host.commitText(s) }
    val cycleShift = { shift = if (shift == ShiftMode.Off) ShiftMode.Lock else ShiftMode.Off }
    PanelShell {
        Box(Modifier.fillMaxWidth().height(m.candH.dp)) {
            ToolButtons(onHideKb, onEmoji = { setPanel(KbPanel.Emoji) }, onSettings = { setPanel(KbPanel.Settings) },
                onCursor = { setPanel(KbPanel.Cursor) })
        }
        Spacer(Modifier.height(m.candGap.dp))
        // 键区 3 行
        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(m.gapY.dp)) {
            QwertyRow(QWERTY_ROWS[0], QWERTY_SUP_ROW0, letter, pressKey, swipeChar, indent = false, gapX)
            QwertyRow(QWERTY_ROWS[1], QWERTY_SUP_ROW1, letter, pressKey, swipeChar, indent = true, gapX)
            // 行3：⇧ zxcvbnm ⌫。Shift/⌫ 加宽（weight SHIFT_WEIGHT ≈ 行2 缩进比），使 7 个字母与行2 等宽、
            // z/x/c… 中线对齐 s/d/f…（标准 QWERTY 阶梯错位，z 在 s 正下方）。
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = gapX), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                ShiftKey(shift, { host.vibrate(); cycleShift() }, Modifier.weight(SHIFT_WEIGHT).fillMaxHeight())
                QWERTY_ROWS[2].forEachIndexed { i, ch ->
                    QwertyKey(ch, QWERTY_SUP_ROW2.getOrNull(i), letter(ch), { pressKey(letter(ch)) }, swipeChar, Modifier.weight(1f).fillMaxHeight())
                }
                RepeatKeySurface(Modifier.weight(SHIFT_WEIGHT).fillMaxHeight(), KbColors.Gray, onPress = { host.vibrate(); host.backspaceChar() }, onSwipeUp = { host.vibrate(); host.clearInput() }, desc = "退格") {
                    BackspaceIcon()
                }
            }
        }
        Spacer(Modifier.height(m.gapY.dp))
        // 底行：符 123 , 空格(麦) . 中/英 ⏎（蓝），按 reference/qwerty.svg
        Row(Modifier.fillMaxWidth().height(m.keyH.dp).padding(horizontal = gapX), horizontalArrangement = Arrangement.spacedBy(gapX)) {
            KeySurface(Modifier.weight(146f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); setPanel(KbPanel.Symbols) }) { Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
            KeySurface(Modifier.weight(146f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); setPanel(KbPanel.Num) }) { Text("123", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
            KeySurface(Modifier.weight(93f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(",") }) { Text(",", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
            KeySurface(Modifier.weight(265f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(" ") }, desc = "空格") { MicIcon() }
            KeySurface(Modifier.weight(93f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(".") }) { Text(".", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
            KeySurface(Modifier.weight(108f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); setPanel(KbPanel.Nine) }, desc = "中英") { LangToggleLabel(activeCn = false) } // Qwerty=英文态：英 激活
            KeySurface(Modifier.weight(147f).fillMaxHeight(), KbColors.Blue, onClick = { host.vibrate(); host.performImeAction() }, desc = "回车") {
                if (actionLabel != null) {
                    Text(actionLabel, fontSize = fixedSp(15f), color = Color.White, fontWeight = FontWeight.SemiBold)
                } else {
                    Image(painterResource(R.drawable.bd_enter), contentDescription = null,
                        modifier = Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White))
                }
            }
        }
    }
}

/** QWERTY 单行（行1/2 带右上角上标；行2 左缩进 = ROW2_INDENT_GX×横隙 ≈ web px-[5%]）。 */
@Composable
private fun ColumnScope.QwertyRow(
    chars: List<String>,
    sups: List<String>?,
    letter: (String) -> String,
    pressKey: (String) -> Unit,
    onSwipe: (String) -> Unit,
    indent: Boolean,
    gapX: Dp,
) {
    Row(
        Modifier.weight(1f).fillMaxWidth()
            // 行2 缩进随横隙等比：使行2 键宽 = 行1 键宽 → s 落在 w/e 中线（标准 QWERTY 阶梯错位，s=(w+e)/2）。
            // 基础横向 padding = gapX（原根 PanelShell 提供，现已下放本行）。
            .padding(horizontal = gapX + (if (indent) gapX * ROW2_INDENT_GX else 0.dp)),
        horizontalArrangement = Arrangement.spacedBy(gapX),
    ) {
        chars.forEachIndexed { i, ch ->
            QwertyKey(ch, sups?.getOrNull(i), letter(ch), { pressKey(letter(ch)) }, onSwipe, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** QWERTY 字母键（主字母居中 + 可选上标提示；上划输入上标符号、下划输入大写字母）。
 *  手势：press → 上/下滑超阈值（垂直主导）→ 上标/大写；否则松手 → 点按字母。 */
@Composable
private fun QwertyKey(ch: String, sup: String?, display: String, onClick: () -> Unit, onSwipe: (String) -> Unit, modifier: Modifier) {
    // 无上标兜底分支（当前三行均有上标，实际不走此路径）：简单点击，不含划动手势。
    if (sup == null) {
        KeySurface(modifier, KbColors.Key, onClick) {
            Text(display, fontSize = fixedSp(17.25f), color = KbColors.CandText, modifier = Modifier.align(Alignment.Center))
        }
        return
    }
    var pressed by remember { mutableStateOf(false) }
    // 手势闭包经 rememberUpdatedState 引用最新值：shift 切换（onClick/onSwipe 换新 lambda）时
    // pointerInput(sup) 不重启，但上/下划与点按仍走当前 shift 态的字符，避免捕获旧闭包（如大写锁定关闭后仍出大写）。
    val curOnClick by rememberUpdatedState(onClick)
    val curOnSwipe by rememberUpdatedState(onSwipe)
    // 上/下划阈值 ≈ 1/4 键高（约 12dp），垂直主导才触发（避免横滑/抖动误触）。
    val swipeThresh = with(LocalDensity.current) { 12.dp.toPx() }
    Box(
        modifier.clip(shape).background(if (pressed) darken(KbColors.Key) else KbColors.Key)
            .pointerInput(sup) {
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
                            if (!swiped) curOnClick() // 未划动 → 点按字母
                            pressed = false
                            break
                        }
                        totalDy += change.positionChange().y
                        totalDx += change.positionChange().x
                        if (!swiped && abs(totalDy) > abs(totalDx)) {
                            if (totalDy < -swipeThresh) { swiped = true; curOnSwipe(sup); pressed = false } // 上划 → 上标符号
                            else if (totalDy > swipeThresh) { swiped = true; curOnSwipe(ch.uppercase()); pressed = false } // 下划 → 大写字母
                        }
                        if (swiped) change.consume()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // 上标/字母均居中（百度实测上标≈15-19%、字母≈55-61%；weight 1:4 + 内容 offset 微调：
        // 上标下移 3dp、字母上移 3dp → 上标≈16%、字母≈54%）。
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(sup, fontSize = fixedSp(9.75f), color = KbColors.Sub, modifier = Modifier.offset(y = 3.dp))
            }
            Box(Modifier.weight(4f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(display, fontSize = fixedSp(17.25f), color = KbColors.CandText, modifier = Modifier.offset(y = (-3).dp))
            }
        }
    }
}

/** ⇧ 键：off 灰空心 / lock 蓝底白实心（百度 shift_key 图标两态）。 */
@Composable
private fun ShiftKey(mode: ShiftMode, onClick: () -> Unit, modifier: Modifier) {
    val bg: Color; val icon: Int; val tint: Color?
    when (mode) {
        ShiftMode.Off -> { bg = KbColors.Gray; icon = R.drawable.bd_shift_unshifted; tint = Color(0xFF232323) }
        ShiftMode.Lock -> { bg = KbColors.Blue; icon = R.drawable.bd_shift_active; tint = Color.White }
    }
    KeySurface(modifier, bg, onClick, desc = "Shift") {
        Image(painterResource(icon), contentDescription = null,
            modifier = Modifier.size(22.dp),
            colorFilter = tint?.let { ColorFilter.tint(it) })
    }
}

// ---- 数字 ----

/** 数字面板左列常用符号（加减乘除/百分号/等号/人民币；每个占约 1/4 左列高，可上下滚动）。 */
private val NUM_COMMON_SYMBOLS = listOf("+", "-", "×", "÷", "%", "=", "¥")

/** 数字面板：候选区 + 数字网格(1-9)/功能列(⌫ . @) + 底行(符 返回 0 空格 确认)。 */
@Composable
fun NumKeyboard(
    host: NineKeyHost,
    controller: NineKeyController,
    /** 切面板（Deps.openPanel 集中覆盖面板来源栈规则）。 */
    setPanel: (KbPanel) -> Unit,
    /** 返回上一面板（进数字前的来源；由 Deps 传 openPanel 返回）。 */
    onBack: () -> Unit,
    onHideKb: () -> Unit = {},
) {
    val m = kbMetrics()
    val gapX = m.gapX.dp
    val imeAction by ImeStatusBus.imeAction
    val actionLabel = editorActionLabel(imeAction)
    PanelShell {
        Box(Modifier.fillMaxWidth().height(m.candH.dp)) {
            ToolButtons(onHideKb, onEmoji = { setPanel(KbPanel.Emoji) }, onSettings = { setPanel(KbPanel.Settings) },
                onCursor = { setPanel(KbPanel.Cursor) })
        }
        Spacer(Modifier.height(m.candGap.dp))
        // 4行×5列 grid：行1-3 键区、行4 底行；每行等高、列对齐。列宽按底行权重 [150,226,226,226,150]。
        // 符号区占左列 3 行（灰块可滚动），符键在行4列1；返回/0/空格与 7/8/9 同列。
        val colH = m.totalH - m.candH - m.candGap   // 键区 4 行总高（weight(1f) 撑满 candGap 以下）
        val rowH = (colH - 3f * m.gapX) / 4f        // 每行等高（行距=列距 gapX）
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                // 列1：符号区(3 行灰块可滚动) + 符键(1 行)
                Column(Modifier.weight(150f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    Column(
                        Modifier.fillMaxWidth().height((rowH * 3f + m.gapX * 2f).dp)
                            .clip(RoundedCornerShape(KEY_RADIUS_DP.dp)).background(KbColors.Gray)
                            .verticalScroll(rememberScrollState())
                    ) {
                        // 4 个符号（各占 1/4 区域高，紧贴无 gap）可上下滚动；不与数字行对齐。
                        NUM_COMMON_SYMBOLS.forEach { s ->
                            KeySurface(Modifier.fillMaxWidth().height(((rowH * 3f + m.gapX * 2f) / 4f).dp), Color.Transparent, onClick = { host.vibrate(); host.commitText(s) }) {
                                Text(s, fontSize = fixedSp(16.125f), color = KbColors.CandText)
                            }
                        }
                    }
                    KeySurface(Modifier.fillMaxWidth().height(rowH.dp), KbColors.Gray, onClick = { host.vibrate(); setPanel(KbPanel.Symbols) }) { Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列2：1 4 7 返回
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("1", "4", "7")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { host.vibrate(); host.commitText(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); onBack() }) { Text("返回", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列3：2 5 8 0
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("2", "5", "8")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { host.vibrate(); host.commitText(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { host.vibrate(); host.commitText("0") }) { Text("0", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列4：3 6 9 空格
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("3", "6", "9")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { host.vibrate(); host.commitText(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { host.vibrate(); host.commitText(" ") }, desc = "空格") { Text("空格", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列5：⌫ . @ 确认
                Column(Modifier.weight(150f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { host.vibrate(); host.backspaceChar() }, onSwipeUp = { host.vibrate(); host.clearInput() }, desc = "退格") { BackspaceIcon() }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); host.commitText(".") }) { Text(".", fontSize = fixedSp(16.125f), color = KbColors.CandText) }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); host.commitText("@") }) { Text("@", fontSize = fixedSp(16.125f), color = KbColors.CandText) }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Blue, onClick = { host.vibrate(); host.performImeAction() }, desc = actionLabel ?: "确认") {
                        Text(actionLabel ?: "确认", fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
    }
}

// ---- 符号 ----

/** 独立符号面板（左分类按钮可滚 + 返回 / 右列符号网格滚动）。分类为面板自身状态；「最近」置首并持久化。 */
@Composable
fun SymbolKeyboard(host: NineKeyHost, onClose: () -> Unit) {
    val context = LocalContext.current
    var category by remember { mutableStateOf(0) }
    var recent by remember { mutableStateOf(loadRecentSymbols(context)) }
    // 「最近」显示快照：点击只更新 LRU（持久化），不即时重排；切回「最近」tab 时才刷新。
    var recentShown by remember { mutableStateOf<List<SymItem>>(recentDefault(recent)) }
    val baseCats = rememberSymbolCats()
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
            Column(Modifier.weight(0.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(m.gapY.dp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(KEY_RADIUS_DP.dp)).background(KbColors.Gray).padding(4.dp),
                ) {
                    itemsIndexed(cats) { i, c ->
                        val sel = i == category
                        Box(
                            Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable {
                                host.vibrate(); category = i
                                if (i == 0) recentShown = recentDefault(recent) // 切回最近：刷新快照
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
private const val RECENT_PREF = "lattice_symbols"
private const val RECENT_KEY = "recent"

/** 默认常用（最近空时展示；与百度「最近」初始一致，常用中文标点）。 */
private val DEFAULT_RECENT = listOf("，", "。", "、", "？", "！", "：", "；", "…", "—", "～", "《》", "（）")

private fun recentDefault(recent: List<String>): List<SymItem> {
    val list = if (recent.isEmpty()) DEFAULT_RECENT else recent
    return list.map { SymItem(it) }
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

// ---- emoji 面板 ----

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
        OverlayHeader("表情", onClose)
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

// ---- 设置 ----

/** 设置面板：工具条第 1 菜单按钮进入；开关读写 ImeStatusBus + ImeSettings（即时生效并持久化，同 MainActivity）。 */
@Composable
fun SettingsPanel(host: NineKeyHost, onClose: () -> Unit) {
    val context = LocalContext.current
    val m = kbMetrics()
    val gapX = m.gapX.dp
    PanelShell {
        OverlayHeader("设置", onClose)
        Spacer(Modifier.height(m.candGap.dp))
        // 设置开关行（白底圆角卡，整行可点；占满全宽，标题入 header）。
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(m.gapY.dp),
        ) {
            val keyHints by ImeStatusBus.keyHints
            SettingsRow("声韵提示", keyHints, { ImeSettings.setKeyHints(context, it) })
            val aiRerank by ImeStatusBus.aiRerank
            SettingsRow("AI 重排", aiRerank, { ImeSettings.setAiRerank(context, it) })
            val showImeSwitch by ImeStatusBus.showImeSwitch
            SettingsRow("显示键盘切换按钮", showImeSwitch, { ImeSettings.setShowImeSwitch(context, it) })
        }
    }
}

// ---- 剪贴板 ----

/** 剪贴板面板（光标面板「剪贴板」按钮进入）：header + 历史条目列表 + 底部清空。
 *  条目白底圆角卡：点卡=粘贴（文本 commitText；图片 commitContent/降级）；右侧 ✕ 删单条。历史存 ClipboardStore（持久化）。 */
@Composable
fun ClipboardPanel(host: NineKeyHost, store: ClipboardStore, onClose: () -> Unit) {
    val m = kbMetrics()
    val gapX = m.gapX.dp
    PanelShell {
        OverlayHeader("剪贴板", onClose)
        Spacer(Modifier.height(m.candGap.dp))
        if (store.history.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("暂无剪贴板内容", fontSize = fixedSp(14.625f), color = Color(0xFF9E9EA6))
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                verticalArrangement = Arrangement.spacedBy(m.gapY.dp),
            ) {
                items(store.history.size) { i ->
                    when (val item = store.history[i]) {
                        is ClipItem.Text -> ClipTextRow(host, store, item)
                        is ClipItem.Image -> ClipImageRow(host, store, item)
                    }
                }
            }
            Spacer(Modifier.height(m.gapY.dp))
            // 底部操作行：清空全部。
            Row(Modifier.fillMaxWidth().height(m.keyH.dp).padding(horizontal = gapX)) {
                KeySurface(Modifier.fillMaxWidth().fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); store.clear() }) {
                    Text("清空", fontSize = fixedSp(16.5f), color = KbColors.CandText)
                }
            }
            Spacer(Modifier.height(m.gapY.dp))
        }
    }
}

/** 文本条目卡：点=粘贴上屏（面板不关），右 ✕ 删除。 */
@Composable
private fun ClipTextRow(host: NineKeyHost, store: ClipboardStore, item: ClipItem.Text) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { host.vibrate(); host.cursorPasteText(item.text) }
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.text, Modifier.weight(1f),
            fontSize = fixedSp(14.625f), color = KbColors.CandText,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        ClipDeleteBox(host, store, item)
    }
}

/** 图片条目卡：缩略图（高 96dp，宽按比例，圆角），点=粘贴图片（commitContent/降级），右 ✕ 删除。 */
@Composable
private fun ClipImageRow(host: NineKeyHost, store: ClipboardStore, item: ClipItem.Image) {
    val file = remember(item.id) { store.imageFile(item.id) }
    val bmp = remember(item.id) {
        runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { host.vibrate(); host.pasteImage(item.id) }
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bmp != null) {
            // 缩略图等比：高 96dp，宽随比例（限屏宽内），Clip(圆角) + Fit。
            val hDp = 96.dp
            val wDp = (hDp.value * bmp.width / bmp.height).dp
            Image(
                bmp.asImageBitmap(), contentDescription = "剪贴板图片",
                modifier = Modifier
                    .width(wDp).height(hDp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Box(Modifier.height(96.dp).width(96.dp), contentAlignment = Alignment.Center) {
                Text("图片", fontSize = fixedSp(13f), color = Color(0xFF9E9EA6))
            }
        }
        // 弹性占位：删除框靠右且 clickable 只覆盖 28dp 本身（weight 若加在删除框上会把整行余宽变成删除热区）。
        Spacer(Modifier.weight(1f))
        ClipDeleteBox(host, store, item)
    }
}

/** 条目右 ✕ 删除。 */
@Composable
private fun ClipDeleteBox(host: NineKeyHost, store: ClipboardStore, item: ClipItem) {
    Box(
        Modifier.size(28.dp).clickable { host.vibrate(); store.remove(item) }
            .semantics { contentDescription = "删除" },
        contentAlignment = Alignment.Center,
    ) {
        Text("✕", fontSize = fixedSp(14f), color = Color(0xFF9E9EA6))
    }
}

/** 设置行：白底圆角卡 + 左标签 + 右自定义开关（整行可点切换）。 */
@Composable
private fun SettingsRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { onChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = fixedSp(14.625f), color = KbColors.CandText)
        ToggleSwitch(checked)
    }
}

/** 自定义开关（对齐 KbColors 蓝/灰；IME 窗口未包 MaterialTheme，不用 material3 Switch）。 */
@Composable
private fun ToggleSwitch(checked: Boolean) {
    Box(
        Modifier.size(width = 40.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) KbColors.Blue else KbColors.Gray),
    ) {
        Box(
            Modifier.padding(3.dp).size(18.dp).clip(CircleShape).background(Color.White)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart),
        )
    }
}
