// Keys.kt — 通用键面 + 图标（各面板共用，自 NineKeyKeyboard 拆出）：圆角/按压反馈键面 + 长按重复键面。
//   KeySurface/RepeatKeySurface/darken/shape 供九键/QWERTY/符号/emoji/光标/设置/剪贴板面板复用。
package com.xna.lattice.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

/** 键面圆角形状（各面板键共用；KEY_RADIUS_DP 见 Const.kt）。 */
internal val shape = RoundedCornerShape(KEY_RADIUS_DP.dp)

/** 圆角键面：按压反馈（变暗）+ 点击；desc 非空写入无障碍描述。 */
@Composable
fun KeySurface(
    modifier: Modifier,
    bg: Color,
    onClick: () -> Unit,
    desc: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier.semantics { if (desc != null) contentDescription = desc }
            .clip(shape).background(if (pressed) darken(bg) else bg)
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
    desc: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var longPressed by remember { mutableStateOf(false) }
    // 上划阈值（SWIPE_THRESH_DP，约 2/5 键高）：垂直主导且向上超阈值才触发，避免横滑/抖动误触。
    val swipeThresh = with(androidx.compose.ui.platform.LocalDensity.current) { SWIPE_THRESH_DP.dp.toPx() }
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
        modifier.semantics { if (desc != null) contentDescription = desc }
            .clip(shape).background(if (pressed) darken(bg) else bg)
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

/** 按压变暗（按键反馈；同色乘 0.94）。 */
internal fun darken(c: Color): Color = Color(
    (c.red * 0.94f).coerceIn(0f, 1f),
    (c.green * 0.94f).coerceIn(0f, 1f),
    (c.blue * 0.94f).coerceIn(0f, 1f),
    c.alpha,
)

/** 退格图标：百度空心描边五边形 + ×（bd_delete 蓝灰 #8898B0），tint 近黑对齐实机 v35。 */
@Composable
fun BackspaceIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Image(painterResource(R.drawable.bd_delete), contentDescription = null,
        modifier = modifier, colorFilter = ColorFilter.tint(KbColors.KeyIcon))
}

/** 空格/语音图标（百度 ic_input_voice_t：深色麦克风 + 浅灰圆角括弧）。 */
@Composable
fun MicIcon(modifier: Modifier = Modifier.size(20.dp)) {
    Image(painterResource(R.drawable.bd_voice), contentDescription = null, modifier = modifier)
}

/** 地球图标（切换输入法）：百度 intl_keymap_select_icon_earth 实心经纬地球。 */
@Composable
internal fun ImeSwitchIcon(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.bd_globe), contentDescription = null, modifier = modifier)
}

/** 工具条图标（百度 PNG 复用；先只放图标不接功能）。 */
@Composable
internal fun ToolIcon(res: Int, modifier: Modifier = Modifier, desc: String? = null) {
    Image(
        painterResource(res), contentDescription = desc,
        modifier = modifier.size(21.dp),
    )
}

/** 返回箭头图标（←，左尖 + 横线；对齐工具条图标大小）。 */
@Composable
internal fun BackArrowIcon(modifier: Modifier = Modifier.size(21.dp)) {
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

/** 行首/行尾图标（竖线 + 箭头；leading=行首 `|←`，否则行尾 `→|`）。 */
@Composable
internal fun LineEndIcon(leading: Boolean, modifier: Modifier = Modifier.size(30.dp, 20.dp)) {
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
