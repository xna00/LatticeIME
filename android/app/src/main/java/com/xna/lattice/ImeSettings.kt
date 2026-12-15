// ImeSettings.kt — 输入法用户设置：prefs 读写 + 载入进程内可观察状态（ImeStatusBus）。
//   开关状态本体放 ImeStatusBus（app 与 IME 窗口同进程共享，改动即时重组）；本对象只管持久化。
package com.xna.lattice

import android.content.Context
import com.xna.lattice.voice.VoiceProvider

object ImeSettings {
    const val PREFS_NAME = "lattice"
    /** nav 高度覆盖（dp）上限：防止超限值使 Compose Constraints 打包溢出（巨大 .height →
     *  "Can't represent a width of 0 and height of … in Constraints" 崩溃）。默认 31.4dp，
     *  100dp 远超任何实际 nav 留白，且远低于崩溃阈值（≈74.9k dp @3.5x）。 */
    const val MAX_NAV_H_DP = 100f
    private const val KEY_SHOW_IME_SWITCH = "showImeSwitch"
    private const val KEY_NAV_HEIGHT_DP = "navHeightDp"
    private const val KEY_KEY_VIBRATE = "keyVibrate"
    private const val KEY_KEY_SOUND = "keySound"
    private const val KEY_KEY_HINTS = "keyHints"
    private const val KEY_AI_RERANK = "aiRerank"
    private const val KEY_VOICE_AUTO_ENTER = "voiceAutoEnter"
    private const val KEY_VOICE_PROVIDER = "voiceProvider"
    private const val KEY_QUICK_ACTIONS = "quickActions"
    private const val KEY_QUICK_REPLIES = "quickReplies"
    private const val KEY_COMMON_PHRASES = "commonPhrases"

    /** 快捷回复默认短语（从未配置时）。 */
    private val DEFAULT_QUICK_REPLIES = listOf("好的", "谢谢", "收到")

    private var loaded = false

    /** 幂等：首次调用把 prefs 值载入 ImeStatusBus（app / IME 服务各自 onCreate 调用一次）。 */
    fun load(context: Context) {
        if (loaded) return
        ImeStatusBus.showImeSwitch.value =
            prefs(context).getBoolean(KEY_SHOW_IME_SWITCH, false)
        ImeStatusBus.navHeightDp.value =
            prefs(context).getFloat(KEY_NAV_HEIGHT_DP, 0f).coerceIn(0f, MAX_NAV_H_DP)
        ImeStatusBus.keyVibrate.value =
            prefs(context).getBoolean(KEY_KEY_VIBRATE, true)
        ImeStatusBus.keySound.value =
            prefs(context).getBoolean(KEY_KEY_SOUND, true)
        ImeStatusBus.keyHints.value =
            prefs(context).getBoolean(KEY_KEY_HINTS, false)
        ImeStatusBus.aiRerank.value =
            prefs(context).getBoolean(KEY_AI_RERANK, false)
        ImeStatusBus.voiceAutoEnter.value =
            prefs(context).getBoolean(KEY_VOICE_AUTO_ENTER, false)
        ImeStatusBus.voiceProvider.value =
            VoiceProvider.from(prefs(context).getString(KEY_VOICE_PROVIDER, null))
        ImeStatusBus.quickActionsEnabled.value =
            prefs(context).getBoolean(KEY_QUICK_ACTIONS, true)
        loaded = true
    }

    /** 改开关：同步总线（即时生效）+ 落盘。 */
    fun setShowImeSwitch(context: Context, v: Boolean) {
        ImeStatusBus.showImeSwitch.value = v
        prefs(context).edit().putBoolean(KEY_SHOW_IME_SWITCH, v).apply()
    }

    /** 改 nav 高度覆盖（dp）：同步总线（键盘即时重组）+ 落盘。0 = 跟随系统。
     *  上限截断（MAX_NAV_H_DP）防超限值崩溃。 */
    fun setNavHeightDp(context: Context, v: Float) {
        val clamped = v.coerceIn(0f, MAX_NAV_H_DP)
        ImeStatusBus.navHeightDp.value = clamped
        prefs(context).edit().putFloat(KEY_NAV_HEIGHT_DP, clamped).apply()
    }

    /** 改按键震动开关：同步总线（下次按键即生效）+ 落盘。 */
    fun setKeyVibrate(context: Context, v: Boolean) {
        ImeStatusBus.keyVibrate.value = v
        prefs(context).edit().putBoolean(KEY_KEY_VIBRATE, v).apply()
    }

    /** 改按键音开关：同步总线（下次按键即生效）+ 落盘。 */
    fun setKeySound(context: Context, v: Boolean) {
        ImeStatusBus.keySound.value = v
        prefs(context).edit().putBoolean(KEY_KEY_SOUND, v).apply()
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

    /** 改语音识别供应商：同步总线（下次录音生效）+ 落盘。 */
    fun setVoiceProvider(context: Context, p: VoiceProvider) {
        ImeStatusBus.voiceProvider.value = p
        prefs(context).edit().putString(KEY_VOICE_PROVIDER, p.id).apply()
    }

    /** 改快捷回复功能开关：同步总线（服务/面板即时生效）+ 落盘。 */
    fun setQuickActionsEnabled(context: Context, v: Boolean) {
        ImeStatusBus.quickActionsEnabled.value = v
        prefs(context).edit().putBoolean(KEY_QUICK_ACTIONS, v).apply()
    }

    /** 快捷回复功能是否启用（服务直读，不依赖 load：进程被无障碍绑定拉起时可能未 load）。 */
    fun isQuickActionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_QUICK_ACTIONS, true)

    /** 快捷回复短语（服务每会话直读，不依赖 load）。null=从未配置 → 默认；显式清空 → 空列表（不出快捷回复）。 */
    fun quickReplies(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_QUICK_REPLIES, null) ?: return DEFAULT_QUICK_REPLIES
        return normalizeReplies(raw)
    }

    /** 存快捷回复短语：接受原始多行文本（每行一条），归一化后落盘；空 = 清空。 */
    fun setQuickReplies(context: Context, raw: String) {
        prefs(context).edit().putString(KEY_QUICK_REPLIES, normalizeReplies(raw).joinToString("\n")).apply()
    }

    /** 常用语面板短语（面板打开直读）。未设置 → 空（面板显示提示）；显式清空 → 空。 */
    fun commonPhrases(context: Context): List<String> =
        prefs(context).getString(KEY_COMMON_PHRASES, null)?.let { normalizeReplies(it) } ?: emptyList()

    /** 存常用语面板短语：接受原始多行文本（每行一条），归一化后落盘；空 = 清空。 */
    fun setCommonPhrases(context: Context, raw: String) {
        prefs(context).edit().putString(KEY_COMMON_PHRASES, normalizeReplies(raw).joinToString("\n")).apply()
    }

    /** 多行文本 → 短语列表：按行拆、去首尾空白、滤空行。 */
    private fun normalizeReplies(raw: String): List<String> =
        raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
