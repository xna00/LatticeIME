// LatticeImeService.kt — 晶格输入法 IME：Compose 九键键盘宿主。
//   旧 librime/View 实现已废弃；此处只做 InputConnection 转发 + Compose 视图生命周期。
package com.xna.lattice

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.app.AlertDialog
import android.view.WindowManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.core.content.ContextCompat
import androidx.compose.runtime.CompositionLocalProvider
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
import com.xna.lattice.ui.CursorDir
import com.xna.lattice.ui.CursorHost
import com.xna.lattice.ui.ClipboardStore
import com.xna.lattice.ui.LocalClipboardStore
import com.xna.lattice.ui.EditorActions
import com.xna.lattice.ui.LatticeImeRoot
import com.xna.lattice.ui.NineKeyController
import com.xna.lattice.ui.PrefsUserStore
import com.xna.lattice.ui.UserStore
import com.xna.lattice.update.UpdateManager
import com.xna.lattice.ui.editorAction
import com.xna.lattice.voice.VoiceController
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LatticeImeService : InputMethodService(), CursorHost,
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val userStore: UserStore by lazy { PrefsUserStore(this) }

    /** 当前九键控制器（Compose 就绪后回填；用于输入会话开始时清组合）。 */
    private var controller: NineKeyController? = null

    /** 语音输入控制器（实验：豆包内部接口；Compose 根 + 测试广播共用）。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val voice: VoiceController by lazy { VoiceController(this, this, serviceScope) }
    /** 光标/剪贴板操作（纯移动，从本类拆出；同生命周期持有）。 */
    private val cursorOps = CursorOps(this)
    /** 剪贴板 store（服务级单实例）：系统剪贴板监听入历史 + 剪贴板候选 latestClip；Compose 根经 CompositionLocal 提供。 */
    val clipStore: ClipboardStore by lazy { ClipboardStore.create(this) }
    /** 系统剪贴板监听（onCreate 注册、onDestroy 注销；服务启动即监听，复制发生在输入法未开启也记录）。 */
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var testReceiver: BroadcastReceiver? = null
    private var updateTestReceiver: BroadcastReceiver? = null
    private var clipTestReceiver: BroadcastReceiver? = null
    /** 剪贴板同步授权弹窗队列（多个新设备依次询问）。 */
    private val authQueue = ArrayDeque<ClipSync.Device>()
    private var authDialog: AlertDialog? = null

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
        // 系统剪贴板监听：服务启动即注册（复制发生在输入法未开启也入历史 + 设剪贴板候选 latestClip）。
        registerClipboardListener()
        // 剪贴板同步：发现新设备 → 弹授权窗（允许后才同步）；再启动 mDNS 发现。
        ClipSync.onNewDevice = { enqueueAuth(it) }
        ClipSync.init(this)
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
        // 实验：debug 包监听「设置剪贴板文本」广播（adb 触发，模拟任意 App 复制，验证剪贴板监听→同步链路）。
        if (BuildConfig.DEBUG) {
            val clipReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                    val text = i?.getStringExtra("text") ?: return
                    Log.i("LatticeClipSync", "CLIP_TEST 设置剪贴板: $text")
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("clip-sync-test", text))
                }
            }
            clipTestReceiver = clipReceiver
            ContextCompat.registerReceiver(
                this, clipReceiver,
                IntentFilter("$packageName.CLIP_TEST"),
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
            // 服务级剪贴板 store 经 CompositionLocal 提供：九键候选/剪贴板面板直接读，无需逐层 prop 传。
            CompositionLocalProvider(LocalClipboardStore provides clipStore) {
                LatticeImeRoot(
                    host = this,
                    userStore = userStore,
                    onControllerReady = { controller = it },
                    onImeSwitch = { showImePicker() },
                    onHideKb = { requestHideSelf(0) },
                    voice = voice,
                )
            }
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
        clipListener?.let {
            runCatching { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).removePrimaryClipChangedListener(it) }
        }
        clipListener = null
        testReceiver?.let { runCatching { unregisterReceiver(it) } }
        testReceiver = null
        updateTestReceiver?.let { runCatching { unregisterReceiver(it) } }
        updateTestReceiver = null
        clipTestReceiver?.let { runCatching { unregisterReceiver(it) } }
        clipTestReceiver = null
        authDialog?.dismiss() // 服务销毁：关闭未作答的授权窗（未作答 = 未授权，不落盘）
        authDialog = null
        authQueue.clear()
        // 服务销毁后不再接收发现回调（否则会用失效的 IME 窗口 token 弹窗 → BadTokenException）。
        ClipSync.onNewDevice = null
        UpdateManager.stop() // 停止更新调度（job 在 serviceScope，先复位 started 再取消 scope）
        voice.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    // ---- 剪贴板监听（服务级）：文本→历史 + 剪贴板候选 latestClip；图片→历史 + 清候选（防误导） ----

    /** 注册系统剪贴板监听：任何 App 复制文本/图片自动入历史；文本同时设 latestClip（剪贴板候选源）。 */
    private fun registerClipboardListener() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val ctx = this // LatticeImeService（Context）：coerceToText 用
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            // 回调在 AOSP ClipboardManager 的 mHandler（=主线程）：primaryClip/coerceToText 是 binder IPC
            // + 可能 ContentResolver 查询，切 IO 防主线程阻塞/ANR（参考 expo-clipboard ANR 案例）；
            // 状态写回（history/latestClip 是 Compose 快照）再切 Main。
            serviceScope.launch(Dispatchers.IO) {
                val clip = cm.primaryClip?.takeIf { it.itemCount > 0 } ?: return@launch
                val item = clip.getItemAt(0)
                when {
                    clip.description.hasMimeType("image/*") -> {
                        // 图片：后台解码 + 缩放缩略图（~256px）+ PNG 落盘；失败忽略。
                        val id = "img_${System.currentTimeMillis()}"
                        val bmp = runCatching {
                            item.uri?.let { uri ->
                                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                            }
                        }.getOrNull() ?: return@launch
                        val scaled = scaleImage(bmp, 256)
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
                        val bytes = out.toByteArray()
                        scaled.recycle(); bmp.recycle()
                        withContext(Dispatchers.Main) {
                            clipStore.addImage(id, bytes)
                            clipStore.latestClip = null // 复制图片：最新内容非文本 → 清剪贴板候选（防误导）
                        }
                    }
                    clip.description.hasMimeType("text/*") -> {
                        val t = item.coerceToText(ctx)?.toString() ?: return@launch
                        withContext(Dispatchers.Main) {
                            clipStore.addText(t)
                            clipStore.latestClip = t // 最新复制文本（剪贴板候选源）
                            // 复制文本同时同步到已授权设备（fire-and-forget）；时间戳用于过滤分类触发的重复回调。
                            ClipSync.send(serviceScope, t, clip.description.timestamp)
                        }
                    }
                    // 其余（纯 Intent/非文本 uri）不入历史、不清候选。
                }
            }
        }
        cm.addPrimaryClipChangedListener(listener)
        clipListener = listener
    }

    // ---- 剪贴板同步授权弹窗（mDNS 发现新设备时询问；关闭弹窗 = 拒绝） ----

    /** 新设备入队：同一时间只显示一个授权窗，依次询问。 */
    private fun enqueueAuth(dev: ClipSync.Device) {
        authQueue.addLast(dev)
        showNextAuth()
    }

    /** 显示队首授权窗。TYPE_APPLICATION_ATTACHED_DIALOG + IME 窗口 token：应用子窗口，
     *  无需系统权限；键盘收起时 show() 成功但不可见（挂起），键盘弹出后随父窗口显示。 */
    private fun showNextAuth() {
        if (authDialog != null || authQueue.isEmpty()) return
        val dev = authQueue.removeFirst()
        val d = AlertDialog.Builder(this)
            .setTitle("同步剪贴板")
            .setMessage("允许把剪贴板同步到设备「${dev.name}」吗？\n可以在设置「剪贴板同步」修改")
            .setPositiveButton("允许") { _, _ -> answerAuth(dev, true) }
            .setNegativeButton("拒绝") { _, _ -> answerAuth(dev, false) }
            .create()
        d.setOnCancelListener { answerAuth(dev, false) } // 点外部/返回关闭 = 拒绝
        d.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
        d.window?.attributes?.token = window.window?.decorView?.windowToken
        authDialog = d
        runCatching { d.show() }
            .onSuccess { Log.i("LatticeDlg", "授权弹窗设备=${dev.name} 已显示（键盘隐藏时挂起）") }
            .onFailure {
                authDialog = null
                Log.w("LatticeDlg", "授权弹窗显示失败 设备=${dev.name}：${it.message}")
            }
    }

    /** 作答：允许/拒绝/关闭都记为已询问（不再重复弹），然后问下一个。 */
    private fun answerAuth(dev: ClipSync.Device, allow: Boolean) {
        ClipSync.setEnabled(dev.name, allow)
        val d = authDialog
        authDialog = null
        if (d?.isShowing == true) d.dismiss()
        Log.i("LatticeDlg", "设备=${dev.name} ${if (allow) "允许" else "拒绝"}")
        showNextAuth()
    }

    /** 等比缩到位图长边 ≤ maxPx（剪贴板图片缩略图；返回新位图，原图不回收）。 */
    private fun scaleImage(src: Bitmap, maxPx: Int): Bitmap {
        val w = src.width; val h = src.height
        if (w <= maxPx && h <= maxPx) return src
        val scale = maxPx.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(src, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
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
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        // 有选中内容 → 删选中（commitText("") 替换选区）；无 → 删光标前一字符。
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        ic.endBatchEdit()
    }

    /** 清空当前输入框全部文本（退格上划手势；实现见 CursorOps）。 */
    override fun clearInput() = cursorOps.clearInput()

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
    //   实现拆到 CursorOps（纯操作类，持 Service 引用）；此处仅逐行委托。

    override fun cursorSelectingChanged(selecting: Boolean) = cursorOps.selectingChanged(selecting)

    override fun cursorMove(dir: CursorDir, extend: Boolean) = cursorOps.move(dir, extend)

    override fun cursorHome() = cursorOps.home()

    override fun cursorEnd() = cursorOps.end()

    override fun cursorSelectAll() = cursorOps.selectAll()

    override fun cursorCopy(): String? = cursorOps.copy()

    override fun cursorPaste() = cursorOps.paste()

    override fun cursorPasteText(text: String) = cursorOps.pasteText(text)

    override fun pasteImage(id: String) = cursorOps.pasteImage(id)

    companion object {
        /** AI 重排上下文窗口 = model.json context_chars（64 字符）。 */
        const val RERANK_CONTEXT_CHARS = 64
    }
}
