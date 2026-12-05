// QwertyKeyboard.kt — 英文 QWERTY 面板（移植自 web/src/ui/Qwerty.tsx）。纯 editor 上屏（host.commitText/backspaceChar），不碰九键 es。
package com.xna.lattice.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.R
import kotlin.math.abs

/** QWERTY 行2 缩进 = 横隙 × 此系数：使行2 键宽 = 行1 键宽 → s 落在 w/e 中线（标准阶梯错位）。
 *  推导 indent=(W-GX)/20=3.5503·GX（W=屏宽、GX=横隙）；随宽度缩放保持 s=(w+e)/2。 */
private const val ROW2_INDENT_GX = 3.5503f
/** 行3 ⇧/⌫ 键与字母键的 weight 比（旧 1.618→1.582）：使 z 中心对齐 s（横隙改小后重校）。 */
private const val SHIFT_WEIGHT = 1.582f

/** ⇧ 状态（web ShiftMode）：off↔lock（点一下直接锁定大写，再点回小写）。 */
private enum class ShiftMode { Off, Lock }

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
            ToolButtons(
                openPanel = { p -> controller.tap(); setPanel(p) },
                onHideKb = { controller.tap(); onHideKb() },
            )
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
    // 上/下划阈值（SWIPE_THRESH_DP，约 2/5 键高），垂直主导才触发（避免横滑/抖动误触）。
    val swipeThresh = with(LocalDensity.current) { SWIPE_THRESH_DP.dp.toPx() }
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
        // 上标/字母两格布局：上标格 weight 2（40%）基线对齐（BottomCenter）、字母格 weight 3（60%）居中。
        // 上标格需够高（weight 2，百度 26 键实测上标区占比大）：_ 是 descent 底部字形，若上标格太矮
        // （weight 1=25%）_ 底缘超出格界被裁（fuxi 实测不渲染）；weight 2 给 _ 足够空间，渲染正常。
        // BottomCenter 对齐使 _ 天然比 - 低约半字高（自然基线，fuxi 实测 _ 比 - 低 15px），无需 offset 魔法数。
        // 字母格居中但整体略上移 5dp：收窄 _ 与字母间距（mars 实测 _ 距字母 52px→约35px），避免字母视觉偏下。
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(2f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                Text(sup, fontSize = fixedSp(11f), color = KbColors.Sub)
            }
            Box(Modifier.weight(3f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(display, fontSize = fixedSp(19.5f), color = KbColors.CandText, modifier = Modifier.offset(y = (-5).dp))
            }
        }
    }
}

/** ⇧ 键：off 灰空心 / lock 蓝底白实心（百度 shift_key 图标两态）。 */
@Composable
private fun ShiftKey(mode: ShiftMode, onClick: () -> Unit, modifier: Modifier) {
    val bg: Color; val icon: Int; val tint: Color?
    when (mode) {
        ShiftMode.Off -> { bg = KbColors.Gray; icon = R.drawable.bd_shift_unshifted; tint = KbColors.KeyIcon }
        ShiftMode.Lock -> { bg = KbColors.Blue; icon = R.drawable.bd_shift_active; tint = Color.White }
    }
    KeySurface(modifier, bg, onClick, desc = "Shift") {
        Image(painterResource(icon), contentDescription = null,
            modifier = Modifier.size(22.dp),
            colorFilter = tint?.let { ColorFilter.tint(it) })
    }
}
