// Scheme.kt — 米旮旯3 方案表：音节 ↔ 数字码（移植自 web/src/scheme.ts）。
//   syllables.json 只存三个原始量：initials（声母→数字）、finals（韵母→数字）、
//   syllables（有效音节数组）。其余（sylToCode/codeToSyl/keyHints/digitInitials）在
//   createScheme 一次性推导——改键位只改原始量，派生结构不会漂移。
//
// 函数式：Scheme 是**不可变数据**（构造后只读），全部操作为纯函数。不可变：data class + Map。

package com.xna.lattice.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** syllables.json 的原始形状（只取用到的字段；值可能 null，按需索引）。 */
@Serializable
data class SyllablesJson(
    /** 声母 → 数字键（键序 = 拆分顺序：长→短、同长字母序；零声母 = ""；值 null 跳过）。 */
    val initials: Map<String, String?> = emptyMap(),
    /** 韵母 → 数字键（ü 拼作 ue/v）；值 null 跳过。 */
    val finals: Map<String, String?> = emptyMap(),
    /** 有效音节（按 migala3_keys.ini 顺序；推导保序 → codeToSyl 组序稳定）。 */
    val syllables: List<String> = emptyList(),
)

/** 不可变方案数据（构造后只读；字段公开仅供纯函数读取）。 */
data class Scheme(
    val initials: Map<String, String?>,
    val sylToCode: Map<String, String>,
    val codeToSyl: Map<String, List<String>>,
    val keyHints: Map<String, String>,
    /** 每个数字键 → 该键的声母（initials 翻转，含 "" 零声母；键序即 initials 键序）。 */
    val digitInitials: Map<String, List<String>>,
)

/** 解析 syllables.json 文本 → Scheme（JSON 解析 + 推导）。 */
private val schemeJson = Json { ignoreUnknownKeys = true }

fun parseScheme(text: String): Scheme =
    createScheme(schemeJson.decodeFromString<SyllablesJson>(text))

/** 从 SyllablesJson 推导不可变 Scheme。 */
fun createScheme(raw: SyllablesJson): Scheme {
    // 守卫（web isSyllablesJson）：initials/finals 的值必须全部是数字串（null 拒绝）。
    if (raw.initials.values.any { it == null } || raw.finals.values.any { it == null }) {
        throw IllegalArgumentException("bad syllables json")
    }
    // ① sylToCode/codeToSyl：每音节按 声母+韵母 拼码
    val sylToCode = LinkedHashMap<String, String>()
    val codeToSyl = LinkedHashMap<String, MutableList<String>>()
    for (s in raw.syllables) {
        val (ini, fin) = splitSyl(s, raw.initials)
        val ci = raw.initials[ini] ?: error("bad syllable: $s")
        val cf = raw.finals[fin] ?: error("bad syllable: $s")
        val code = ci + cf
        sylToCode[s] = code
        codeToSyl.getOrPut(code) { mutableListOf() }.add(s)
    }
    // ② digitInitials：数字键 → 声母（initials 翻转，含 "" 零声母；键序长→短）
    val digitInitials = LinkedHashMap<String, MutableList<String>>()
    for ((ini, d) in raw.initials) {
        if (d == null) continue
        digitInitials.getOrPut(d) { mutableListOf() }.add(ini)
    }
    // ③ keyHints（每键 "声母行|韵母行"，键序）——键位小字显示
    val keyHints = LinkedHashMap<String, String>()
    for (d in 0..9) {
        val ds = d.toString()
        val inis = raw.initials.filterValues { it == ds }.keys.map { if (it == "") "零" else it }
        val fins = raw.finals.filterValues { it == ds }.keys
        keyHints[ds] = inis.joinToString(" ") + "|" + fins.joinToString(" ")
    }
    return Scheme(raw.initials, sylToCode, codeToSyl, keyHints, digitInitials)
}

/** 拆音节 → (声母, 韵母)：按 initials 键序（长→短）取第一个前缀匹配；末位 "" 兜底零声母。 */
private fun splitSyl(s: String, initials: Map<String, String?>): Pair<String, String> {
    for ((ini, _) in initials) {
        if (s.startsWith(ini)) return ini to s.substring(ini.length)
    }
    return "" to s // 理论不可达（"" 键恒匹配），防御性兜底
}

/** 某码的完整音节（前 [limit] 条）。 */
fun syllablesOf(s: Scheme, code: String, limit: Int): List<String> =
    s.codeToSyl[code]?.take(limit) ?: emptyList()

/** 单个数字键（不完整声母位）→ 该键的声母（如 "6" → m/n；"8" → sh/zh/t；"2" → b/c/"" 零声母）。 */
fun initialsOf(s: Scheme, d: String): List<String> = s.digitInitials[d] ?: emptyList()

/** 音节的声母（zh/ch/sh 为 2 字母；零声母返回 ""）。 */
fun initialOf(s: Scheme, syl: String): String = splitSyl(syl, s.initials).first

/** 键位声母/韵母提示："声母行|韵母行"；无数据返回 null。 */
fun keyHint(s: Scheme, d: String): String? = s.keyHints[d]

/** 一串音节 → 码；任一首节未知返回 null。 */
fun codeOf(s: Scheme, syllables: List<String>): String? {
    val sb = StringBuilder()
    for (syl in syllables) {
        val c = s.sylToCode[syl] ?: return null
        sb.append(c)
    }
    return sb.toString()
}

/** 码 → 音节码段序列（每段 2 位；2 位优先）。按 2 位块切、遇无效块停（如 "6447" → ["64","47"]）。 */
fun splitCodes(s: Scheme, code: String): List<String> {
    val out = mutableListOf<String>()
    var i = 0
    while (i + 2 <= code.length) {
        val c = code.substring(i, i + 2)
        if (!s.codeToSyl.containsKey(c)) break // 判码有效（不取音节，不分配）
        out.add(c)
        i += 2
    }
    return out
}

/**
 * 部分音节反查（米旮旯3 每音节 = 2 位码）→ 音节部件数组：
 * - 完整块部分（偶数位）→ 每 2 位块取首音节；奇数长度再追加末位不完整声母
 *   "6447" → ["mi","hao"]；"644" → ["mi","g"]（零声母 "" 恒在声母列表末位，首个不可能是它）
 * 返回 null 表示无部件（如尾位无声母）。
 */
fun partialDisplay(s: Scheme, code: String): List<String>? {
    val head = if (code.length % 2 == 0) code else code.dropLast(1)
    val parts = mutableListOf<String>()
    var i = 0
    while (i + 2 <= head.length) {
        val b = head.substring(i, i + 2)
        parts.add(syllablesOf(s, b, 1).firstOrNull() ?: b)
        i += 2
    }
    if (code.length % 2 == 1) {
        val ini = initialsOf(s, code.last().toString()).firstOrNull() ?: return null
        return parts + ini
    }
    return parts
}
