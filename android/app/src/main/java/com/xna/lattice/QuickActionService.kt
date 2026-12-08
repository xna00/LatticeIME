// QuickActionService.kt — 快捷回复无障碍服务：在聊天输入页显示快捷回复短语，点按后自动上屏并点击发送按钮。
//   省电：onAccessibilityEvent 不遍历不缓存；IME 侧每输入会话调一次 quickActions() 现查（按需读活动 APP 窗口）。
//   判定 = 活动 APP 窗口（微信包名）含可聚焦输入 EditText；点发送 = 按文本「发送」匹配可点击节点。
//   需用户在系统设置手动启用（onServiceConnected 设 instance；未启用 instance=null → IME 侧优雅降级不显示）。
package com.xna.lattice

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.xna.lattice.ui.QuickActionItem

class QuickActionService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: QuickActionService? = null

        /** onStartInputView 预查询缓存（键盘视图合成前填好；面板首帧 consume 读走 → 首帧即显示，无工具条闪变）。 */
        @Volatile
        private var pending: List<QuickActionItem>? = null

        /** IME onStartInputView 调用：同步查一次并缓存（聊天页/服务启用才非空；主线程反向 DFS 找输入框，实测 ~14ms）。 */
        fun refreshPending() { pending = instance?.quickActions() }

        /** 面板首帧读走（读后清空，幂等；未被读走则下次会话 onStartInputView 覆盖）。 */
        fun consumePending(): List<QuickActionItem>? = pending.also { pending = null }

        /** 硬编码快捷回复短语（provider 写死代码）。 */
        private val QUICK_REPLIES = listOf("好的", "谢谢", "收到")

        /** 目标 app 包名前缀（微信）。 */
        private const val WECHAT_PKG = "com.tencent.mm"
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 省电：不遍历、不缓存；聊天页判定在 quickActions() 调用时现查。
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** 活动 APP 窗口是聊天输入页（微信包名 + 可聚焦输入框）→ 快捷回复列表；否则 null。 */
    fun quickActions(): List<QuickActionItem>? {
        val root = appRoot() ?: return null
        val hasInput = findNode(root) { it.className?.toString()?.endsWith("EditText") == true && it.isFocusable } != null
        return if (hasInput) QUICK_REPLIES.map { QuickActionItem(it) { instance?.tapSend("发送") } } else null
    }

    /** 点「发送」：按文本/描述匹配可点击节点并 ACTION_CLICK；发送按钮延迟启用 → 后台线程短重试。 */
    private fun tapSend(label: String) {
        Thread {
            repeat(5) {
                val root = appRoot() ?: return@Thread
                val node = findNode(root) {
                    it.isClickable && (it.text?.toString() == label || it.contentDescription?.toString() == label)
                }
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@Thread
                try { Thread.sleep(100) } catch (_: InterruptedException) { return@Thread }
            }
        }.start()
    }

    /** 活动 APP 窗口根：IME 弹起时 rootInActiveWindow 可能返回 IME 窗 → 用 getWindows() 取目标 APP 窗兜底。 */
    private fun appRoot(): AccessibilityNodeInfo? {
        rootInActiveWindow?.let { r ->
            if (r.packageName?.toString()?.startsWith(WECHAT_PKG) == true) return r
        }
        return getWindows()?.firstOrNull { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                w.root?.packageName?.toString()?.startsWith(WECHAT_PKG) == true
        }?.root
    }

    /** 从底往上 DFS 找匹配节点（聊天输入框在树底部 → 反向遍历先下探底部子树，跳过上方消息列表，快一个量级）。
     *  存在性/布尔语义与前向一致（只问「有没有可聚焦 EditText」，多个时反向取底部那个 = 聊天输入框）。 */
    private fun findNode(root: AccessibilityNodeInfo, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(root)) return root
        for (i in root.childCount - 1 downTo 0) {
            val c = root.getChild(i) ?: continue
            findNode(c, match)?.let { return it }
        }
        return null
    }
}
