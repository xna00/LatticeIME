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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeSettings
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.R
import com.xna.lattice.voice.VoiceController
import com.xna.lattice.voice.VoiceProvider
import com.xna.lattice.voice.VoiceState

/** 语音输入面板：识别预览卡（识别内容可视化）+ 波形条（录音反馈）+ 大麦克风圆钮（开始/停止）。
 *  底部五键：空格 / 取消 / 麦克风居中 / 退格（长按连发、上滑清空）/ 回车；header center 放「自动回车」开关。 */
@Composable
fun VoicePanel(voice: VoiceController?, controller: NineKeyController, host: NineKeyHost, onClose: () -> Unit) {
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
    val ctx = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }
    PanelShell {
        OverlayHeader(
            "语音输入", onClose, vibrate = { KeyFeedback.tap() },
            center = { VoiceHeaderControls(onPickerClick = { showPicker = true }) },
        )
        Spacer(Modifier.height(m.candGap.dp))
        // 内容区：供应商下拉用覆盖层（in-IME 内联，不用 Dialog 窗口——那会抢焦点导致 IME 收起）。
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = m.gapX9.dp),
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
                // 3. 录音按钮区：底部五键（空格 / 取消 / 麦克风居中 / 退格 / 回车）+ 提示文字。
                //    SpaceEvenly 均布：左右各两键（56×48），麦克风 64dp 精确居中（第 3 元素中心=总宽中点）。
                //    取消：录音中/收尾中=停止作废不上屏（voice.cancel）；空闲=清空输入框（clearInput）。
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceSideButton(controller, null, "空格", label = "空格") { controller.commitSpace() }
                        VoiceSideButton(controller, null, "取消", label = "取消") {
                            val active = voice.state != VoiceState.Idle
                            voice.cancel()
                            if (!active) host.clearInput()
                        }
                        VoiceRecordButton(voice, controller)
                        // 退格：复用主键盘 RepeatKeySurface —— 单击删 1；按住 500ms 后每 60ms 连发；
                        // 上滑（>20dp）清空输入框且不触发删除（语义同九键/QWERTY 退格）。
                        RepeatKeySurface(
                            Modifier.size(56.dp, 48.dp), KbColors.Gray,
                            onPress = { host.backspaceChar() },
                            onSwipeUp = { host.clearInput() },
                            desc = "退格",
                        ) { BackspaceIcon(Modifier.size(24.dp)) }
                        VoiceSideButton(controller, R.drawable.bd_enter, "回车") { host.performImeAction() }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "按一下开始说话，再按一下结束上屏",
                        fontSize = fixedSp(12f), color = KbColors.Sub,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            if (showPicker) {
                ProviderPicker(
                    Modifier.fillMaxSize(),
                    onSelect = { p -> ImeSettings.setVoiceProvider(ctx, p); showPicker = false },
                    onDismiss = { showPicker = false },
                )
            }
        }
    }
}

/** header 控件：语音识别供应商选择器（点开下拉）+「自动回车」开关。总线即时生效 + 持久化。 */
@Composable
private fun VoiceHeaderControls(onPickerClick: () -> Unit) {
    val ctx = LocalContext.current
    val autoEnter by ImeStatusBus.voiceAutoEnter
    val provider by ImeStatusBus.voiceProvider
    Row(
        Modifier.fillMaxSize().padding(end = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 识别引擎选择器：显示当前供应商，点开内联下拉（onPickerClick 由 VoicePanel 控制显示）。
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(KbColors.Gray)
                .clickable { KeyFeedback.tap(); onPickerClick() }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(provider.label, fontSize = fixedSp(12f), color = KbColors.Text)
            Spacer(Modifier.width(3.dp))
            Text("▾", fontSize = fixedSp(10f), color = KbColors.Sub)
        }
        Spacer(Modifier.width(8.dp))
        Text("自动回车", fontSize = fixedSp(13f), color = KbColors.Sub)
        Spacer(Modifier.width(4.dp))
        Switch(
            checked = autoEnter,
            onCheckedChange = { ImeSettings.setVoiceAutoEnter(ctx, it) },
            modifier = Modifier.scale(0.72f),
        )
    }
}

/** 供应商内联下拉（覆盖在内容区顶部）：半透明 scrim 点外关闭；选项点选后关闭。
 *  不用 Dialog（独立窗口会抢焦点 → IME 收起），全部在 IME 窗口内组合。 */
@Composable
private fun ProviderPicker(
    modifier: Modifier = Modifier,
    onSelect: (VoiceProvider) -> Unit,
    onDismiss: () -> Unit,
) {
    val provider by ImeStatusBus.voiceProvider
    Box(modifier) {
        // scrim：点外部关闭（半透明压暗）。
        Box(
            Modifier.fillMaxSize().background(Color(0x66000000))
                .clickable { KeyFeedback.tap(); onDismiss() },
        )
        Column(
            Modifier.align(Alignment.TopCenter).clip(RoundedCornerShape(12.dp))
                .background(Color.White).padding(8.dp),
        ) {
            Text(
                "语音识别供应商", fontSize = fixedSp(13f), color = KbColors.Sub,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            // 遍历枚举：新增供应商自动出现，无需改 UI。
            VoiceProvider.entries.forEach { p ->
                ProviderOption(p.label, selected = provider == p) { onSelect(p) }
            }
        }
    }
}

/** 供应商下拉选项行：显示 label，当前选中高亮 + 对勾。 */
@Composable
private fun ProviderOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .clickable { KeyFeedback.tap(); onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = fixedSp(14f), color = if (selected) KbColors.Blue else KbColors.Text)
        if (selected) Text("✓", fontSize = fixedSp(14f), color = KbColors.Blue)
    }
}

/** 面板底部侧键（空格/取消/退格/回车）：56×48dp 圆角矩形；有 label 显示文字，否则图标居中；点=震动 + 动作。 */
@Composable
private fun VoiceSideButton(
    controller: NineKeyController,
    iconRes: Int?,
    desc: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(56.dp, 48.dp).clip(RoundedCornerShape(10.dp)).background(KbColors.Gray)
            .clickable { KeyFeedback.tap(); onClick() }
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        if (label != null) {
            Text(label, fontSize = fixedSp(13f), color = KbColors.Text)
        } else if (iconRes != null) {
            // 退格/回车图标源色浅灰蓝 #8898B0，灰底上对比度低；tint 近黑（同主键盘退格 Keys.kt，实机 v35），清晰统一。
            Image(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(24.dp),
                colorFilter = ColorFilter.tint(KbColors.KeyIcon))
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
private fun VoiceRecordButton(voice: VoiceController, controller: NineKeyController, modifier: Modifier = Modifier) {
    val listening = voice.state == VoiceState.Listening
    val bg = when {
        voice.state == VoiceState.Finishing -> KbColors.Gray
        listening -> Color(0xFFD43B3B)
        else -> KbColors.Blue
    }
    Box(
        modifier.size(64.dp).clip(CircleShape).background(bg)
            .clickable(enabled = voice.state != VoiceState.Finishing) { KeyFeedback.tap(); voice.toggle() }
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
