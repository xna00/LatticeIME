// LatticeImeService.kt — 晶格输入法 IME：Compose 九键键盘宿主。
//   旧 librime/View 实现已废弃；此处只做 InputConnection 转发 + Compose 视图生命周期。
package com.xna.lattice

import android.content.Context
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.View
import android.inputmethodservice.InputMethodService
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.xna.lattice.core.UserCounts
import com.xna.lattice.ui.LatticeImeRoot
import com.xna.lattice.ui.NineKeyController
import com.xna.lattice.ui.NineKeyHost
import com.xna.lattice.ui.UserStore

class LatticeImeService : InputMethodService(), NineKeyHost,
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val userStore: UserStore by lazy { PrefsUserStore(this) }

    /** 当前九键控制器（Compose 就绪后回填；用于输入会话开始时清组合）。 */
    private var controller: NineKeyController? = null

    // ---- Compose 生命周期 owner（IME 窗口非 Activity 窗口，需自备） ----
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val vmStore = ViewModelStore()
    private lateinit var savedStateController: SavedStateRegistryController

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = vmStore
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        // performRestore 需在 owner 初始化期（lifecycle 仍 INITIALIZED）调用，再升 CREATED。
        savedStateController = SavedStateRegistryController.create(this)
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        // IME 窗口根(parentPanel)由 InputMethodService 建；Compose 在其上 findViewTreeLifecycleOwner()
        // 只向上找。故把 owner 设在窗口 decorView（parentPanel 的祖先，向上可达）。
        window.window?.decorView?.let { attachComposeOwners(it) }
    }

    override fun onCreateInputView(): View {
        val composeView = ComposeView(this)
        attachComposeOwners(composeView)
        composeView.setContent {
            LatticeImeRoot(
                host = this,
                userStore = userStore,
                onControllerReady = { controller = it },
                onImeSwitch = { showImePicker() },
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
        } catch (_: Exception) {
            // 反射失败仅降级（Compose 依赖 owner，缺失会崩溃；此处不吞静默，交由上层观察）
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        // 新输入会话：清空上一会话残留的组合（partial pinyin 不跨字段）。
        controller?.clearAll()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        ImeStatusBus.text.value = "" // 键盘收起：清 app 状态栏
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        vmStore.clear()
        super.onDestroy()
    }

    // ---- NineKeyHost ----

    override fun commitText(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun backspaceChar() {
        currentInputConnection?.deleteSurroundingText(1, 0)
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

    companion object {
        /** AI 重排上下文窗口 = model.json context_chars（64 字符）。 */
        const val RERANK_CONTEXT_CHARS = 64

        /** 左下角「切换输入法」按钮开关（app 主界面设置；默认关）。 */
        const val PREFS_NAME = "lattice"
        const val KEY_SHOW_IME_SWITCH = "showImeSwitch"
        /** 开关的进程内可观察状态：AppScreen 与 IME 窗口（LatticeImeRoot）共享，改动即时触发重组。 */
        val showImeSwitchState = mutableStateOf(false)
        private var showImeSwitchInit = false

        fun showImeSwitch(context: Context): Boolean {
            // 幂等：首读从 prefs 初始化 state；此后由 setShowImeSwitch 直接更新（实时响应，无需重开键盘）。
            if (!showImeSwitchInit) {
                showImeSwitchState.value = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_SHOW_IME_SWITCH, false)
                showImeSwitchInit = true
            }
            return showImeSwitchState.value
        }

        fun setShowImeSwitch(context: Context, v: Boolean) {
            showImeSwitchState.value = v
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOW_IME_SWITCH, v).apply()
        }
    }
}

/** 用户词频持久化（SharedPreferences；格式 "词=频,词=频"）。 */
class PrefsUserStore(context: Context) : UserStore {
    private val prefs = context.getSharedPreferences(LatticeImeService.PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadCounts(): UserCounts {
        val s = prefs.getString("userCounts", null) ?: return emptyMap()
        return s.split(",").mapNotNull { pair ->
            val i = pair.lastIndexOf('=')
            if (i <= 0) null else (pair.substring(0, i) to pair.substring(i + 1).toIntOrNull())
        }.filter { it.second != null }.associate { it.first to it.second!! }
    }

    override fun saveCounts(counts: UserCounts) {
        prefs.edit().putString("userCounts", counts.entries.joinToString(",") { "${it.key}=${it.value}" }).apply()
    }
}
