// AltKeyboards.kt — 英文 QWERTY / 数字 / 符号 面板（移植自 web/src/ui/Qwerty.tsx + NumKeyboard.tsx + SymbolKeyboard.tsx）。
//   三个面板均纯 editor 上屏（直接 host.commitText/backspaceChar），不碰九键 es。
//   键盘面板切换（KbPanel）由 LatticeImeRoot 持有；num/symbols 为覆盖面板，记住来源供「返回」。
package com.xna.lattice.ui

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 键盘面板类型（web Keyboard：9keys/qwerty/num/symbols）。 */
enum class KbPanel { Nine, Qwerty, Num, Symbols }

/** ⇧ 状态（web ShiftMode）：off→once（单次大写）→lock（锁定大写）→off。 */
private enum class ShiftMode { Off, Once, Lock }

/** 系统底部导航栏高度：IME 窗口 fitSides 不含 BOTTOM、不接收 bottom nav inset（WindowInsets 上报 0），
 *  故用系统资源。navigation_bar_height_gesture 缺失时回退 navigation_bar_height。 */
@Composable
fun navBarBottomDp(): Dp {
    val density = LocalDensity.current
    return remember {
        val sys = Resources.getSystem()
        val gestId = sys.getIdentifier("navigation_bar_height_gesture", "dimen", "android")
        val id = if (gestId > 0) gestId else sys.getIdentifier("navigation_bar_height", "dimen", "android")
        if (id > 0) with(density) { sys.getDimensionPixelSize(id).toDp() } else 0.dp
    }
}

/** 键盘根壳：背景 + 固定 285dp（各面板共用；纯 285dp 内容，底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun PanelShell(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(KbColors.Bg)
            .height(KB_TOTAL_H_DP.dp).padding(GAP_DP.dp),
        verticalArrangement = Arrangement.spacedBy(GAP_DP.dp),
        content = content,
    )
}

// ---- 英文 QWERTY ----

/** 英文 QWERTY 键盘（ascii 直上屏）。⇧ 状态为面板自身 UI 状态（每次挂载回 off）。 */
@Composable
fun QwertyKeyboard(
    host: NineKeyHost,
    controller: NineKeyController,
    onNum: () -> Unit,
    onToggleKb: () -> Unit,
    onSymbols: () -> Unit,
    onHideKb: () -> Unit = {},
) {
    var shift by remember { mutableStateOf(ShiftMode.Off) }
    val upper = shift != ShiftMode.Off
    val letter: (String) -> String = { if (upper) it.uppercase() else it }
    val pressKey: (String) -> Unit = { ch ->
        host.vibrate()
        host.commitText(ch)
        if (shift == ShiftMode.Once) shift = ShiftMode.Off
    }
    val cycleShift = { shift = when (shift) { ShiftMode.Off -> ShiftMode.Once; ShiftMode.Once -> ShiftMode.Lock; ShiftMode.Lock -> ShiftMode.Off } }
    PanelShell {
        Box(Modifier.fillMaxWidth().height(CAND_BAR_H_DP.dp)) { ToolButtons(controller, onHideKb) }
        // 键区 3 行
        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            QwertyRow(QWERTY_ROWS[0], QWERTY_SUP_ROW0, letter, pressKey, indent = false)
            QwertyRow(QWERTY_ROWS[1], QWERTY_SUP_ROW1, letter, pressKey, indent = true)
            // 行3：⇧ zxcvbnm ⌫。Shift/⌫ 加宽（weight 1.618 ≈ 行2 缩进比），使 7 个字母与行2 等宽、
            // z/x/c… 中线对齐 s/d/f…（标准 QWERTY 阶梯错位，z 在 s 正下方）。
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                ShiftKey(shift, { host.vibrate(); cycleShift() }, Modifier.weight(1.618f).fillMaxHeight())
                QWERTY_ROWS[2].forEach { ch ->
                    QwertyKey(ch, null, letter(ch), { pressKey(letter(ch)) }, Modifier.weight(1f).fillMaxHeight())
                }
                RepeatKeySurface(Modifier.weight(1.618f).fillMaxHeight(), KbColors.Gray, onPress = { host.vibrate(); host.backspaceChar() }) {
                    BackspaceIcon()
                }
            }
        }
        // 底行：符 123 , 空格(麦) . 中/英 ⏎（蓝），按 reference/qwerty.svg
        Row(Modifier.fillMaxWidth().height(KEY_H_DP.dp), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            KeySurface(Modifier.weight(146f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); onSymbols() }) { Text("符", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(146f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); onNum() }) { Text("123", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(93f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(",") }) { Text(",", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(265f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(" ") }) { MicIcon() }
            KeySurface(Modifier.weight(93f).fillMaxHeight(), KbColors.Key, onClick = { pressKey(".") }) { Text(".", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(108f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); onToggleKb() }) { Text("中/英", fontSize = 15.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(147f).fillMaxHeight(), KbColors.Blue, onClick = { host.vibrate(); host.commitText("\n") }) {
                Text("⏎", fontSize = 16.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** QWERTY 单行（行1/2 带右上角上标；行2 左缩进 ≈web px-[4.6%]）。 */
@Composable
private fun ColumnScope.QwertyRow(
    chars: List<String>,
    sups: List<String>?,
    letter: (String) -> String,
    pressKey: (String) -> Unit,
    indent: Boolean,
) {
    Row(
        Modifier.weight(1f).fillMaxWidth()
            // 行2 缩进 20dp：使行2 键宽 = 行1 键宽 → s 落在 w/e 中线（标准 QWERTY 阶梯错位，s=(w+e)/2）。
            .padding(horizontal = if (indent) 20.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp),
    ) {
        chars.forEachIndexed { i, ch ->
            QwertyKey(ch, sups?.getOrNull(i), letter(ch), { pressKey(letter(ch)) }, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** QWERTY 字母键（主字母居中 + 可选右上角上标提示）。 */
@Composable
private fun QwertyKey(ch: String, sup: String?, display: String, onClick: () -> Unit, modifier: Modifier) {
    KeySurface(modifier, KbColors.Key, onClick) {
        if (sup != null) {
            Text(sup, fontSize = 9.75.sp, color = KbColors.Sub,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 5.dp, top = 2.dp))
        }
        Text(display, fontSize = 17.25.sp, color = KbColors.CandText, modifier = Modifier.align(Alignment.Center))
    }
}

/** ⇧ 键：off 灰 / once 蓝字高亮 / lock 蓝底白字（web shiftCls 三态）。 */
@Composable
private fun ShiftKey(mode: ShiftMode, onClick: () -> Unit, modifier: Modifier) {
    val bg: Color; val fg: Color; val bold: Boolean
    when (mode) {
        ShiftMode.Off -> { bg = KbColors.Gray; fg = KbColors.CandText; bold = false }
        ShiftMode.Once -> { bg = KbColors.Key; fg = KbColors.Blue; bold = true }
        ShiftMode.Lock -> { bg = KbColors.Blue; fg = Color.White; bold = true }
    }
    KeySurface(modifier, bg, onClick) {
        Text("⇧", fontSize = 16.125.sp, color = fg, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    }
}

// ---- 数字 ----

/** 数字面板：候选区 + 数字网格(1-9)/功能列(⌫ . @) + 底行(符 返回 0 空格 确认)。 */
@Composable
fun NumKeyboard(
    host: NineKeyHost,
    controller: NineKeyController,
    onSymbols: () -> Unit,
    onBack: () -> Unit,
    onHideKb: () -> Unit = {},
) {
    PanelShell {
        Box(Modifier.fillMaxWidth().height(CAND_BAR_H_DP.dp)) { ToolButtons(controller, onHideKb) }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            // 数字网格 3x3
            Column(Modifier.weight(0.85f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                for (row in 0..2) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                        for (col in 0..2) {
                            val d = (row * 3 + col + 1).toString()
                            KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Key, onClick = { host.vibrate(); host.commitText(d) }) {
                                Text(d, fontSize = 18.75.sp, color = KbColors.CandText)
                            }
                        }
                    }
                }
            }
            // 功能列：⌫ . @
            Column(Modifier.weight(0.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { host.vibrate(); host.backspaceChar() }) {
                    BackspaceIcon()
                }
                KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); host.commitText(".") }) {
                    Text(".", fontSize = 16.125.sp, color = KbColors.CandText)
                }
                KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); host.commitText("@") }) {
                    Text("@", fontSize = 16.125.sp, color = KbColors.CandText)
                }
            }
        }
        // 底行：符 返回 0 空格 确认
        Row(Modifier.fillMaxWidth().height(KEY_H_DP.dp), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            KeySurface(Modifier.weight(160f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); onSymbols() }) { Text("符", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(160f).fillMaxHeight(), KbColors.Gray, onClick = { host.vibrate(); onBack() }) { Text("返回", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(349f).fillMaxHeight(), KbColors.Key, onClick = { host.vibrate(); host.commitText("0") }) { Text("0", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(160f).fillMaxHeight(), KbColors.Key, onClick = { host.vibrate(); host.commitText(" ") }) { Text("空格", fontSize = 16.5.sp, color = KbColors.CandText) }
            KeySurface(Modifier.weight(161f).fillMaxHeight(), KbColors.Blue, onClick = { host.vibrate(); host.commitText("\n") }) {
                Text("确认", fontSize = 16.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---- 符号 ----

/** 独立符号面板（左多分类按钮可滚 + 返回 / 右列符号网格滚动）。分类为面板自身状态（每次打开回首类）。 */
@Composable
fun SymbolKeyboard(host: NineKeyHost, onClose: () -> Unit) {
    var category by remember { mutableStateOf(0) }
    val cat = SYMBOL_CATEGORIES.getOrNull(category)
    PanelShell {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            // 左列：分类选择器（对齐候选展开面板的拼音区：灰底圆角卡 + 1/4 高文本项、可滚）+ 返回。
            Column(Modifier.weight(0.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(KEY_RADIUS_DP.dp)).background(KbColors.Gray).padding(4.dp),
                ) {
                    itemsIndexed(SYMBOL_CATEGORIES) { i, c ->
                        val sel = i == category
                        Box(
                            Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable { host.vibrate(); category = i },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(c.label, fontSize = 14.625.sp,
                                color = if (sel) KbColors.Blue else KbColors.CandText,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                KeySurface(Modifier.fillMaxWidth().height((KEY_H_DP * 0.85f).dp), KbColors.Gray, onClick = { host.vibrate(); onClose() }) {
                    Text("返回", fontSize = 15.sp, color = KbColors.CandText)
                }
            }
            // 右列：符号网格 4 列白底格 + 共享 1px 细灰分隔线（对齐百度：一条共享细线，非每格 0.5dp 边框叠加）。
            Column(
                Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp),
            ) {
                val cellH = 52.dp
                val line = Color(0xFFE4E4E4)
                val lineW = with(LocalDensity.current) { 1.toDp() } // 1 物理像素细线
                val rows = (cat?.symbols ?: emptyList()).chunked(4)
                Column(Modifier.fillMaxWidth().border(lineW, line)) {
                    rows.forEachIndexed { ri, rowChars ->
                        if (ri > 0) Box(Modifier.fillMaxWidth().height(lineW).background(line))
                        Row(Modifier.fillMaxWidth().height(cellH)) {
                            repeat(4) { ci ->
                                if (ci > 0) Box(Modifier.width(lineW).fillMaxHeight().background(line))
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().background(Color.White),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    rowChars.getOrNull(ci)?.let { ch ->
                                        Text(
                                            ch,
                                            fontSize = 21.sp,
                                            color = KbColors.CandText,
                                            modifier = Modifier.clickable { host.vibrate(); host.commitText(ch) },
                                        )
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
