// VoiceProvider.kt — 语音识别供应商（可扩展；持久化用 id，bus 持有枚举）。
package com.xna.lattice.voice

/** 语音识别供应商：id 落盘、label 显示。新增供应商在此加枚举项即可。 */
enum class VoiceProvider(val id: String, val label: String) {
    DOUBAO("doubao", "豆包"),
    YUANBAO("yuanbao", "元宝");

    companion object {
        /** 未知 id 回退豆包（默认）。 */
        fun from(id: String?): VoiceProvider = entries.firstOrNull { it.id == id } ?: DOUBAO
    }
}
