// CursorPanel.kt — 光标控制面板 UI（工具栏 `‹I›` toggle；百度光标面板复刻：方向盘 + 选择 + 剪贴板）。
//   状态/分发在 CursorController.kt（独立关注点）；本文件只做渲染 + 转发生成。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.R

/** 光标控制面板（KbPanel.Cursor 分发）：header（标题+返回）+ 内容（方向盘 + 选择 + 剪贴板入口）。
 *  打开/关闭自动复位面板状态（DisposableEffect）：清拼音组合 + 复位选择态，无需调用方/openPanel 处理。
 *  光标状态/分发经 cursor（CursorController）；controller 仅用于进入复位（resetCursorPanel）与退格上划清空输入框。
 *  「剪贴板」按钮 → onOpenClip（打开剪贴板面板 KbPanel.Clip）。 */
@Composable
fun CursorPanel(cursor: CursorController, controller: NineKeyController, onClose: () -> Unit, onOpenClip: () -> Unit) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    // 面板自管状态：进入/离开自动复位（下次打开干净；不残留上次选择态）。
    DisposableEffect(Unit) {
        controller.resetCursorPanel()
        onDispose { controller.resetCursorPanel() }
    }
    PanelShell {
        OverlayHeader("光标控制", onClose, vibrate = { controller.tap() })
        Spacer(Modifier.height(m.candGap.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
            verticalArrangement = Arrangement.spacedBy(m.gapY9.dp),
        ) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                // 左半：方向盘 + 底部行首/行尾（左半 ≈ 2/3 宽，对齐百度 0.67:0.33）。
                Column(Modifier.weight(2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    WheelPad(cursor, Modifier.weight(3.8f).fillMaxWidth())
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Key, onClick = { cursor.home() }, desc = "行首") {
                            LineEndIcon(leading = true)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Key, onClick = { cursor.end() }, desc = "行尾") {
                            LineEndIcon(leading = false)
                        }
                    }
                }
                // 右半：3×2 网格（全选/退格、复制/回车、粘贴/剪贴板），灰底。
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapX)) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { cursor.selectAll() }) {
                            Text("全选", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        RepeatKeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onPress = { cursor.backspace() }, onSwipeUp = { controller.clearInputField() }, desc = "退格") {
                            BackspaceIcon()
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { cursor.copy() }) {
                            Text("复制", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { cursor.enter() }, desc = "回车") {
                            Image(
                                painterResource(R.drawable.bd_enter), contentDescription = null,
                                modifier = Modifier.size(20.dp), colorFilter = ColorFilter.tint(KbColors.CandText),
                            )
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapX)) {
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { cursor.paste() }) {
                            Text("粘贴", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                        KeySurface(Modifier.weight(1f).fillMaxHeight(), KbColors.Gray, onClick = { onOpenClip() }) {
                            Text("剪贴板", fontSize = fixedSp(14.625f), color = KbColors.CandText)
                        }
                    }
                }
            }
        }
    }
}

/** 方向盘：大圆 + ∧∨‹› 移光标 + 圆心「开始选择」（选择模式 toggle）。 */
@Composable
fun WheelPad(cursor: CursorController, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dia = minOf(maxWidth.value, maxHeight.value) * 0.82f
        val circle = dia.dp
        Box(Modifier.size(circle).clip(CircleShape).background(Color(0xFFF4F4F4)), contentAlignment = Alignment.Center) {
            CursorArrow(CursorDir.Up, { cursor.move(CursorDir.Up) },
                Modifier.align(Alignment.TopCenter).padding(top = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Down, { cursor.move(CursorDir.Down) },
                Modifier.align(Alignment.BottomCenter).padding(bottom = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Left, { cursor.move(CursorDir.Left) },
                Modifier.align(Alignment.CenterStart).padding(start = (dia * 0.07f).dp))
            CursorArrow(CursorDir.Right, { cursor.move(CursorDir.Right) },
                Modifier.align(Alignment.CenterEnd).padding(end = (dia * 0.07f).dp))
            // 圆心「开始选择」按钮：选择模式高亮（蓝底白字）。
            val sel = cursor.cursorSelecting
            Box(
                Modifier.size(circle * 0.46f).clip(CircleShape)
                    .background(if (sel) KbColors.Blue else Color.White)
                    .border(1.dp, if (sel) KbColors.Blue else Color(0xFFD8D8D8), CircleShape)
                    .clickable { cursor.toggleSelect() },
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
