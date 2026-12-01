// Symbols.kt — 符号面板数据：运行时从 data/symbols.rules.json 生成（Unicode 范围 + 类别过滤 + 成对/精选）。
//   规则文件为双端共享真源（android assets 打包；web 侧同规则运行时生成）。生成一次缓存（remember）。

package com.xna.lattice.ui

import android.content.Context
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 符号项：text 上屏内容；cursorBack>0 = 成对键（插入后光标回退，如「《》」cb=1）。 */
data class SymItem(val text: String, val cursorBack: Int = 0)

/** 符号分类：左列 tab + 右列 cols 列网格。 */
data class SymbolCat(val label: String, val cols: Int, val items: List<SymItem>)

/**
 * 构建符号分类：遍历规则声明的 Unicode 范围，按 General_Category 属性过滤（字母/数字/空白天然排除），
 * 再应用 exclude/include/成对/优先级。hasGlyph 注入（android 用 Paint.hasGlyph 滤字体缺字；测试用恒真）。
 */
fun buildSymbolCats(rulesJson: String, hasGlyph: (String) -> Boolean): List<SymbolCat> {
    val root = Json.parseToJsonElement(rulesJson).jsonObject
    return root.getValue("categories").jsonArray.map { c ->
        val o = c.jsonObject
        val label = o.getValue("label").jsonPrimitive.content
        val cols = o.getValue("cols").jsonPrimitive.int
        val ranges = o["ranges"]?.jsonArray?.map { r ->
            val ro = r.jsonObject
            intOf(ro.getValue("from").jsonPrimitive.content) to intOf(ro.getValue("to").jsonPrimitive.content)
        } ?: emptyList()
        val props = o["props"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val exclude = o["exclude"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val include = o["include"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val pairs = o["pairs"]?.jsonArray?.map { p ->
            val a = p.jsonArray
            a[0].jsonPrimitive.content to a[1].jsonPrimitive.content
        } ?: emptyList()
        val priority = o["priority"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        // 颜文字：纯文本手写，整条上屏（cursorBack=0），不走范围/属性过滤。
        val kaomoji = o["kaomoji"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()

        val set = LinkedHashSet<String>()
        // 范围 + 类别过滤
        for ((from, to) in ranges) {
            for (cp in from..to) {
                if (props.isNotEmpty() && props.none { PROP_TYPES[it] == Character.getType(cp) }) continue
                val ch = String(Character.toChars(cp))
                if (hasGlyph(ch)) set.add(ch)
            }
        }
        include.forEach { if (hasGlyph(it)) set.add(it) }
        exclude.forEach { set.remove(it) }

        val pairLeft = pairs.map { it.first }.toSet()
        val pairRight = pairs.map { it.second }.toSet()
        val rest = set.filter { it !in pairLeft && it !in pairRight }.sortedBy { it.codePointAt(0) }

        val items = ArrayList<SymItem>()
        val push = { ch: String -> if (items.none { it.text == ch }) items.add(SymItem(ch)) }
        // 精选前插（跳过成对 right 防单括号残留）
        for (ch in priority) {
            if (ch in pairRight) continue
            if (hasGlyph(ch)) push(ch)
        }
        rest.forEach(push)
        // 成对：单字符替换为 {t:l+r, cb:r.length}
        for ((l, r) in pairs) {
            val pair = SymItem(l + r, cursorBack = r.length)
            val idx = items.indexOfFirst { it.text == l }
            if (idx >= 0) items[idx] = pair else items.add(pair)
        }
        // 颜文字追加（不参与 priority/成对；手写清单不做字形过滤——组合串含生僻字符，过滤会误杀整条）。
        kaomoji.forEach { items.add(SymItem(it)) }
        SymbolCat(label, cols, items)
    }
}

/** Unicode General_Category 短名 → java.lang.Character 类型常量。 */
private val PROP_TYPES = mapOf(
    "Po" to Character.OTHER_PUNCTUATION.toInt(),
    "Pd" to Character.DASH_PUNCTUATION.toInt(),
    "Pc" to Character.CONNECTOR_PUNCTUATION.toInt(),
    "Ps" to Character.START_PUNCTUATION.toInt(),
    "Pe" to Character.END_PUNCTUATION.toInt(),
    "Pi" to Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
    "Pf" to Character.FINAL_QUOTE_PUNCTUATION.toInt(),
    "Sm" to Character.MATH_SYMBOL.toInt(),
    "Sk" to Character.MODIFIER_SYMBOL.toInt(),
    "Sc" to Character.CURRENCY_SYMBOL.toInt(),
    "So" to Character.OTHER_SYMBOL.toInt(),
)

/** "0x3000"/"123" → Int。 */
private fun intOf(s: String): Int = if (s.startsWith("0x")) java.lang.Long.decode(s).toInt() else s.toInt()

/** 运行时读取规则并生成分类（Compose 内一次缓存）。 */
@Composable
fun rememberSymbolCats(): List<SymbolCat> {
    val context = LocalContext.current
    return remember { loadSymbolCats(context) }
}

fun loadSymbolCats(context: Context): List<SymbolCat> {
    val json = context.assets.open("symbols.rules.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    // 默认 Typeface 的字形表（与键/候选字体一致）；hasGlyph 对成对串逐字检查。
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    return buildSymbolCats(json) { paint.hasGlyph(it) }
}

// ---- emoji 面板：范围表生成（无字形过滤——彩色 emoji 在 NotoColorEmoji，Compose Text 渲染自动 fallback） ----

/**
 * 构建 emoji 分类：遍历范围表 + 顶层排除表（肤色/ZWJ/变体/区域指示）+ 常用 priority 前插。
 * 不做字形过滤：hasGlyph 用默认字体对彩色 emoji 恒 false，过滤会全空；系统渲染时 fallback 到 emoji 字体。
 */
fun buildEmojiCats(rulesJson: String): List<SymbolCat> {
    val root = Json.parseToJsonElement(rulesJson).jsonObject
    val exclude = (root["exclude"]?.jsonArray?.map { intOf(it.jsonPrimitive.content) } ?: emptyList()).toSet()
    return root.getValue("categories").jsonArray.map { c ->
        val o = c.jsonObject
        val label = o.getValue("label").jsonPrimitive.content
        val ranges = o["ranges"]?.jsonArray?.map { r ->
            val ro = r.jsonObject
            intOf(ro.getValue("from").jsonPrimitive.content) to intOf(ro.getValue("to").jsonPrimitive.content)
        } ?: emptyList()
        val priority = o["priority"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()

        val items = ArrayList<SymItem>()
        val seen = HashSet<String>()
        priority.forEach { if (seen.add(it)) items.add(SymItem(it)) }
        for ((from, to) in ranges) {
            for (cp in from..to) {
                if (cp in exclude) continue
                val ch = String(Character.toChars(cp))
                if (seen.add(ch)) items.add(SymItem(ch))
            }
        }
        SymbolCat(label, 8, items)
    }
}

/** 运行时读取 emoji 规则并生成分类（Compose 内一次缓存）。 */
@Composable
fun rememberEmojiCats(): List<SymbolCat> {
    val context = LocalContext.current
    return remember { loadEmojiCats(context) }
}

fun loadEmojiCats(context: Context): List<SymbolCat> {
    val json = context.assets.open("emoji.rules.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    return buildEmojiCats(json)
}
