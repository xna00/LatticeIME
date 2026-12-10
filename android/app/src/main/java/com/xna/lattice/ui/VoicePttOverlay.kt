// VoicePttOverlay.kt — 空格键按住说话（PTT）录音反馈浮层：半透明遮罩 + 居中状态卡。
//   仅九键/QWERTY 面板显示（Deps 按 panel 门控，语音面板自绘反馈不叠此层）。
//   遮罩拦截其它按键（录音中不误触）；空格上的在途手势不受影响（hit 路径在按下时已定，浮层不在其中）。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.voice.VoiceController
import com.xna.lattice.voice.VoiceState
import kotlinx.coroutines.delay

/** 空格 PTT 录音反馈浮层：state≠Idle 或 error 时显示；遮罩消费 down（阻止下层按键启动手势）。
 *  error 约 1.2s 后自动清除（松手后恢复键盘，不残留错误）。 */
@Composable
fun VoicePttOverlay(voice: VoiceController?, modifier: Modifier = Modifier) {
    if (voice == null) return
    val state = voice.state
    val interim = voice.interim
    val error = voice.error
    // 错误自动清（语音面板错误需手动/重按清除；PTT 松手后键盘恢复，错误不能挂在那）。
    LaunchedEffect(error) {
        if (error != null) { delay(1200); voice.clearError() }
    }
    if (state == VoiceState.Idle && error == null) return
    Box(
        modifier.background(Color(0x66000000))
            .semantics { contentDescription = "语音输入中" }
            // 消费按下：下层键的 awaitFirstDown(requireUnconsumed) 不触发，实现整层拦截。
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(28.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0xF2FFFFFF))
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                error != null ->
                    Text(error, color = Color(0xFFE53935), fontSize = fixedSp(15f))
                state == VoiceState.Listening -> {
                    Text("正在听… 松手上屏", color = KbColors.CandText, fontSize = fixedSp(15f))
                    if (interim.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(interim, color = KbColors.CandBlue, fontSize = fixedSp(20f), maxLines = 2)
                    }
                }
                else -> Text("正在结束…", color = KbColors.CandText, fontSize = fixedSp(15f))
            }
        }
    }
}
