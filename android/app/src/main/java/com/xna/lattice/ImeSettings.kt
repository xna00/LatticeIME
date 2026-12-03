// ImeSettings.kt — 输入法用户设置：prefs 读写 + 载入进程内可观察状态（ImeStatusBus）。
//   开关状态本体放 ImeStatusBus（app 与 IME 窗口同进程共享，改动即时重组）；本对象只管持久化。
package com.xna.lattice

import android.content.Context

object ImeSettings {
    const val PREFS_NAME = "lattice"
    private const val KEY_SHOW_IME_SWITCH = "showImeSwitch"
    private const val KEY_NAV_HEIGHT_DP = "navHeightDp"
    private const val KEY_KEY_HINTS = "keyHints"
    private const val KEY_AI_RERANK = "aiRerank"
    private const val KEY_VOICE_AUTO_ENTER = "voiceAutoEnter"

    private var loaded = false

    /** 幂等：首次调用把 prefs 值载入 ImeStatusBus（app / IME 服务各自 onCreate 调用一次）。 */
    fun load(context: Context) {
        if (loaded) return
        ImeStatusBus.showImeSwitch.value =
            prefs(context).getBoolean(KEY_SHOW_IME_SWITCH, false)
        ImeStatusBus.navHeightDp.value =
            prefs(context).getFloat(KEY_NAV_HEIGHT_DP, 0f)
        ImeStatusBus.keyHints.value =
            prefs(context).getBoolean(KEY_KEY_HINTS, false)
        ImeStatusBus.aiRerank.value =
            prefs(context).getBoolean(KEY_AI_RERANK, false)
        ImeStatusBus.voiceAutoEnter.value =
            prefs(context).getBoolean(KEY_VOICE_AUTO_ENTER, false)
        loaded = true
    }

    /** 改开关：同步总线（即时生效）+ 落盘。 */
    fun setShowImeSwitch(context: Context, v: Boolean) {
        ImeStatusBus.showImeSwitch.value = v
        prefs(context).edit().putBoolean(KEY_SHOW_IME_SWITCH, v).apply()
    }

    /** 改 nav 高度覆盖（dp）：同步总线（键盘即时重组）+ 落盘。0 = 跟随系统。 */
    fun setNavHeightDp(context: Context, v: Float) {
        ImeStatusBus.navHeightDp.value = v
        prefs(context).edit().putFloat(KEY_NAV_HEIGHT_DP, v).apply()
    }

    /** 改声韵提示开关：同步总线（键盘即时重组）+ 落盘。 */
    fun setKeyHints(context: Context, v: Boolean) {
        ImeStatusBus.keyHints.value = v
        prefs(context).edit().putBoolean(KEY_KEY_HINTS, v).apply()
    }

    /** 改 AI 重排开关：同步总线（键盘即时重组）+ 落盘。 */
    fun setAiRerank(context: Context, v: Boolean) {
        ImeStatusBus.aiRerank.value = v
        prefs(context).edit().putBoolean(KEY_AI_RERANK, v).apply()
    }

    /** 改语音上屏后自动回车开关：同步总线（语音面板即时生效）+ 落盘。 */
    fun setVoiceAutoEnter(context: Context, v: Boolean) {
        ImeStatusBus.voiceAutoEnter.value = v
        prefs(context).edit().putBoolean(KEY_VOICE_AUTO_ENTER, v).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
