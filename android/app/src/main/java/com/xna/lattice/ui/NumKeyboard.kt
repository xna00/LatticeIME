// NumKeyboard.kt — 数字面板（移植自 web/src/ui/NumKeyboard.tsx）。纯 editor 上屏（host.commitText/backspaceChar），不碰九键 es。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeStatusBus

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
    // 文本上屏统一入口：振动 + 上屏 + 通知 controller（上屏 `@` 后显示邮箱域名候选）。
    val key: (String) -> Unit = { d -> host.vibrate(); host.commitText(d); controller.onTextCommitted(d) }
    PanelShell {
        Box(Modifier.fillMaxWidth().height(m.candH.dp)) {
            ToolBarWithClip(
                controller = controller,
                openPanel = { p -> controller.tap(); setPanel(p) },
                onHideKb = { controller.tap(); onHideKb() },
                suggestions = controller.emailSuggestions,
                onPickAssoc = controller::pickEmailDomain,
                onCloseAssoc = controller::clearEmailSuggestions,
            )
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
                            KeySurface(Modifier.fillMaxWidth().height(((rowH * 3f + m.gapX * 2f) / 4f).dp), Color.Transparent, onClick = { key(s) }) {
                                Text(s, fontSize = fixedSp(16.125f), color = KbColors.CandText)
                            }
                        }
                    }
                    KeySurface(Modifier.fillMaxWidth().height(rowH.dp), KbColors.Gray, onClick = { host.vibrate(); setPanel(KbPanel.Symbols) }) { Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列2：1 4 7 返回
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("1", "4", "7")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { key(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { host.vibrate(); onBack() }) { Text("返回", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列3：2 5 8 0
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("2", "5", "8")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { key(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { key("0") }) { Text("0", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列4：3 6 9 空格
                Column(Modifier.weight(226f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    for (d in listOf("3", "6", "9")) {
                        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { key(d) }) { Text(d, fontSize = fixedSp(18.75f), color = KbColors.CandText) }
                    }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Key, onClick = { key(" ") }, desc = "空格") { Text("空格", fontSize = fixedSp(16.5f), color = KbColors.CandText) }
                }
                // 列5：⌫ . @ 确认
                Column(Modifier.weight(150f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { host.vibrate(); controller.clearEmailSuggestions(); host.backspaceChar() }, onSwipeUp = { host.vibrate(); host.clearInput() }, desc = "退格") { BackspaceIcon() }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { key(".") }) { Text(".", fontSize = fixedSp(16.125f), color = KbColors.CandText) }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { key("@") }) { Text("@", fontSize = fixedSp(16.125f), color = KbColors.CandText) }
                    KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Blue, onClick = { host.vibrate(); controller.clearEmailSuggestions(); host.performImeAction() }, desc = actionLabel ?: "确认") {
                        Text(actionLabel ?: "确认", fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
    }
}
