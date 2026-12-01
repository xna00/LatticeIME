// Const.kt — UI 共享常量：颜色/尺寸/键位标签/符号（移植自 web/src/ui/const.ts）。
package com.xna.lattice.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** 设计 token（web @theme 颜色）。 */
object KbColors {
    // 百度默认皮肤逆向配色（assets/1080/port/default.css STYLE + 1080/res/*.png + 实拍双重确认）：
    //   背景 E5E6E7（STYLE117 候选栏背景/键盘背景）、灰键 CDCFD1（btn/ybtn 渲染）、确认蓝 0D78FF、
    //   网格字母黑 000000（STYLE69）、网格数字 40000000=25%黑（STYLE191，白键上≈#BFBFBF）、
    //   主候选蓝 3482FF（STYLE210）、候选/底行文字黑 000000（STYLE160）。
    val Bg = Color(0xFFE5E6E7)
    val Key = Color(0xFFFFFFFF)
    val Gray = Color(0xFFCDCFD1)
    val Blue = Color(0xFF0D78FF)
    val Text = Color(0xFF000000)
    val Sub = Color(0xFF40000000)
    val CandBlue = Color(0xFF3482FF)
    val CandText = Color(0xFF000000)
    val Chevron = Color(0xFF5C5C5C) // 候选展开右箭头（百度实拍核心灰 ≈#5C5C5C）
}

// ---- 尺寸（百度弹性分数，随屏动态；见 docs/baidu-keyboard-layout.md §3）----
// 竖屏：W=屏宽dp(min)、H=屏高dp(max)。镜像百度 InputViewSizeUtil 分数链：
//   KB_TOTAL=0.7333×W（输入面板总高）、CAND_H=0.0594×H（候选栏）、KB_H=KB_TOTAL−CAND_H（键区参考高）、
//   GAP_Y=0.0432×KB_H（纵隙）、KEY_H=0.2068×KB_H（键高=行距25%−纵隙）。
/** 输入面板总高系数（百度实测 mars：面板 2086→3089 = 1003px / 1440宽 ≈ 0.6967×W；原 0.7333 偏高 51px）。 */
const val INPUT_H_FRAC = 0.6967f
/** 候选栏高系数（百度实测 mars：工具条/候选栏 170px / 3200 ≈ 0.0531×H；原 0.0594 偏高 20px）。 */
const val CAND_H_FRAC = 0.0531f
/** 候选栏→键区间距系数（百度实测：候选栏几乎贴键区，仅 4px ≈ 0.0048×KB_H；非行间隙 gapY）。 */
const val CAND_GAP_FRAC = 0.0048f
/** 纵隙系数（百度 4.32% × 键区参考高）。 */
const val GAP_Y_FRAC = 0.0432f
/** 键高系数（百度行距 25% − 纵隙 4.32% = 20.68% × 键区参考高）。 */
const val KEY_H_FRAC = 0.2068f
/** 百度分数 1.3888% × 键盘宽（QWERTY 横隙系数；横挤）。 */
const val GAP_X_FRAC = 0.013888f
/** 数字/九键横隙系数（百度 1.6667% × 网格宽；九键近均匀）。 */
const val GAP_X9_FRAC = 0.016667f
/** 数字/九键纵隙系数（百度 2.3649% × 键区参考高）。 */
const val GAP_Y9_FRAC = 0.023649f
/** 九键行高系数（百度数字行高 ≈0.2217×KB_H；含底行同高，比 QWERTY 行高 20.68% 更矮档）。 */
const val ROW_H9_FRAC = 0.2217f
/** 九键网格宽 = 0.7 × 屏宽（拼音列 0.15 / 网格 0.7 / 功能列 0.15）。 */
const val GRID_W_FRAC = 0.7f
const val KEY_RADIUS_DP = 7.14f

/** 拼音串气泡悬浮区高度（候选栏上方透明区；气泡 fillMaxHeight 撑满此区、周围透出底层 App）。
 *  = 气泡高(~22dp 内容) + 小上留白。insets 不含此区（App 不因它被压缩）。 */
const val BUBBLE_ZONE_DP = 22f

/** 一次算回的动态尺寸（dp 浮点；随屏宽/高，镜像百度分数链）。 */
data class KbMetrics(
    /** 键盘总高（输入面板） = 0.7333×W。 */
    val totalH: Float,
    /** 候选栏高 = 0.0594×H。 */
    val candH: Float,
    /** 键高（字母/底行） = 0.2068×KB_H。 */
    val keyH: Float,
    /** 纵隙 = 0.0432×KB_H。 */
    val gapY: Float,
    /** 键区高（3 行 + 2 纵隙） = 3×keyH + 2×gapY。 */
    val keyAreaH: Float,
    /** QWERTY 横隙 = 1.3888%×W。 */
    val gapX: Float,
    /** 九键横隙 = 1.6667%×网格宽（0.7W）。 */
    val gapX9: Float,
    /** 九键纵隙 = 2.3649%×KB_H。 */
    val gapY9: Float,
    /** 九键行高（百度数字行高 ≈0.2217×KB_H；底行同高）。 */
    val rowH9: Float,
    /** 候选栏→键区间距（百度 4px ≈0.48%×KB_H；候选栏几乎贴键区）。 */
    val candGap: Float,
)

/** 动态尺寸：竖屏 W=屏宽、H=屏高，KB_H=totalH−candH；一次读屏算全部。 */
@Composable
fun kbMetrics(): KbMetrics {
    val cfg = LocalConfiguration.current
    val w = cfg.screenWidthDp.toFloat()
    val h = cfg.screenHeightDp.toFloat()
    val totalH = INPUT_H_FRAC * w
    val candH = CAND_H_FRAC * h
    val kbH = totalH - candH
    val gapY = GAP_Y_FRAC * kbH
    val keyH = KEY_H_FRAC * kbH
    return KbMetrics(
        totalH = totalH, candH = candH, keyH = keyH, gapY = gapY,
        keyAreaH = 3 * keyH + 2 * gapY,
        gapX = GAP_X_FRAC * w,
        gapX9 = GAP_X9_FRAC * GRID_W_FRAC * w,
        gapY9 = GAP_Y9_FRAC * kbH,
        rowH9 = ROW_H9_FRAC * kbH,
        candGap = CAND_GAP_FRAC * kbH,
    )
}

/** QWERTY 横隙 = 百度分数 1.3888% × 屏宽（随设备缩放，横挤）。 */
@Composable
fun kbGapX(): Dp = kbMetrics().gapX.dp

/** 九键数字面板：数字 + 字母标签。 */
val GRID_LABELS = mapOf(
    "1" to "分词", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL",
    "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
)

/** 未输入拼音时，九键拼音区（左列）显示的常用符号，点按直接上屏。 */
val COMMON_SYMBOLS = listOf("，", "。", "、", "？", "！", "：")


// ---- 英文 QWERTY（移植自 web/src/ui/const.ts QWERTY_ROWS/QWERTY_SUP_*） ----

/** QWERTY 三行（行1/2 有上标数字/符号提示；行3 ⇧ + 字母 + ⌫）。 */
val QWERTY_ROWS = listOf(
    listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
    listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
    listOf("z", "x", "c", "v", "b", "n", "m"),
)
val QWERTY_SUP_ROW0 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
val QWERTY_SUP_ROW1 = listOf("~", "@", "#", "!", "%", "&", "*", "(", ")")


// ---- 符号分类（移植自 web/src/ui/const.ts SYMBOL_CATEGORIES） ----

/** 符号分类（左列 tab 标签 + 右列网格符号）。 */
data class SymbolCat(val label: String, val symbols: List<String>)

val SYMBOL_CATEGORIES = listOf(
    SymbolCat("中文", listOf("，", "。", "、", "？", "！", "：", "；", "·", "…", "—", "～", "《", "》", "「", "」", "『", "』", "【", "】", "（", "）")),
    SymbolCat("英文", listOf(",", ".", "?", "!", ";", ":", "'", "\"", "(", ")", "[", "]", "{", "}", "<", ">", "/", "\\", "|", "-", "_", "=", "+", "*", "&", "%", "@", "#", "$", "~", "^", "`")),
    SymbolCat("数学", listOf("＋", "－", "×", "÷", "＝", "±", "＜", "＞", "≤", "≥", "％", "‰", "°", "√", "π", "∞", "∫", "∑", "≠", "≈", "≡", "∴", "∵")),
    SymbolCat("序号", listOf("①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩", "⑴", "⑵", "⑶", "⑷", "⑸", "⑹", "⑺", "⑻", "⑼", "⑽", "㈠", "㈡", "㈢", "㈣", "㈤", "㈥", "㈦", "㈧", "㈨", "㈩", "Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ", "Ⅵ", "Ⅶ", "Ⅷ", "Ⅸ", "Ⅹ")),
)

/** 系统字体固定字号：以 dp 锚定 → 不随系统字体缩放（对齐百度，实测 font_scale=1.3 下候选/键字母不缩放）。 */
@Composable
fun fixedSp(v: Float): TextUnit = with(LocalDensity.current) { v.dp.toSp() }
