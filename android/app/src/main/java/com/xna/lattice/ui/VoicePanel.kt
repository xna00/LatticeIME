// VoicePanel.kt — 语音输入面板（KbPanel.Voice 分发）：header + 识别预览卡 + 波形条 + 录音按钮区。
//   点「语音」槽打开本面板（覆盖式，同 emoji/设置）；点大圆钮开始/停止录音（toggle）。
//   识别结果实时显示在预览卡（final 黑 + interim 蓝），录音时波形动画给「正在听」反馈。
package com.xna.lattice.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xna.lattice.R
import com.xna.lattice.voice.VoiceController
import com.xna.lattice.voice.VoiceState

/** 语音输入面板：识别预览卡（识别内容可视化）+ 波形条（录音反馈）+ 大麦克风圆钮（开始/停止）。 */
@Composable
fun VoicePanel(voice: VoiceController?, controller: NineKeyController, onClose: () -> Unit) {
    val m = kbMetrics()
    if (voice == null) {
        // 理论不可达（语音槽仅在 voice 非空时接面板）；兜底提示。
        PanelShell {
            OverlayHeader("语音输入", onClose)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("语音功能未启用", fontSize = fixedSp(15f), color = KbColors.Sub)
            }
        }
        return
    }
    val listening = voice.state == VoiceState.Listening
    PanelShell {
        OverlayHeader("语音输入", onClose, vibrate = { controller.tap() })
        Spacer(Modifier.height(m.candGap.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = m.gapX9.dp),
        ) {
            // 1. 识别结果预览卡（weight 撑满大部分高度）：白底圆角，识别内容可视化。
            VoicePreviewCard(voice, Modifier.fillMaxWidth().weight(1f))
            Spacer(Modifier.height(8.dp))
            // 2. 波形条：listening 显示脉冲动画（「正在听」反馈）；否则占位保持布局稳定。
            if (listening) {
                VoiceWave(Modifier.fillMaxWidth().height(24.dp))
            } else {
                Spacer(Modifier.height(24.dp))
            }
            Spacer(Modifier.height(8.dp))
            // 3. 录音按钮区：中央大圆钮（点=开始/停止录音）+ 提示文字。
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                VoiceRecordButton(voice, controller)
                Spacer(Modifier.height(6.dp))
                Text(
                    "按一下开始说话，再按一下结束上屏",
                    fontSize = fixedSp(12f), color = KbColors.Sub,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 识别结果预览卡：白底圆角，显示识别内容（final 黑 + interim 蓝）/引导/错误。 */
@Composable
private fun VoicePreviewCard(voice: VoiceController, modifier: Modifier = Modifier) {
    val err = voice.error
    val listening = voice.state == VoiceState.Listening
    val display = voice.displayText
    val text = when {
        err != null -> err
        display.isNotEmpty() -> display
        listening -> "正在听…"
        voice.state == VoiceState.Finishing -> "正在结束…"
        else -> "点击麦克风开始说话"
    }
    val color = when {
        err != null -> Color(0xFFD43B3B)
        listening -> KbColors.CandBlue // 识别中：蓝字
        else -> if (display.isEmpty()) KbColors.Sub else KbColors.CandText // 引导灰 / 识别结果黑
    }
    Box(
        modifier.clip(RoundedCornerShape(11.dp)).background(Color.White).padding(16.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        Text(
            text, fontSize = fixedSp(17f), color = color,
            maxLines = 8, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 波形条：listening 时 9 个竖条脉冲动画（「正在听」反馈；固定动画，不基于真实音量）。 */
@Composable
private fun VoiceWave(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "wave")
    Row(
        modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 9) {
            val h by transition.animateFloat(
                initialValue = 5f, targetValue = 20f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600, delayMillis = i * 60, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ), label = "bar$i",
            )
            Box(
                Modifier.width(3.dp).height(h.dp)
                    .clip(RoundedCornerShape(2.dp)).background(KbColors.CandBlue)
            )
            if (i < 8) Spacer(Modifier.width(4.dp))
        }
    }
}

/** 大麦克风圆钮：idle=蓝底白麦克风；listening=红底白「停止」方块；finishing=灰（不可点）。 */
@Composable
private fun VoiceRecordButton(voice: VoiceController, controller: NineKeyController) {
    val listening = voice.state == VoiceState.Listening
    val bg = when {
        voice.state == VoiceState.Finishing -> KbColors.Gray
        listening -> Color(0xFFD43B3B)
        else -> KbColors.Blue
    }
    Box(
        Modifier.size(64.dp).clip(CircleShape).background(bg)
            .clickable(enabled = voice.state != VoiceState.Finishing) { controller.tap(); voice.toggle() }
            .semantics { contentDescription = if (listening) "停止录音" else "开始录音" },
        contentAlignment = Alignment.Center,
    ) {
        if (listening) {
            // 停止：白色圆角方块。
            Box(
                Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(Color.White)
            )
        } else {
            Image(
                painterResource(R.drawable.bd_voice), contentDescription = null,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}
