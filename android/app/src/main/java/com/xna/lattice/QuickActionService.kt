// QuickActionService.kt — 快捷回复无障碍服务：在聊天输入页显示快捷回复短语，点按后自动上屏并点击发送按钮。
//   省电：onAccessibilityEvent 不遍历不缓存（只记前台 Activity 类名）；IME 侧每输入会话调一次 quickActions() 现查。
//   判定 = 当前 Activity 是微信主框架 LauncherUI（单 Activity，聊天会话/主界面共用，Fragment 切换）
//         且活动 APP 窗口含可聚焦输入 EditText；搜索/朋友圈等独立 Activity（FTSMainUI 等）排除。
//   点发送 = 按文本「发送」匹配可点击节点。需用户在系统设置手动启用（onServiceConnected 设 instance）。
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

        /** 目标 app 包名前缀（微信）。 */
        private const val WECHAT_PKG = "com.tencent.mm"
    }

    /** 当前前台 Activity 类名（TYPE_WINDOW_STATE_CHANGED 提供）；微信聊天会话在 LauncherUI（单 Activity，Fragment 切换）。 */
    @Volatile
    private var currentActivity: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 省电：只记前台 Activity 类名（聊天页判定用），不遍历、不缓存。
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // 只认应用主窗口（Activity）；键盘(SoftInputWindow)/Overlay/Dialog 会污染 currentActivity（返回再进聊天丢 QuickAction），忽略。
        val isAppWindow = getWindows()?.any {
            it.id == event.windowId && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        } == true
        if (isAppWindow) event.className?.toString()?.let { currentActivity = it }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** 当前是微信聊天输入页（Activity=LauncherUI 主框架 + 可聚焦输入框）→ 快捷回复列表；否则 null。
     *  搜索/朋友圈等独立 Activity（FTSMainUI 等）由 currentActivity 排除；主界面 Tab 由输入框排除。
     *  功能开关（ImeSettings.quickActionsEnabled）关闭时直接返回 null（授权仍在，但不出快捷回复）。
     *  短语读配置（ImeSettings.quickReplies，可编辑）；空配置 → null（不出快捷回复行）。 */
    fun quickActions(): List<QuickActionItem>? {
        if (!ImeSettings.isQuickActionsEnabled(this)) return null
        if (currentActivity?.endsWith(".LauncherUI") != true) return null
        val root = appRoot() ?: return null
        val hasInput = findNode(root) { it.className?.toString()?.endsWith("EditText") == true && it.isFocusable } != null
        if (!hasInput) return null
        val replies = ImeSettings.quickReplies(this)
        return replies.map { QuickActionItem(it) { instance?.tapSend("发送") } }.ifEmpty { null }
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
