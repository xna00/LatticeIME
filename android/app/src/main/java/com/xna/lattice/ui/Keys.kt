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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalDensity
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

/** 统一按键反馈：点按/重复/滑动时由键组件触发（震动 + 按键音）。
 *  全局变量：键盘 UI 完全活在 IME 服务进程内，LatticeImeService.onCreate 赋值一次；
 *  #5 开关（震动/按键音 on/off）未来在此实现内读取，改动只需一处。默认静默（测试/预览）。 */
object KeyFeedback {
    @Volatile var tap: () -> Unit = {}
}

/** 圆角键面：按压反馈（变暗）+ 点击 + 统一震动/按键音；desc 非空写入无障碍描述。 */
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
            .clickable(interactionSource = interaction, indication = null, onClick = { KeyFeedback.tap(); onClick() }),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 键盘按键公共竖直手势：按下回调 true → 上/下划超阈值触发（垂直主导）→ 未划动松手点按。
 *  三处复用：QWERTY（上划符号/下划大写）、九键（上划数字）、退格（上划清空）。
 *  上/下划仅当对应回调非空才触发，否则视为点按；阈值 SWIPE_THRESH_DP。 */
@Composable
internal fun Modifier.keySwipe(
    onPressChange: (Boolean) -> Unit,
    onTap: () -> Unit,
    onSwipeUp: (() -> Unit)? = null,
    onSwipeDown: (() -> Unit)? = null,
): Modifier {
    val press by rememberUpdatedState(onPressChange)
    val tap by rememberUpdatedState(onTap)
    val swipeUp by rememberUpdatedState(onSwipeUp)
    val swipeDown by rememberUpdatedState(onSwipeDown)
    val thresh = with(LocalDensity.current) { SWIPE_THRESH_DP.dp.toPx() }
    return pointerInput(thresh) {
        awaitEachGesture {
            val down = awaitFirstDown()
            press(true)
            var swiped = false
            var totalDy = 0f
            var totalDx = 0f
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.changedToUp()) {
                    if (!swiped) tap() // 未划动 → 点按
                    press(false)
                    break
                }
                totalDy += change.positionChange().y
                totalDx += change.positionChange().x
                if (!swiped && abs(totalDy) > abs(totalDx)) {
                    val cb = when {
                        totalDy < -thresh && swipeUp != null -> swipeUp // 上划
                        totalDy > thresh && swipeDown != null -> swipeDown // 下划
                        else -> null
                    }
                    if (cb != null) {
                        swiped = true
                        cb.invoke()
                        press(false)
                    }
                }
                if (swiped) change.consume()
            }
        }
    }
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
    // 长按重复：pressed 期间 500ms 后每 60ms 一次；pressed 结束（松手/上划）自动取消。
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(500)
            longPressed = true
            while (isActive) {
                KeyFeedback.tap()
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
            .keySwipe(
                onPressChange = { p -> pressed = p; if (p) longPressed = false },
                onTap = { if (!longPressed) { KeyFeedback.tap(); onPress() } }, // 未划动且未长按 → 单击删除一次
                onSwipeUp = onSwipeUp?.let { s -> { KeyFeedback.tap(); s() } }, // 上划清空（不触发点击/长按）
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 空格键（按住说话）：短按 → onSpace；长按 PTT_HOLD_MS 后 → onPttStart，松手按滑动分发：
 *  上滑 → onPttCancel（取消）/ 下滑 → onPttSend（上屏+回车）/ 不滑 → onPttStop（上屏）。
 *  各回调为空 = 无语音（长按仍按短按空格，不退化）；手势走公共 keySwipe。 */
@Composable
fun PttSpaceKey(
    modifier: Modifier,
    bg: Color,
    onSpace: () -> Unit,
    onPttStart: (() -> Unit)?,
    onPttStop: (() -> Unit)?,
    onPttCancel: (() -> Unit)? = null,
    onPttSend: (() -> Unit)? = null,
    desc: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    // 松手结束动作：滑动时由回调直接置为 cancel/send，未滑动保持 null → 走 onPttStop（上屏）。
    var endAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // 长按判定：pressed 期间 PTT_HOLD_MS 后进入按住说话；pressed 结束（松手/滑动）取消未到期的长按并分发结束动作。
    //   LaunchedEffect(pressed) 在 pressed 变化时重启协程 → 旧协程不会残留到下次按下误触发。
    LaunchedEffect(pressed) {
        if (pressed) {
            held = false
            endAction = null
            onPttStart?.let {
                delay(PTT_HOLD_MS)
                held = true
                it()
            }
        } else if (held) {
            held = false
            // 动作统一在此分发（keySwipe 先触发滑动回调再 press(false)，避免二次触发）。
            (endAction ?: onPttStop)?.invoke()
            endAction = null
        }
    }
    Box(
        modifier.semantics { if (desc != null) contentDescription = desc }
            .clip(shape).background(if (pressed) darken(bg) else bg)
            .keySwipe(
                onPressChange = { pressed = it },
                onTap = { if (!held) { KeyFeedback.tap(); onSpace() } }, // 未长按 → 短按空格
                // 滑动回调仅在对应动作非空时挂载（无语音时 keySwipe 不识别滑动，空格行为不变）。
                onSwipeUp = onPttCancel?.let { { endAction = it } },
                onSwipeDown = onPttSend?.let { { endAction = it } },
            ),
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

/** 常用语图标（气泡）：底部 nav 右下角按钮。 */
@Composable
internal fun PhraseIcon(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_phrase), contentDescription = null, modifier = modifier)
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
