// ImeSettings.kt — 输入法用户设置：prefs 读写 + 载入进程内可观察状态（ImeStatusBus）。
//   开关状态本体放 ImeStatusBus（app 与 IME 窗口同进程共享，改动即时重组）；本对象只管持久化。
package com.xna.lattice

import android.content.Context

object ImeSettings {
    const val PREFS_NAME = "lattice"
    private const val KEY_SHOW_IME_SWITCH = "showImeSwitch"

    private var loaded = false

    /** 幂等：首次调用把 prefs 值载入 ImeStatusBus（app / IME 服务各自 onCreate 调用一次）。 */
    fun load(context: Context) {
        if (loaded) return
        ImeStatusBus.showImeSwitch.value =
            prefs(context).getBoolean(KEY_SHOW_IME_SWITCH, false)
        loaded = true
    }

    /** 改开关：同步总线（即时生效）+ 落盘。 */
    fun setShowImeSwitch(context: Context, v: Boolean) {
        ImeStatusBus.showImeSwitch.value = v
        prefs(context).edit().putBoolean(KEY_SHOW_IME_SWITCH, v).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
