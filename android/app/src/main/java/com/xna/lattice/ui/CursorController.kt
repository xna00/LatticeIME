// CursorController.kt — 光标控制面板（工具栏 `‹I›`）：选择模式状态 + 方向盘/行首行尾/全选/复制/粘贴/退格/回车分发。
//   独立关注点（从 NineKeyController 拆出）：分发经 CursorHost（IME 层走 InputConnection/系统剪贴板）；
//   reset 只复位选择态——进入/离开面板的拼音清空由 NineKeyController.resetCursorPanel 协调。
package com.xna.lattice.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 光标控制面板方向盘方向（工具栏 `‹I›` 面板）。 */
enum class CursorDir { Up, Down, Left, Right }

/** 光标面板宿主：IME 层实现走 InputConnection/系统剪贴板；默认 no-op 供测试/未接（与核心 NineKeyHost 分离）。 */
interface CursorHost : NineKeyHost {
    /** 移动光标一格（extend=选择模式：扩展选区）。 */
    fun cursorMove(dir: CursorDir, extend: Boolean) {}
    /** 选择模式开关同步（「开始选择」toggle；IME 层据此重置选区锚点）。 */
    fun cursorSelectingChanged(selecting: Boolean) {}
    /** 跳到光标所在行行首。 */
    fun cursorHome() {}
    /** 跳到光标所在行行尾。 */
    fun cursorEnd() {}
    /** 全选当前输入框文本。 */
    fun cursorSelectAll() {}
    /** 复制：选区（无选区→光标所在行）写入系统剪贴板；返回复制文本（面板剪贴板历史用），失败返回 null。 */
    fun cursorCopy(): String? = null
    /** 粘贴系统剪贴板（替换当前选区）。 */
    fun cursorPaste() {}
    /** 粘贴指定文本（剪贴板历史条目；替换当前选区）。 */
    fun cursorPasteText(text: String) {}
    /** 粘贴剪贴板图片条目（id=store 落盘 id）：编辑器支持 commitContent image 用之；否则图写回系统剪贴板并提示。 */
    fun pasteImage(id: String) {}
}

/** 光标控制面板状态 + 分发（选择模式 toggle、方向盘、行首尾/全选/复制/粘贴/退格/回车）。 */
class CursorController(private val host: CursorHost) {
    /** 选择模式：「开始选择」toggle；开启后方向键扩展选区（再次点击取消）。 */
    var cursorSelecting by mutableStateOf(false)
        private set

    /** 复位选择态（进入/离开面板调用；拼音清空由调用方经 controller.clearAll 协调）。 */
    fun reset() { cursorSelecting = false }

    /** 「开始选择」toggle：进入/退出选择模式（后续方向键扩展选区）；同步 IME 层选区锚点。 */
    fun toggleSelect() {
        host.vibrate()
        cursorSelecting = !cursorSelecting
        host.cursorSelectingChanged(cursorSelecting)
    }

    /** 方向盘移动光标：选择模式下扩展选区（extend 由 host 侧实现）。 */
    fun move(dir: CursorDir) { host.vibrate(); host.cursorMove(dir, cursorSelecting) }

    /** 跳到光标所在行行首。 */
    fun home() { host.vibrate(); host.cursorHome() }

    /** 跳到光标所在行行尾。 */
    fun end() { host.vibrate(); host.cursorEnd() }

    /** 全选当前输入框文本。 */
    fun selectAll() { host.vibrate(); host.cursorSelectAll() }

    /** 粘贴系统剪贴板（替换当前选区）。 */
    fun paste() { host.vibrate(); host.cursorPaste() }

    /** 面板退格：删光标前一字符（编辑态，不经拼音组合撤销栈）。 */
    fun backspace() { host.vibrate(); host.backspaceChar() }

    /** 面板回车：编辑器动作（无动作换行），同键盘回车键。 */
    fun enter() { host.vibrate(); host.performImeAction() }

    /** 复制（host 写系统剪贴板）；历史入 ClipboardStore（系统剪贴板监听自动收录，此处不重复记）。 */
    fun copy() { host.vibrate(); host.cursorCopy() }
}
