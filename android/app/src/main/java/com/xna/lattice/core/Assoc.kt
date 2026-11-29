// Assoc.kt — 上屏后联想表（移植自 web/src/assoc.ts）。离线生成：上词 → 常见下一词。
//   TSV 每行 `上词\t下一词1\t…`。函数式：Assoc 是不可变 Map，解析/查询为纯函数。

package com.xna.lattice.core

/** 联想表（不可变：上词 → 下词列表）。 */
typealias Assoc = Map<String, List<String>>

/** 解析扁平 TSV：每行 `上词\t下一词1\t下一词2…`；跳过空行/注释/无下一词行；同名取首行。 */
fun createAssoc(text: String): Assoc {
    val m = LinkedHashMap<String, List<String>>()
    for (line in text.lineSequence()) {
        if (line.isEmpty() || line.startsWith("#")) continue
        val parts = line.split('\t')
        val key = parts.firstOrNull() ?: continue
        if (key.isEmpty()) continue
        val words = parts.drop(1).filter { it.isNotEmpty() }
        if (words.isNotEmpty() && !m.containsKey(key)) m[key] = words
    }
    return m
}

/** 查上词的联想词；无则空数组。 */
fun assocOf(a: Assoc, key: String): List<String> = a[key] ?: emptyList()

/** 上屏文本 → 联想键：只认纯汉字（空格/标点/字母/混合文本返回空串，不触发联想）。 */
fun assocKeyOf(text: String): String =
    if (text.isNotEmpty() && text.all { it in '\u4e00'..'\u9fff' }) text else ""
