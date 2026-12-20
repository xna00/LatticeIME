// TopBar.kt — 顶栏：统一候选行（联想/邮箱/剪贴板）+ 空态工具条（百度九键功能条复刻）；QWERTY/123 顶栏共用。
package com.xna.lattice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.R

/** 候选词统一样式（收起行/顶栏共用）：字号 21.4、统一 Normal 字重、无容器 padding/无 gap、整行高可点。
 *  颜色由调用方指定（收起行首选蓝，顶栏源色含快捷回复红）。
 *  单字词加宽点击区（左右 12dp），避免点错。 */
@Composable
internal fun CandWord(text: String, color: Color = KbColors.CandText, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxHeight().clickable(onClick = { KeyFeedback.tap(); onClick() })
            .padding(horizontal = if (text.length == 1) 12.dp else 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = fixedSp(21.4f),
            color = color)
    }
}

/** 统一候选行（普通联想 / 邮箱域名 / 粘贴文本共用）：无标签、单个 × 清空当前顶栏候选。
 *  词条直接取 source.words（加新源只加子类 + TopBar 提交分支）；提交动作由 TopBar 按类型分派。 */
@Composable
fun SuggestionRow(
    source: CandSource,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    val words = source.words
    // 快捷回复：点按即上屏并执行发送等动作（危险），整行字体红色警示。
    val wordColor = if (source is CandSource.QuickAction) KbColors.Danger else KbColors.CandText
    Row(
        Modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            words.forEach { w -> CandWord(w, color = wordColor) { onPick(w) } }
        }
        // 单个 ×：清空整行候选（联想/邮箱/剪贴板），回到工具条。
        Box(
            Modifier.fillMaxHeight().clickable { KeyFeedback.tap(); onClose() }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("×", fontSize = fixedSp(18f), color = Color(0xFF9E9EA6))
        }
    }
}

/** 空态工具条：百度九键功能条复刻；声韵/AI 开关移至 MainActivity（ImeSettings 总线）；onCursor 为光标面板开关。 */
@Composable
fun ToolButtons(
    openPanel: (KbPanel) -> Unit,
    onHideKb: () -> Unit = {},
) {
    // 顺序即百度工具条顺序；未接功能的键传空动作（占槽但仍出按压反馈，7 个按钮观感一致）。
    // 面板类工具（设置/表情/光标/语音）统一由 openPanel 派生；语音门控由调用方决定（voice 恒非空）。
    val tools = listOf(
        Tool(R.drawable.bd_toolbar_menu, "设置") { openPanel(KbPanel.Settings) },
        Tool(R.drawable.bd_toolbar_keyboard, "键盘"),
        Tool(R.drawable.bd_toolbar_emoji, "表情") { openPanel(KbPanel.Emoji) },
        Tool(R.drawable.bd_toolbar_cursor, "光标控制") { openPanel(KbPanel.Cursor) },
        Tool(R.drawable.bd_toolbar_voice, "语音") { openPanel(KbPanel.Voice) },
        Tool(R.drawable.bd_toolbar_read, "AI") { openPanel(KbPanel.Ai) },
        Tool(R.drawable.bd_toolbar_collapse, "收起键盘", onHideKb),
    )
    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        tools.forEach { t ->
            ToolSlot(Modifier.weight(1f), onClick = t.onClick, desc = t.desc) { ToolIcon(t.icon) }
        }
    }
}

/** 顶栏（无拼音时）：渲染 Panel 自有候选源；剪贴板信号在渲染期派生并优先（last-writer-wins）；null → 工具条。
 *  九键 CandArea 与 QWERTY/123 顶栏共用。 */
@Composable
fun TopBar(
    bar: CandidateBar,
    controller: NineKeyController,
    openPanel: (KbPanel) -> Unit,
    onHideKb: () -> Unit = {},
    modifier: Modifier = Modifier.fillMaxSize(),
    /** 联想上屏由九键面板提供（持有会话状态）；QWERTY/123 无组合上下文，传空实现。 */
    onAssoc: (String) -> CandSource.Assoc? = { null },
    /** 快捷回复候选（聊天输入页；IME 会话开始预查询一次）；空 = 不显示。 */
    quickActions: CandSource.QuickAction? = null,
    /** 关闭快捷回复（点 ×；九键面板置会话内关闭，本次输入会话不再显示）。 */
    onDismissQuickAction: () -> Unit = {},
) {
    val clipStore = LocalClipboardStore.current
    // 渲染期派生：复制文本覆盖 Panel 源；无信号时显示 Panel 源（Clip 不入 bar）；最后快捷回复（空态兜底）。
    val source = clipStore?.latestClip?.let { CandSource.Clip(it) } ?: bar.source ?: quickActions
    if (source == null) {
        Box(modifier) { ToolButtons(openPanel, onHideKb) }
        return
    }
    // 按类型分派提交动作；上屏/× 直接消费 latestClip（无中间变量）。
    val onPick: (String) -> Unit = { w ->
        when (source) {
            is CandSource.Email -> { controller.commitAscii(w); bar.set(null) }
            is CandSource.Assoc -> bar.set(onAssoc(w))
            is CandSource.Clip -> { controller.commitAscii(w); clipStore?.latestClip = null; bar.set(null) }
            is CandSource.QuickAction -> {
                controller.commitAscii(w)
                source.items.firstOrNull { it.phrase == w }?.fn?.invoke()
                bar.set(null)
            }
        }
    }
    val dismiss: () -> Unit = {
        bar.set(null)
        clipStore?.latestClip = null
        if (source is CandSource.QuickAction) onDismissQuickAction()
    }
    Box(modifier.padding(horizontal = kbMetrics().gapX9.dp)) {
        SuggestionRow(source, onPick, dismiss)
    }
}

/** 工具条一项：图标 + 无障碍描述 + 点击动作（未实现的功能给空动作，保留按压反馈）。 */
private class Tool(val icon: Int, val desc: String?, val onClick: () -> Unit = {})

/** 工具条按钮槽：等宽（weight 由调用方给）× 整行高，整槽可点（按压阴影=整槽，图标居中同心）。 */
@Composable
private fun ToolSlot(
    modifier: Modifier,
    onClick: () -> Unit,
    desc: String? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.fillMaxHeight()
            .clickable { KeyFeedback.tap(); onClick() }
            .semantics { if (desc != null) contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { content() }
}
