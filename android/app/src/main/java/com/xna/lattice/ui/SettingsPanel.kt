// SettingsPanel.kt — 设置面板：开关读写 ImeStatusBus + ImeSettings（即时生效并持久化，同 MainActivity）。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeSettings
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.openAccessibilitySettings
import com.xna.lattice.rememberQuickActionGranted

/** 设置面板：工具条第 1 菜单按钮进入；开关读写 ImeStatusBus + ImeSettings（即时生效并持久化，同 MainActivity）。 */
@Composable
fun SettingsPanel(onClose: () -> Unit) {
    val context = LocalContext.current
    val m = kbMetrics()
    val gapX = m.gapX.dp
    PanelShell {
        OverlayHeader("设置", onClose, vibrate = { KeyFeedback.tap() })
        Spacer(Modifier.height(m.candGap.dp))
        // 设置开关行（白底圆角卡，整行可点；占满全宽，标题入 header）。
        // 行数超面板高时可上下滚动（#5 加 2 行后 6 行放不下，防截断）。
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(m.gapY.dp),
        ) {
            val keyVibrate by ImeStatusBus.keyVibrate
            SettingsRow("按键震动", keyVibrate) { ImeSettings.setKeyVibrate(context, it) }
            val keySound by ImeStatusBus.keySound
            SettingsRow("按键音", keySound) { ImeSettings.setKeySound(context, it) }
            val keyHints by ImeStatusBus.keyHints
            SettingsRow("声韵提示", keyHints, { ImeSettings.setKeyHints(context, it) })
            val aiRerank by ImeStatusBus.aiRerank
            SettingsRow("AI 重排", aiRerank, { ImeSettings.setAiRerank(context, it) })
            val showImeSwitch by ImeStatusBus.showImeSwitch
            SettingsRow("显示键盘切换按钮", showImeSwitch, { ImeSettings.setShowImeSwitch(context, it) })
            // 快捷回复：开关= 内部开 且 系统已授权；未授权点按先置内部开再跳授权页，已授权则直接切。
            val quickEnabled by ImeStatusBus.quickActionsEnabled
            val grantedState = rememberQuickActionGranted()
            val granted by grantedState
            SettingsRow("快捷回复", quickEnabled && granted) {
                if (ImeStatusBus.quickActionsEnabled.value && grantedState.value) {
                    ImeSettings.setQuickActionsEnabled(context, false)
                } else {
                    ImeSettings.setQuickActionsEnabled(context, true)
                    if (!grantedState.value) openAccessibilitySettings(context)
                }
            }
            if (!granted) {
                Text("未授权，点按去开启", fontSize = fixedSp(12f), color = KbColors.Sub,
                    modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

/** 设置行：白底圆角卡 + 左标签 + 右自定义开关（整行可点切换）。 */
@Composable
private fun SettingsRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { KeyFeedback.tap(); onChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = fixedSp(14.625f), color = KbColors.CandText)
        ToggleSwitch(checked)
    }
}

/** 自定义开关（对齐 KbColors 蓝/灰；IME 窗口未包 MaterialTheme，不用 material3 Switch）。 */
@Composable
private fun ToggleSwitch(checked: Boolean) {
    Box(
        Modifier.size(width = 40.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) KbColors.Blue else KbColors.Gray),
    ) {
        Box(
            Modifier.padding(3.dp).size(18.dp).clip(CircleShape).background(Color.White)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart),
        )
    }
}
