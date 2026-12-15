// ImeStatusBus.kt — IME 引擎状态总线：九键引擎发布 statusText，MainActivity（app 状态栏）Compose 订阅显示。
//   同进程内共享（IME 与 app 同 APK）；Compose 状态读写，双方均主线程。
package com.xna.lattice

import androidx.compose.runtime.mutableStateOf
import com.xna.lattice.ui.EditorActions
import com.xna.lattice.voice.VoiceProvider

object ImeStatusBus {
    /** 当前状态栏文本（九键引擎状态；空 = 无输入/非九键/键盘收起）。 */
    val text = mutableStateOf("")

    /** 重置用户词信号（计数器；MainActivity「清用户词」→ 九键清空 userCounts 并持久化）。 */
    val resetUser = mutableStateOf(0)

    /** 输入会话计数（onStartInputView 递增）：九键面板据此重建会话状态（组合/撤销栈/重排/候选/展开态）。 */
    val session = mutableStateOf(0)

    /** 按键震动开关（设置面板 ↔ LatticeImeService.vibrate 触觉；持久化见 ImeSettings；默认开）。 */
    val keyVibrate = mutableStateOf(true)

    /** 按键音开关（设置面板 ↔ LatticeImeService.vibrate 音效；持久化见 ImeSettings；默认开）。 */
    val keySound = mutableStateOf(true)

    /** 「切换输入法」按钮开关（app 主界面设置 ↔ IME 窗口 nav 空白区；持久化见 ImeSettings）。 */
    val showImeSwitch = mutableStateOf(false)

    /** 键盘底部 nav 空白高度覆盖（dp；0 = 跟随系统，调试用；持久化见 ImeSettings）。 */
    val navHeightDp = mutableStateOf(0f)

    /** 声韵提示开关（MainActivity 设置 ↔ 九键键面；持久化见 ImeSettings）。 */
    val keyHints = mutableStateOf(false)

    /** AI 候选重排开关（MainActivity 设置 ↔ 九键候选；持久化见 ImeSettings）。 */
    val aiRerank = mutableStateOf(false)

    /** 语音上屏后自动回车（语音面板 header 开关 ↔ VoiceController.commitFinal；持久化见 ImeSettings）。 */
    val voiceAutoEnter = mutableStateOf(false)

    /** 语音识别供应商（语音面板选择器 ↔ VoiceController.createClient；持久化见 ImeSettings；默认豆包）。 */
    val voiceProvider = mutableStateOf(VoiceProvider.DOUBAO)

    /** 快捷回复功能开关（app 设置 ↔ QuickActionService 生效；持久化见 ImeSettings；默认开）。 */
    val quickActionsEnabled = mutableStateOf(true)

    /** 当前输入框的编辑器动作（EditorInfo 动作码；NONE=回车换行）。回车键据此换文案与行为。 */
    val imeAction = mutableStateOf(EditorActions.NONE)
}
