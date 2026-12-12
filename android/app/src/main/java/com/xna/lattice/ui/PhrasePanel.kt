// PhrasePanel.kt — 常用语面板：底部 nav 右下角按钮进入；header + 短语列表。短语存 ImeSettings.commonPhrases（独立配置）。
//   点条目 = 插入当前输入框（cursorPasteText）并关闭面板回来源；空配置 → 居中提示（点此去添加）。
package com.xna.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeSettings

/** 常用语面板：header + 短语列表。点条目 = 插入 + 关闭面板（回来源）；「编辑」跳 MainActivity 增删/批量编辑。 */
@Composable
fun PhrasePanel(host: CursorHost, onClose: () -> Unit, onEdit: () -> Unit) {
    val m = kbMetrics()
    val gapX = m.gapX.dp
    val context = LocalContext.current
    val phrases = remember { ImeSettings.commonPhrases(context) }
    PanelShell {
        OverlayHeader("常用语", onClose, vibrate = { KeyFeedback.tap() }, center = {
            // header 右侧、返回键左边：跳 MainActivity 编辑（添加/删除/批量改）。
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                HeaderAction(
                    onClick = { KeyFeedback.tap(); onEdit() },
                    modifier = Modifier.width(56.dp),
                    desc = "编辑常用语",
                ) { Text("编辑", fontSize = fixedSp(14f), color = KbColors.CandBlue) }
            }
        })
        Spacer(Modifier.height(m.candGap.dp))
        if (phrases.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().weight(1f).clickable { KeyFeedback.tap(); onEdit() },
                contentAlignment = Alignment.Center,
            ) {
                Text("暂无常用语，点此去添加", fontSize = fixedSp(14.625f), color = Color(0xFF9E9EA6))
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                verticalArrangement = Arrangement.spacedBy(m.gapY.dp),
            ) {
                items(phrases) { phrase ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
                            .clickable {
                                KeyFeedback.tap()
                                host.cursorPasteText(phrase)
                                onClose() // 插入后关闭面板，回来源继续打字
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        Text(
                            phrase, fontSize = fixedSp(14.625f), color = KbColors.CandText,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(m.gapY.dp))
        }
    }
}
