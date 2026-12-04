// PrefsUserStore.kt — 用户词频持久化（SharedPreferences；格式 "词=频,词=频"）。
//   与 IME 宿主生命周期无关，从 LatticeImeService 拆出（与 UserStore 接口同包）。
package com.xna.lattice.ui

import android.content.Context
import com.xna.lattice.ImeSettings
import com.xna.lattice.core.UserCounts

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

    override fun loadUserLexicon(): String = prefs.getString("userLexicon", "") ?: ""

    override fun saveUserLexicon(tsv: String) {
        prefs.edit().putString("userLexicon", tsv).apply()
    }
}
