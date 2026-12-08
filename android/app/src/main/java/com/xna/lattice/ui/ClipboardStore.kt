// ClipboardStore.kt — 剪贴板历史（Service 级，任何 App 复制经系统剪贴板监听入历史）。
//   条目 = 文本 / 图片（缩略图落盘）；文本 prefs JSON、图片文件 filesDir/clipboard_imgs/<id>.png。
//   存储读写经构造注入（load/save/imgDir），逻辑可纯 JVM 单测。
package com.xna.lattice.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.xna.lattice.ImeSettings
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 剪贴板 store 组合局部：LatticeImeService 在 Compose 根提供（服务级单实例）；默认 null = 不启用（测试可不包 provider）。 */
val LocalClipboardStore = staticCompositionLocalOf<ClipboardStore?> { null }

/** 剪贴板历史条目：文本 / 图片（id=落盘文件名，缩略图）。 */
sealed class ClipItem {
    /** Lazy 列表稳定 key（Bundle 兼容 String；Text 按内容、Image 按 id，类型前缀防 Text/Image 冲突）。 */
    abstract val key: String

    data class Text(val text: String) : ClipItem() {
        override val key: String get() = "t:$text"
    }

    data class Image(val id: String) : ClipItem() {
        override val key: String get() = "i:$id"
    }
}

/** 剪贴板历史 store：history 为 Compose 状态（面板直接观察）。文本+图片都收；上限文本 TEXT_MAX、图片 IMG_MAX。 */
class ClipboardStore(
    private val load: () -> List<ClipItem>,
    private val save: (List<ClipItem>) -> Unit,
    private val imgDir: File,
) {
    var history by mutableStateOf(load())
        private set

    /** 最新复制文本（剪贴板候选源）：系统剪贴板变化时设置；输入法激活时读取显示；
     *  用过（粘贴）/收起/开始输入时重置为 null。Compose 状态，读它即响应。 */
    var latestClip by mutableStateOf<String?>(null)

    /** 新文本条目：trim 后空白丢弃，去重置顶；文本超 TEXT_MAX 淘汰最旧文本。 */
    fun addText(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        var items = listOf(ClipItem.Text(t)) + history.filterNot { it == ClipItem.Text(t) }
        // 文本超限 → 从尾部删最旧文本（保全局时间序）。
        while (items.count { it is ClipItem.Text } > TEXT_MAX) {
            val last = items.indexOfLast { it is ClipItem.Text }
            items = items.take(last) + items.drop(last + 1)
        }
        history = items.take(TEXT_MAX + IMG_MAX)
        save(history)
    }

    /** 新图片条目：bytes 写入 <id>.png（已缩放缩略图），去重（同 id）；图片超 IMG_MAX 淘汰最旧图片。 */
    fun addImage(id: String, bytes: ByteArray) {
        imgDir.mkdirs()
        File(imgDir, "$id.png").writeBytes(bytes)
        var items = listOf(ClipItem.Image(id)) + history.filterNot { it == ClipItem.Image(id) }
        // 图片超限 → 从尾部删最旧图片（连 png 文件一起删，否则被淘汰图片残留磁盘越积越多）。
        while (items.count { it is ClipItem.Image } > IMG_MAX) {
            val last = items.indexOfLast { it is ClipItem.Image }
            (items[last] as? ClipItem.Image)?.let { File(imgDir, "${it.id}.png").delete() }
            items = items.take(last) + items.drop(last + 1)
        }
        history = items.take(TEXT_MAX + IMG_MAX)
        save(history)
    }

    fun remove(item: ClipItem) {
        if (item is ClipItem.Image) File(imgDir, "${item.id}.png").delete()
        history = history.filterNot { it == item }
        save(history)
    }

    fun clear() {
        imgDir.listFiles()?.forEach { it.delete() }
        history = emptyList()
        save(history)
    }

    /** 图片条目落盘文件（不存在返回空文件）。 */
    fun imageFile(id: String): File = File(imgDir, "$id.png")

    companion object {
        /** 文本历史上限。 */
        const val TEXT_MAX = 50
        /** 图片历史上限（缩略图占磁盘）。 */
        const val IMG_MAX = 10

        private const val KEY = "clipboard_history"

        /** Android 实例：文本 prefs JSON + 图片 filesDir/clipboard_imgs/。 */
        fun create(context: Context): ClipboardStore {
            val prefs = context.getSharedPreferences(ImeSettings.PREFS_NAME, Context.MODE_PRIVATE)
            val dir = File(context.filesDir, "clipboard_imgs")
            return ClipboardStore(
                load = { decode(prefs.getString(KEY, "[]") ?: "[]") },
                save = { list -> prefs.edit().putString(KEY, encode(list)).apply() },
                imgDir = dir,
            )
        }
    }
}

@Serializable
private data class ClipDto(val type: String, val text: String = "", val id: String = "")

private fun encode(items: List<ClipItem>): String = Json.encodeToString(
    items.map { when (it) {
        is ClipItem.Text -> ClipDto("text", text = it.text)
        is ClipItem.Image -> ClipDto("image", id = it.id)
    } },
)

private fun decode(s: String): List<ClipItem> = runCatching {
    Json.decodeFromString<List<ClipDto>>(s).map { dto ->
        when (dto.type) {
            "text" -> ClipItem.Text(dto.text)
            "image" -> ClipItem.Image(dto.id)
            else -> null
        }
    }.filterNotNull()
}.getOrElse { emptyList() }
