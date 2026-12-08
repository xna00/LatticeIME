// CandSource.kt — 顶栏候选源（sum type）：每个子类一种来源，字段即语义，提交动作由类型决定。
//   候选源归使用它的 Panel 所有（CandidateBar），不进 NineKeyController；切面板随组件卸载自然清空。
//   引擎上屏只返回 Assoc 值（不写状态）；Email 在按键处派生、Clip 在渲染期从 latestClip 派生（React 式）。
//   加新源 = 加子类（自带 words）+ SuggestionRow 提交分支 + 生成处构造（如后续 ContextSuggestService 的 QuickReply）。
package com.xna.lattice.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface CandSource {
    /** 候选词条（渲染只认这一个；提交动作按子类分派）。 */
    val words: List<String>
    /** 邮箱域名候选（上屏 `@` 后显示）。 */
    data class Email(val suffixes: List<String>) : CandSource {
        override val words get() = suffixes
    }
    /** 上屏联想候选（提交汉字后显示；链式联想）。 */
    data class Assoc(val cands: List<String>) : CandSource {
        override val words get() = cands
    }
    /** 剪贴板候选（最新复制文本；粘贴即消费）。 */
    data class Clip(val text: String) : CandSource {
        override val words get() = listOf(text)
    }
    /** 快捷回复候选（聊天输入页）：每项 = (短语, 上屏后动作)；点按上屏短语并执行对应动作（如无障碍点发送）。 */
    data class QuickAction(val items: List<QuickActionItem>) : CandSource {
        override val words get() = items.map { it.phrase }
    }
}

/** 快捷回复项：短语 + 上屏后执行的动作（如经无障碍点击「发送」）。 */
data class QuickActionItem(val phrase: String, val fn: () -> Unit)

/** 纯派生：上屏 `@` → 邮箱域名候选；其它字符 → 无候选。 */
fun emailSourceOf(text: String): CandSource? =
    if (text.endsWith("@")) CandSource.Email(EMAIL_SUFFIXES) else null

/** 面板内候选状态（React 式：state 归使用它的 Panel 所有，切面板随卸载清空）。
 *  只存引擎上屏返回的 Assoc / QWERTY·数字面板产生的 Email；Clip 不入本状态，渲染期从 latestClip 派生。 */
class CandidateBar {
    var source by mutableStateOf<CandSource?>(null)
        private set

    fun set(s: CandSource?) { source = s }
}
