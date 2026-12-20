// Lexicon.kt — 「双拼码 → 词 + 词频」索引（移植自 web/src/lexicon.ts）。
//   TSV 每行 code\tsyls\tword\tweight；syls = "syl1 syl2"（该行读音，候选过滤/读音用）。
//   与 app 旧 lexicon.bin 同源，此处以 web TSV 为唯一源。
//
// 函数式：Lexicon 是**不可变数据**，全部操作为纯函数。createLexicon 为工厂。
//
// 读音一律以「行」为单位（Word.syls）：多音词同词不同码各有独立读音（如 长@35=chang /
// 长@85=zhang），解码器按行严格匹配，不再维护全局「词 → 音节」表（wordSylsOf 已随数据修复移除）。

package com.xna.lattice.core

/** 词条（文本 + 权重 + 该行读音，空格分隔音节）。 */
data class Word(val text: String, val weight: Long, val syls: String = "")

/** 不可变词库数据（按码聚合的词表 + 码→索引 + 增量层）。
 *  extra 是「增量层」：学习新词时 O(1) 追加，不复制全库（mergeLexicon 全量复制慢，见 withWord）。
 *  查询 wordsOf 先看增量层再回落基表。 */
data class Lexicon(
    val words: List<List<Word>>,
    val codeIndex: Map<String, Int>,
    val extra: Map<String, List<Word>> = emptyMap(),
)

/**
 * 解析扁平 TSV：每行 `code\tsyls\tword\tweight`（同码连续成组，与 lexicon.bin 顺序一致）。
 * - 按码聚合为词表 + codeIndex；每行 Word 带该行 syls（行级读音，解码按码严格匹配）；
 * - 坏行（缺字段/权重非数）跳过。
 */
fun createLexicon(text: String): Lexicon {
    val byCode = LinkedHashMap<String, MutableList<Word>>()
    for (line in text.lineSequence()) {
        if (line.isEmpty()) continue
        val t1 = line.indexOf('\t')
        if (t1 <= 0) continue
        val t2 = line.indexOf('\t', t1 + 1)
        if (t2 < 0) continue
        val t3 = line.indexOf('\t', t2 + 1)
        if (t3 < 0) continue
        val code = line.substring(0, t1)
        val syls = line.substring(t1 + 1, t2)
        val word = line.substring(t2 + 1, t3)
        val weight = line.substring(t3 + 1).toLongOrNull() ?: continue
        if (word.isEmpty()) continue
        byCode.getOrPut(code) { mutableListOf() }.add(Word(word, weight, syls))
    }
    val words = byCode.values.map { it.toList() }
    val codeIndex = LinkedHashMap<String, Int>()
    var i = 0
    for (code in byCode.keys) codeIndex[code] = i++
    return Lexicon(words, codeIndex)
}

fun codeCount(lex: Lexicon): Int = lex.words.size

fun wordCount(lex: Lexicon): Int = lex.words.sumOf { it.size }

/** 词码 → 词表（基表组 + 增量层追加词；增量层空时返回基表同一引用，零拷贝）。 */
fun wordsOf(lex: Lexicon, code: String): List<Word> {
    val base = lex.codeIndex[code]?.let { lex.words.getOrElse(it) { emptyList() } } ?: emptyList()
    val ex = lex.extra[code] ?: return base
    return base + ex
}

/** 增量加词（学习新词）：只在增量层追加，O(1)，不复制全库。
 *  同码词追加到该码增量组尾；新码由基表缺省（wordsOf 回落）。 */
fun Lexicon.withWord(code: String, syls: String, word: String, weight: Long): Lexicon {
    val nw = Word(word, weight, syls)
    val ex = extra[code]
    val newExtra = if (ex == null) extra + (code to listOf(nw)) else extra + (code to (ex + nw))
    return copy(extra = newExtra)
}

/**
 * 合并词库：base 在前，extra 追加（同码词追加到该码组尾；新码追加新组）。
 * 用户词库（学过的词组）并入静态词典后供解码查询。extra 空 → 返回 base（同一引用，免拷贝）。
 */
fun mergeLexicon(base: Lexicon, extra: Lexicon): Lexicon {
    if (extra.words.isEmpty()) return base
    val words = base.words.toMutableList()
    val codeIndex = LinkedHashMap(base.codeIndex)
    for ((code, idx) in extra.codeIndex) {
        val extraWords = extra.words[idx]
        val baseIdx = codeIndex[code]
        if (baseIdx != null) {
            words[baseIdx] = words[baseIdx] + extraWords
        } else {
            codeIndex[code] = words.size
            words.add(extraWords)
        }
    }
    return Lexicon(words, codeIndex, base.extra)
}
