// QuickActionService.kt — 快捷回复无障碍服务：在微信聊天输入页显示快捷回复短语，点按上屏后手势点击发送按钮。
//   省电：不监听事件/不遍历节点；无 barrier 树读取。IME 侧 onStartInputView 拿 EditorInfo 判定微信聊天框后
//   调 refreshPending(info) 同步算一次并缓存，面板首帧 consumePending() 读走。
//   点发送 = dispatchGesture 按 dp 锚定「屏幕右缘 + IME 窗口顶」坐标（微信 8.0.81 实测: 右缘 35dp、IME 顶 32dp）。
//   需用户在系统设置手动启用（onServiceConnected 设 instance）。
package com.xna.lattice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import com.xna.lattice.ui.QuickActionItem
import kotlin.math.roundToInt

class QuickActionService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: QuickActionService? = null

        /** onStartInputView 预查询缓存（键盘视图合成前填好；面板首帧 consume 读走 → 首帧即显示，无工具条闪变）。 */
        @Volatile
        private var pending: List<QuickActionItem>? = null

        /** 本次是微信聊天输入框（refreshPending 缓存）：语音 PTT 下滑据此点发送按钮。 */
        @Volatile
        private var lastWechatChat = false

        /** 最近一次 onStartInputView 的 EditorInfo（AI 面板/上下文探索用；不限定微信，任何输入框都有）。 */
        @Volatile
        private var lastEditorInfo: EditorInfo? = null

        /** IME onStartInputView 调用：拿 EditorInfo 同步判定并缓存（非微信聊天框/服务未启用 → null）。 */
        fun refreshPending(info: EditorInfo?) {
            pending = instance?.quickActions(info)
            lastWechatChat = instance != null && isWechatChatEditor(info)
            lastEditorInfo = info
        }

        /** AI 面板读最近 EditorInfo（未开无障碍/无输入会话 → null）。 */
        fun lastEditorInfo(): EditorInfo? = lastEditorInfo

        // ---- AI 上下文持续记录（无障碍遍历；节流 + 有界缓冲；IME 可见时冻结） ----
        //   思路：弹层（B 站/小红书/知乎评论框）打开时系统把底层页面从无障碍树移除（平台限制）；
        //   故在「浏览页面（无输入焦点）」阶段持续记录窗口文本，打开输入框后冻结——AI 面板用冻结前
        //   的缓冲做上下文。电池：节流合并事件（不逐帧遍历）+ 限深/限节点/限字符 + IME 可见时停。

        /** IME 可见（onStartInputView）：冻结记录——保留弹层前的页面内容，不记弹层/键盘噪声。 */
        @Volatile
        private var recordingFrozen = false

        /** 已记录快照（去重，最近的在后）；仅主线程读写（无障碍/IME 回调均主线程）。 */
        private val recorded = mutableListOf<String>()

        /** 上次 dump 时间（节流：合并高频内容变化事件）。 */
        @Volatile
        private var lastDumpMs = 0L

        private const val RECORD_THROTTLE_MS = 1500L
        private const val RECORD_DEPTH = 12
        private const val RECORD_NODES = 200
        private const val RECORD_DUMP_CHARS = 3000
        private const val RECORD_TOTAL_CHARS = 8000
        private const val RECORD_MAX_SNAPSHOTS = 4

        /** IME onStartInputView：冻结记录（保留打开输入框前的页面上下文）。 */
        fun onImeShown() { recordingFrozen = true }

        /** IME 收起（onFinishInputView）：解除冻结并清空缓冲，开始记录新浏览会话。 */
        fun onImeHidden() {
            recordingFrozen = false
            recorded.clear()
            lastDumpMs = 0L
        }

        /** AI 面板读已记录上下文（快照按时间序连接；IME 可见时 = 打开输入框前的页面内容）。 */
        fun recordedContext(): String = recorded.joinToString("\n\n----\n\n")

        /** 已记录快照数（AI 面板状态提示）。 */
        fun recordedCount(): Int = recorded.size

        /** 当前（缓存）是微信聊天输入框且无障碍服务已启用 → 语音下滑可点发送。 */
        fun isWechatChatNow(): Boolean = instance != null && lastWechatChat

        private fun isWechatChatEditor(info: EditorInfo?): Boolean {
            if (info == null || info.packageName != WECHAT_PKG) return false
            return info.extras?.getBoolean("IS_CHAT_EDITOR", false) == true
        }

        /** 面板首帧读走（读后清空，幂等；未被读走则下次会话 onStartInputView 覆盖）。 */
        fun consumePending(): List<QuickActionItem>? = pending.also { pending = null }

        private const val WECHAT_PKG = "com.tencent.mm"
        private const val TAG = "LatticeQuickAction"

        /** 发送按钮中心相对屏幕右缘 / IME 窗口顶部的 dp 偏移（微信 8.0.81 实测，见文档/注释）。 */
        private const val SEND_X_FROM_RIGHT_DP = 35f
        private const val SEND_Y_FROM_IME_TOP_DP = 32f

        /** 等微信处理 commitText 并切出「发送」按钮后再点（固定延迟，实测 150ms 可用）。 */
        private const val SEND_TAP_DELAY_MS = 150L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendTap = Runnable { performSendTap() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // AI 上下文记录：节流遍历当前活动窗口文本（IME 可见时冻结；节流/限深/限节点省电）。
        maybeRecordContext()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        pending = null
        recorded.clear()
        mainHandler.removeCallbacks(sendTap)
        return super.onUnbind(intent)
    }

    /** 节流 + 冻结后遍历活动窗口文本存入缓冲（只主线程；AccessibilityNodeInfo 主线程约束）。 */
    private fun maybeRecordContext() {
        if (recordingFrozen) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDumpMs < RECORD_THROTTLE_MS) return
        lastDumpMs = now
        val text = dumpActiveWindowText() ?: return
        if (recorded.lastOrNull() == text) return // 内容未变不重复存
        recorded += text
        var total = recorded.sumOf { it.length }
        while ((total > RECORD_TOTAL_CHARS || recorded.size > RECORD_MAX_SNAPSHOTS) && recorded.size > 1) {
            total -= recorded.removeAt(0).length
        }
    }

    /** 遍历活动窗口节点，聚合 text/contentDescription（跳过 bounds/resourceId——LLM 用不到，省开销）。 */
    private fun dumpActiveWindowText(): String? {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return null
        val sb = StringBuilder()
        val c = intArrayOf(0, 0) // [0]=节点数, [1]=已用字符
        collectText(root, sb, c, 0)
        val out = sb.toString().trim()
        return out.ifEmpty { null }
    }

    private fun collectText(n: AccessibilityNodeInfo?, sb: StringBuilder, c: IntArray, depth: Int) {
        if (n == null || c[0] >= RECORD_NODES || c[1] >= RECORD_DUMP_CHARS || depth > RECORD_DEPTH) return
        c[0]++
        val text = n.text?.toString()?.trim()
        val desc = n.contentDescription?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(text); c[1] = sb.length
        }
        if (!desc.isNullOrEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(desc); c[1] = sb.length
        }
        for (i in 0 until n.childCount) {
            if (c[0] >= RECORD_NODES || c[1] >= RECORD_DUMP_CHARS) return
            collectText(n.getChild(i), sb, c, depth + 1)
        }
    }

    /** 当前是微信聊天输入框 → 快捷回复列表；否则 null。
     *  判定直接来自 IME 的 EditorInfo：包名 com.tencent.mm + extras 的 IS_CHAT_EDITOR=true
     *  （微信 8.0.81 实测，不依赖无障碍树；失效时再改）。
     *  功能开关（ImeSettings.quickActionsEnabled）关闭时直接返回 null；短语读 ImeSettings.quickReplies，空配置 → null。 */
    fun quickActions(info: EditorInfo?): List<QuickActionItem>? {
        if (!ImeSettings.isQuickActionsEnabled(this)) return null
        if (!isWechatChatEditor(info)) return null
        val replies = ImeSettings.quickReplies(this)
        return replies.map { QuickActionItem(it) { tapSend() } }.ifEmpty { null }
    }

    /** 上屏后短暂延迟再点发送（有新的点击时取消上一次待执行点击）。语音 PTT 下滑（微信聊天）也复用。 */
    fun tapSend() {
        mainHandler.removeCallbacks(sendTap)
        mainHandler.postDelayed(sendTap, SEND_TAP_DELAY_MS)
    }

    private fun performSendTap() {
        val ctx = instance ?: return
        val dm = ctx.resources.displayMetrics
        val imeTop = imeWindowTop(ctx) ?: run {
            Log.w(TAG, "未找到 IME 窗口，跳过发送点击")
            return
        }
        val x = (dm.widthPixels - SEND_X_FROM_RIGHT_DP * dm.density).roundToInt().toFloat()
        val y = (imeTop - SEND_Y_FROM_IME_TOP_DP * dm.density).roundToInt().toFloat()
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0L, 40L))
            .build()
        val ok = ctx.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "点击发送 ($x, $y)")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "点击发送取消 ($x, $y)")
            }
        }, null)
        if (!ok) Log.w(TAG, "dispatchGesture 提交失败 ($x, $y)")
    }

    private fun imeWindowTop(ctx: AccessibilityService): Int? {
        val rect = Rect()
        val ime = ctx.windows?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        ime.getBoundsInScreen(rect)
        return rect.top
    }
}
