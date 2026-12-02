// ClipboardStore.kt — 剪贴板历史（Service 级，任何 App 复制经系统剪贴板监听入历史）。
//   去重置顶、空白过滤、上限淘汰；SharedPreferences JSON 持久化（同 emoji_recent）。
//   存储读写经构造注入（load/save lambda），逻辑可纯 JVM 单测。
package com.xna.lattice.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xna.lattice.ImeSettings
import kotlinx.serialization.json.Json

/** 剪贴板历史 store：history 为 Compose 状态（面板直接观察）。 */
class ClipboardStore(
    private val load: () -> List<String>,
    private val save: (List<String>) -> Unit,
) {
    var history by mutableStateOf(load())
        private set

    /** 新条目（系统剪贴板变化 / IME 内复制）：trim 后空白丢弃，去重置顶，超限淘汰最旧。 */
    fun add(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        history = (listOf(t) + history.filter { it != t }).take(MAX_HISTORY)
        save(history)
    }

    fun remove(text: String) {
        history = history.filter { it != text }
        save(history)
    }

    fun clear() {
        history = emptyList()
        save(history)
    }

    companion object {
        /** 历史上限。 */
        const val MAX_HISTORY = 50
        private const val KEY = "clipboard_history"

        /** Android 实例：SharedPreferences JSON 持久化（与 PrefsUserStore 同 prefs 文件）。 */
        fun create(context: Context): ClipboardStore {
            val prefs = context.getSharedPreferences(ImeSettings.PREFS_NAME, Context.MODE_PRIVATE)
            return ClipboardStore(
                load = {
                    runCatching {
                        Json.decodeFromString<List<String>>(prefs.getString(KEY, "[]") ?: "[]")
                    }.getOrElse { emptyList() }
                },
                save = { list ->
                    prefs.edit().putString(KEY, Json.encodeToString(list)).apply()
                },
            )
        }
    }
}
