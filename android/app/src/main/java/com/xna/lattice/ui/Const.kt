// Const.kt — UI 共享常量：颜色/尺寸/键位标签/符号（移植自 web/src/ui/const.ts）。
package com.xna.lattice.ui

import androidx.compose.ui.graphics.Color

/** 设计 token（web @theme 颜色）。 */
object KbColors {
    val Bg = Color(0xFFEEEFF4)
    val Key = Color(0xFFFFFFFF)
    val Gray = Color(0xFFDFE2E9)
    val Blue = Color(0xFF1280FF)
    val Text = Color(0xFF25272B)
    val Sub = Color(0xFF9E9EA6)
    val CandBlue = Color(0xFF3C7BD9)
    val CandText = Color(0xFF3C3C43)
    val Chevron = Color(0xFF8A8A90)
}

// 尺寸（dp；对齐 web 关键 px：key-h=48.75、gap=8、key-area=3*48.75+2*8、cand-bar=42）。
const val KEY_H_DP = 48.75f
const val GAP_DP = 8f
const val KEY_AREA_H_DP = 162.25f
const val CAND_BAR_H_DP = 32f
const val KEY_RADIUS_DP = 6.375f

/** 拼音串气泡悬浮区高度（候选栏上方透明区；气泡 fillMaxHeight 撑满此区、周围透出底层 App）。
 *  = 气泡高(~22dp 内容) + 小上留白。insets 不含此区（App 不因它被压缩）。 */
const val BUBBLE_ZONE_DP = 22f

/** 键盘总高（= padding*2 + cand + gap*2 + keyArea + key）。IME 视图用固定高（wrap 内容），
 *  否则 fillMaxSize 会让视图占满全窗口、内容顶对齐（键盘跑屏幕顶部）。 */
const val KB_TOTAL_H_DP = (GAP_DP * 2) + CAND_BAR_H_DP + (GAP_DP * 2) + KEY_AREA_H_DP + KEY_H_DP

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
