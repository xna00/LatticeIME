// LatticeImeService.kt — 晶格输入法 IME：Compose 九键键盘宿主。
//   旧 librime/View 实现已废弃；此处只做 InputConnection 转发 + Compose 视图生命周期。
package com.xna.lattice

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.inputmethodservice.InputMethodService
import com.xna.lattice.ui.BUBBLE_ZONE_DP
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import android.content.BroadcastReceiver
import android.content.IntentFilter
import com.xna.lattice.core.UserCounts
import com.xna.lattice.ui.CursorDir
import com.xna.lattice.ui.CursorHost
import com.xna.lattice.ui.EditorActions
import com.xna.lattice.ui.LatticeImeRoot
import com.xna.lattice.ui.NineKeyController
import com.xna.lattice.ui.UserStore
import com.xna.lattice.ui.editorAction
import com.xna.lattice.voice.VoiceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class LatticeImeService : InputMethodService(), CursorHost,
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val userStore: UserStore by lazy { PrefsUserStore(this) }

    /** 当前九键控制器（Compose 就绪后回填；用于输入会话开始时清组合）。 */
    private var controller: NineKeyController? = null

    /** 语音输入控制器（实验：豆包内部接口；Compose 根 + 测试广播共用）。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val voice: VoiceController by lazy { VoiceController(this, this, serviceScope) }
    private var testReceiver: BroadcastReceiver? = null
    private var updateTestReceiver: BroadcastReceiver? = null

    // ---- Compose 生命周期 owner（IME 窗口非 Activity 窗口，需自备） ----
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val vmStore = ViewModelStore()
    private lateinit var savedStateController: SavedStateRegistryController

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = vmStore
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        // 用户设置（开关等）载入总线：幂等；app 侧 onCreate 也会调，谁先启动谁载入。
        ImeSettings.load(this)
        // performRestore 需在 owner 初始化期（lifecycle 仍 INITIALIZED）调用，再升 CREATED。
        savedStateController = SavedStateRegistryController.create(this)
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        // IME 窗口根(parentPanel)由 InputMethodService 建；Compose 在其上 findViewTreeLifecycleOwner()
        // 只向上找。故把 owner 设在窗口 decorView（parentPanel 的祖先，向上可达）。
        window.window?.decorView?.let { attachComposeOwners(it) }
        // 实验：debug 包监听「流音频文件」广播（adb 触发，跳过 mic 验证 ASR 链路）。
        if (BuildConfig.DEBUG) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                    val path = i?.getStringExtra("path") ?: return
                    voice.startFile(path)
                }
            }
            testReceiver = receiver
            ContextCompat.registerReceiver(
                this, receiver,
                IntentFilter("$packageName.VOICE_TEST_FILE"),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
        // 应用内更新（release-only）：IME service 存活期间定时检查 + 后台自动下载（UpdateManager 调度）。
        serviceScope.launch { UpdateManager.start(this@LatticeImeService, serviceScope) }
        // 实验：debug 包监听「强制检查更新」广播（adb 触发，跳过 debug 限制/版本比较，验证更新流程）。
        if (BuildConfig.DEBUG) {
            val updReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                    Log.i("LatticeUpdate", "收到 UPDATE_FORCE 广播")
                    serviceScope.launch { UpdateManager.checkNow(this@LatticeImeService, force = true) }
                }
            }
            updateTestReceiver = updReceiver
            ContextCompat.registerReceiver(
                this, updReceiver,
                IntentFilter("$packageName.UPDATE_FORCE"),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
    }

    override fun onCreateInputView(): View {
        // 气泡悬浮区（候选栏上方）窗口背景透明：该区不画底色，透出底层 App（= 百度气泡实现）。
        //   键盘内容区背景由 LatticeImeRoot 上色（KbColors.Bg）。
        //   注意：setBackgroundDrawable(null) 会被替换为默认黑背景（不透），须用透明色资源。
        window.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val composeView = ComposeView(this)
        attachComposeOwners(composeView)
        composeView.setContent {
            LatticeImeRoot(
                host = this,
                userStore = userStore,
                onControllerReady = { controller = it },
                onImeSwitch = { showImePicker() },
                onHideKb = { requestHideSelf(0) },
                voice = voice,
            )
        }
        return composeView
    }

    /** 给 ComposeView 挂 lifecycle/viewmodel owner（IME 窗口非 Activity 窗口，需自备）。 */
    private fun attachComposeOwners(view: View) {
        // ViewTree*Owner 是 Kotlin object；本工程 KMP 元数据解析下直接 import 偶发 Unresolved，
        // 故用反射按名挂接（运行时类必在 APK 内）。参数为 owner 本体（本服务实现对应接口）。
        setViewTreeOwner(view, "androidx.lifecycle.ViewTreeLifecycleOwner", this)
        setViewTreeOwner(view, "androidx.lifecycle.ViewTreeViewModelStoreOwner", this)
        setViewTreeOwner(view, "androidx.savedstate.ViewTreeSavedStateRegistryOwner", this)
    }

    private fun setViewTreeOwner(view: View, className: String, owner: Any) {
        try {
            val cls = Class.forName(className)
            val set = cls.methods.firstOrNull {
                it.name == "set" && it.parameterCount == 2 && it.parameterTypes[0] == View::class.java
            } ?: return
            set.invoke(null, view, owner)
        } catch (e: Exception) {
            // 反射失败仅降级（Compose 依赖 owner，缺失会崩溃）；留日志定位是哪个 owner 挂接失败。
            Log.w("LatticeIme", "挂 ViewTreeOwner 失败: $className", e)
        }
    }

    /**
     * 气泡悬浮区（透明）不遮挡 App：content/visible insets 只到候选栏顶（不含气泡区），
     *  App 只被压缩到候选栏顶，气泡区仍在 App 窗口覆盖内 → 透出底层 App 内容（= 百度）。
     *  touchable 只到键盘内容区（气泡区触摸穿透）。
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val bubblePx = (BUBBLE_ZONE_DP * resources.displayMetrics.density).toInt()
        outInsets.contentTopInsets = bubblePx
        outInsets.visibleTopInsets = bubblePx
        // TOUCHABLE_INSETS_CONTENT(=1)：仅键盘内容区可触摸，气泡悬浮区触摸穿透。
        outInsets.touchableInsets = 1
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        updateImeAction(info)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        updateImeAction(info)
        // 新输入会话：清空上一会话残留的组合（partial pinyin 不跨字段）。
        controller?.clearAll()
    }

    /** 输入框动作（搜索/发送/前往…）发布到总线：回车键文案与行为随输入框切换。 */
    private fun updateImeAction(info: EditorInfo?) {
        ImeStatusBus.imeAction.value = editorAction(info?.imeOptions ?: 0, info?.inputType ?: 0)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        ImeStatusBus.text.value = "" // 键盘收起：清 app 状态栏
        ImeStatusBus.imeAction.value = EditorActions.NONE
        voice.cancel() // 键盘收起/输入框切换：中止语音会话（不上屏）
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        vmStore.clear()
        testReceiver?.let { runCatching { unregisterReceiver(it) } }
        testReceiver = null
        updateTestReceiver?.let { runCatching { unregisterReceiver(it) } }
        updateTestReceiver = null
        UpdateManager.stop() // 停止更新调度（job 在 serviceScope，先复位 started 再取消 scope）
        voice.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    // ---- NineKeyHost ----

    override fun commitText(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    /** 成对插入：先提交整对，再回退光标（优先 setSelection；失败 fallback DPAD_LEFT×n）。 */
    override fun commitText(text: String, cursorBack: Int) {
        val ic = currentInputConnection ?: return
        if (cursorBack <= 0) {
            ic.commitText(text, 1)
            return
        }
        ic.commitText(text, 1)
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (ext != null && ext.selectionStart >= cursorBack) {
            val pos = ext.selectionStart - cursorBack
            ic.setSelection(pos, pos)
        } else {
            repeat(cursorBack) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
            }
        }
    }

    override fun backspaceChar() {
        currentInputConnection?.deleteSurroundingText(1, 0)
    }

    /** 清空当前输入框全部文本（退格上划手势）：取全文本按光标位置删光前后；取不到时按前后长度兜底。 */
    override fun clearInput() {
        val ic = currentInputConnection ?: return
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

    /**
     * 回车键动作：输入框声明了动作（搜索/发送/前往…）→ performEditorAction；
     * 否则（含多行框 / NO_ENTER_ACTION）→ 发 KEYCODE_ENTER 键事件（比 commitText("\n") 更标准：
     * 不往单行框塞非法换行，且兼容自己监听回车的 App）。点击时重读 currentInputEditorInfo，
     * 防 App 中途改 imeOptions 后键面文案与实际行为不一致。
     */
    override fun performImeAction() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = editorAction(info?.imeOptions ?: 0, info?.inputType ?: 0)
        if (action != EditorActions.NONE && ic.performEditorAction(action)) return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    override fun vibrate() {
        // 标准按键反馈：KEYBOARD_TAP 触觉 + FX_KEY_CLICK 点击音（尊重系统「触摸反馈/按键音」设置）。
        window.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.playSoundEffect(AudioManager.FX_KEY_CLICK)
    }

    /** 快速切换输入法：弹系统输入法选择器（仅根组件经 onImeSwitch 回调触发，不进面板/宿主接口）。 */
    private fun showImePicker() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
    }

    override fun contextText(): String =
        currentInputConnection?.getTextBeforeCursor(RERANK_CONTEXT_CHARS, 0)?.toString() ?: ""

    // ---- NineKeyHost：光标控制面板（工具栏 `‹I›`；InputConnection + 系统剪贴板） ----

    override fun cursorSelectingChanged(selecting: Boolean) {
        selAnchor = -1 // 选择模式开关变化：重置选区锚点（下次扩展移动时 lazy 记录）
    }

    override fun cursorMove(dir: CursorDir, extend: Boolean) {
        val ic = currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val text = ext.text.toString()
        val selStart = ext.selectionStart.coerceIn(0, text.length)
        val selEnd = ext.selectionEnd.coerceIn(0, text.length)
        // 用 setSelection 精确移动（不依赖编辑器对 DPAD 的处理；部分输入框 sendKeyEvent 不移动光标）。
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

    /** 选区锚点（「开始选择」进入选择模式时记录；扩展移动保持锚点、移动活动端）。 */
    private var selAnchor = -1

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

    override fun cursorHome() {
        val ic = currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val sel = ext.selectionStart.coerceIn(0, ext.text.length)
        val lineStart = ext.text.lastIndexOf('\n', sel - 1) + 1 // 多行按 \n 分行；单行 = 0
        ic.setSelection(lineStart, lineStart)
    }

    override fun cursorEnd() {
        val ic = currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val sel = ext.selectionStart.coerceIn(0, ext.text.length)
        val nl = ext.text.indexOf('\n', sel)
        val lineEnd = if (nl == -1) ext.text.length else nl
        ic.setSelection(lineEnd, lineEnd)
    }

    override fun cursorSelectAll() {
        val ic = currentInputConnection ?: return
        val ext = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        ic.setSelection(0, ext.text.length)
    }

    override fun cursorCopy(): String? {
        val ic = currentInputConnection ?: return null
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

    override fun cursorPaste() {
        val ic = currentInputConnection ?: return
        val clip = clipboard()?.primaryClip?.takeIf { it.itemCount > 0 } ?: return
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
        ic.commitText(text, 1) // commitText 覆盖当前选区
    }

    override fun cursorPasteText(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    /** 粘贴剪贴板图片条目：编辑器支持 commitContent image 则直插；不支持/插入失败仅 Toast（不写回系统剪贴板——这类编辑器贴图片基本无效，且 setPrimaryClip 会触发监听重复入库）。 */
    override fun pasteImage(id: String) {
        val file = File(filesDir, "clipboard_imgs/$id.png")
        if (!file.exists()) return
        val ic = currentInputConnection ?: return
        val editorInfo = currentInputEditorInfo
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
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
        Toast.makeText(this, "当前输入框不支持图片", Toast.LENGTH_SHORT).show()
    }

    private fun clipboard(): ClipboardManager? =
        getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    companion object {
        /** AI 重排上下文窗口 = model.json context_chars（64 字符）。 */
        const val RERANK_CONTEXT_CHARS = 64
    }
}

/** 用户词频持久化（SharedPreferences；格式 "词=频,词=频"）。 */
class PrefsUserStore(context: Context) : UserStore {
    private val prefs = context.getSharedPreferences(ImeSettings.PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadCounts(): UserCounts {
        val s = prefs.getString("userCounts", null) ?: return emptyMap()
        return s.split(",").mapNotNull { pair ->
            val i = pair.lastIndexOf('=')
            if (i <= 0) return@mapNotNull null
            val w = pair.substring(i + 1).toIntOrNull() ?: return@mapNotNull null
            pair.substring(0, i) to w
        }.toMap()
    }

    override fun saveCounts(counts: UserCounts) {
        prefs.edit().putString("userCounts", counts.entries.joinToString(",") { "${it.key}=${it.value}" }).apply()
    }
}
