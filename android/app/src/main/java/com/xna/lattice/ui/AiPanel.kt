// AiPanel.kt — AI 助手探索面板（工具条「AI」按钮）：显示无障碍持续记录的上文（不做 LLM）。
//   记录思路（QuickActionService）：浏览页面（无输入焦点）时持续聚合窗口文本到有界缓冲；
//   打开输入框（IME onStartInputView）即冻结——保留「打开输入框前浏览的页面内容」，
//   而弹层（B 站/小红书/知乎评论框）打开后底层页面被系统从无障碍树移除，故须在打开前记录。
//   本面板只读展示已记录上下文（后续接 LLM 时发给模型）。
package com.xna.lattice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xna.lattice.QuickActionService

/** AI 助手面板（KbPanel.Ai）：探索阶段只读展示已记录的无障碍上下文（截图/LLM 后续再接）。 */
@Composable
fun AiPanel(onClose: () -> Unit = {}) {
    // 打开时读一次（IME 可见 → 记录已冻结，内容不会再变）；记录上下文 + 快照数。
    val ctx = remember { QuickActionService.recordedContext() }
    val count = remember { QuickActionService.recordedCount() }
    val status = if (QuickActionService.instance == null) "无障碍未启用：无法记录上下文"
    else if (ctx.isBlank()) "（无记录：开启无障碍后浏览页面即可记录，打开输入框冻结）"
    else "已记录 $count 段 / ${ctx.length} 字符（打开输入框前的页面内容）"

    PanelShell {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("AI 上下文", color = KbColors.CandText, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            Text("关闭", color = KbColors.Blue, fontSize = 14.sp,
                modifier = Modifier.clickable { KeyFeedback.tap(); onClose() })
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            item { Text(status, color = KbColors.Blue, fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 6.dp)) }
            item {
                Text(ctx, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    color = KbColors.CandText, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
    }
}
