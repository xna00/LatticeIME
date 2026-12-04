// CursorOps.kt — 光标控制/剪贴板 InputConnection 操作（从 LatticeImeService 拆出）。
//   光标面板（CursorController → CursorHost）在 IME 层走 InputConnection + 系统剪贴板；此处为纯操作实现，
//   LatticeImeService 仅保留 CursorHost override 的逐行委托。纯算法 cursorMoveBy 随移（可 JVM 测）。
package com.xna.lattice

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.view.inputmethod.ExtractedTextRequest
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.xna.lattice.ui.CursorDir
import java.io.File

/** 光标控制/剪贴板 InputConnection 操作（Service 字段持有；同生命周期，无泄漏）。 */
class CursorOps(private val service: LatticeImeService) {

    /** 选区锚点（「开始选择」进入选择模式时记录；扩展移动保持锚点、移动活动端）。 */
    private var selAnchor = -1

    /** 选择模式开关变化：重置选区锚点（下次扩展移动时 lazy 记录）。 */
    fun selectingChanged(selecting: Boolean) {
        selAnchor = -1
    }

    /** 移动光标：用 setSelection 精确移动（不依赖编辑器对 DPAD 的处理；部分输入框 sendKeyEvent 不移动光标）。 */
    fun move(dir: CursorDir, extend: Boolean) {
        val ic = service.currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val text = ext.text.toString()
        val selStart = ext.selectionStart.coerceIn(0, text.length)
        val selEnd = ext.selectionEnd.coerceIn(0, text.length)
        if (extend) {
            if (selAnchor < 0) selAnchor = selStart // 首次扩展记录锚点（collapsed 时 selStart==selEnd）
            // 活动端 = 选区中非锚点端（反向选择时锚点可能是 selEnd，活动端是 selStart）。
            val active = if (selAnchor == selEnd) selStart else selEnd
            val newActive = cursorMoveBy(text, active, dir)
            ic.setSelection(selAnchor, newActive)
        } else {
            selAnchor = -1
            val newPos = cursorMoveBy(text, selEnd, dir)
            ic.setSelection(newPos, newPos)
        }
    }

    /** 按方向计算光标新位置：左右±1；上下按行（保持列偏移，首行→行首、末行→行尾）。 */
    private fun cursorMoveBy(text: String, pos: Int, dir: CursorDir): Int = when (dir) {
        CursorDir.Left -> (pos - 1).coerceAtLeast(0)
        CursorDir.Right -> (pos + 1).coerceAtMost(text.length)
        CursorDir.Up -> {
            val lineStart = text.lastIndexOf('\n', pos - 1) + 1
            if (lineStart == 0) 0 else {
                val prevEnd = lineStart - 1
                val prevStart = text.lastIndexOf('\n', prevEnd - 1) + 1
                minOf(prevStart + (pos - lineStart), prevEnd)
            }
        }
        CursorDir.Down -> {
            val nl = text.indexOf('\n', pos)
            if (nl == -1) text.length else {
                val lineStart = text.lastIndexOf('\n', pos - 1) + 1
                val nextStart = nl + 1
                val nextNl = text.indexOf('\n', nextStart)
                val nextEnd = if (nextNl == -1) text.length else nextNl
                minOf(nextStart + (pos - lineStart), nextEnd)
            }
        }
    }

    /** 跳到光标所在行行首。 */
    fun home() {
        val ic = service.currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val sel = ext.selectionStart.coerceIn(0, ext.text.length)
        val lineStart = ext.text.lastIndexOf('\n', sel - 1) + 1 // 多行按 \n 分行；单行 = 0
        ic.setSelection(lineStart, lineStart)
    }

    /** 跳到光标所在行行尾。 */
    fun end() {
        val ic = service.currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val sel = ext.selectionStart.coerceIn(0, ext.text.length)
        val nl = ext.text.indexOf('\n', sel)
        val lineEnd = if (nl == -1) ext.text.length else nl
        ic.setSelection(lineEnd, lineEnd)
    }

    /** 全选当前输入框文本。 */
    fun selectAll() {
        val ic = service.currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        ic.setSelection(0, ext.text.length)
    }

    /** 复制：选区（无选区→光标所在行）写入系统剪贴板；返回复制文本（面板剪贴板历史用），失败返回 null。 */
    fun copy(): String? {
        val ic = service.currentInputConnection ?: return null
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return null
        val text = ext.text.toString()
        val s = ext.selectionStart.coerceIn(0, text.length)
        val e = ext.selectionEnd.coerceIn(0, text.length)
        val start = minOf(s, e)
        val end = maxOf(s, e)
        val copied = if (start != end) {
            text.substring(start, end)
        } else {
            // 无选区 → 复制光标所在行（行首到行尾，同主流编辑器「复制行」）。
            val ls = text.lastIndexOf('\n', start - 1) + 1
            val le = text.indexOf('\n', start).let { if (it == -1) text.length else it }
            text.substring(ls, le)
        }
        if (copied.isEmpty()) return null
        clipboard()?.setPrimaryClip(ClipData.newPlainText("lattice", copied))
        return copied
    }

    /** 粘贴系统剪贴板（替换当前选区）。 */
    fun paste() {
        val ic = service.currentInputConnection ?: return
        val clip = clipboard()?.primaryClip?.takeIf { it.itemCount > 0 } ?: return
        val text = clip.getItemAt(0).coerceToText(service)?.toString() ?: return
        ic.commitText(text, 1) // commitText 覆盖当前选区
    }

    /** 粘贴指定文本（剪贴板历史条目；替换当前选区）。 */
    fun pasteText(text: String) {
        service.currentInputConnection?.commitText(text, 1)
    }

    /** 粘贴剪贴板图片条目：编辑器支持 commitContent image 则直插；不支持/插入失败仅 Toast（不写回系统剪贴板——这类编辑器贴图片基本无效，且 setPrimaryClip 会触发监听重复入库）。 */
    fun pasteImage(id: String) {
        val file = File(service.filesDir, "clipboard_imgs/$id.png")
        if (!file.exists()) return
        val ic = service.currentInputConnection ?: return
        val editorInfo = service.currentInputEditorInfo
        val uri = FileProvider.getUriForFile(service, "${service.packageName}.fileprovider", file)
        if (editorInfo != null) {
            val supported = EditorInfoCompat.getContentMimeTypes(editorInfo).any { it.startsWith("image/") }
            if (supported) {
                val info = InputContentInfoCompat(
                    uri, ClipDescription("image", arrayOf("image/png", "image/jpeg", "image/gif")), null,
                )
                // 发送方侧先授予 URI 读权限（微信收到 commitContent 后要读 URI；不先 grant 会 SecurityException → 编辑器拒收）。
                // 异常时 flags=0 重试；仍失败才走提示。
                try {
                    info.requestPermission()
                    if (InputConnectionCompat.commitContent(ic, editorInfo, info, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)) return
                } catch (e: Exception) {
                    if (InputConnectionCompat.commitContent(ic, editorInfo, info, 0, null)) return
                }
            }
        }
        Toast.makeText(service, "当前输入框不支持图片", Toast.LENGTH_SHORT).show()
    }

    /** 清空当前输入框全部文本（退格上划手势）：取全文本按光标位置删光前后；取不到时按前后长度兜底。 */
    fun clearInput() {
        val ic = service.currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (ext != null && ext.text.isNotEmpty()) {
            val total = ext.text.length
            val start = ext.selectionStart.coerceIn(0, total)
            ic.deleteSurroundingText(start, total - start)
        } else {
            // 兜底：getExtractedText 失败（个别输入框）时，按光标前/后文本长度分别删。
            val before = ic.getTextBeforeCursor(1024, 0)?.length ?: 0
            val after = ic.getTextAfterCursor(1024, 0)?.length ?: 0
            ic.deleteSurroundingText(before, after)
        }
    }

    private fun clipboard(): ClipboardManager? =
        service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
}
