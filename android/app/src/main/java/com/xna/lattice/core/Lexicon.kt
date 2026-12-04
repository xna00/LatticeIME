// Lexicon.kt — 「双拼码 → 词 + 词频」索引（移植自 web/src/lexicon.ts）。
//   TSV 每行 code\tsyls\tword\tweight；syls = "syl1 syl2"（词音节，候选过滤/读音用）。
//   与 app 旧 lexicon.bin 同源，此处以 web TSV 为唯一源。
//
// 函数式：Lexicon 是**不可变数据**，全部操作为纯函数。createLexicon 为工厂。

package com.xna.lattice.core

/** 词条（文本 + 权重）。 */
data class Word(val text: String, val weight: Long)

/** 不可变词库数据（按码聚合的词表 + 码→索引 + 词→音节表）。 */
data class Lexicon(
    val words: List<List<Word>>,
    val codeIndex: Map<String, Int>,
    val wordSyls: Map<String, String>,
)

/**
 * 解析扁平 TSV：每行 `code\tsyls\tword\tweight`（同码连续成组，与 lexicon.bin 顺序一致）。
 * - 按码聚合为词表 + codeIndex；
 * - syls 建「词 → 音节」表（同名多音词在不同码下值相同，取首个即可）；
 * - 坏行（缺字段/权重非数）跳过。
 */
fun createLexicon(text: String): Lexicon {
    val byCode = LinkedHashMap<String, MutableList<Word>>()
    val wordSyls = LinkedHashMap<String, String>()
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
        byCode.getOrPut(code) { mutableListOf() }.add(Word(word, weight))
        if (syls.isNotEmpty() && !wordSyls.containsKey(word)) wordSyls[word] = syls
    }
    val words = byCode.values.map { it.toList() }
    val codeIndex = LinkedHashMap<String, Int>()
    var i = 0
    for (code in byCode.keys) codeIndex[code] = i++
    return Lexicon(words, codeIndex, wordSyls)
}

fun codeCount(lex: Lexicon): Int = lex.words.size

fun wordCount(lex: Lexicon): Int = lex.words.sumOf { it.size }

/** 词 → "syl1 syl2 …"（Rime 拼音，按最高频读音）。无则 null。 */
fun wordSylsOf(lex: Lexicon, text: String): String? = lex.wordSyls[text]

fun wordsOf(lex: Lexicon, code: String): List<Word> {
    val i = lex.codeIndex[code] ?: return emptyList()
    return lex.words.getOrElse(i) { emptyList() }
}

/**
 * 合并词库：base 在前，extra 追加（同码词追加到该码组尾；新码追加新组；词→音节表补缺）。
 * 用户词库（学过的词组）并入静态词典后供解码查询。extra 空 → 返回 base（同一引用，免拷贝）。
 */
fun mergeLexicon(base: Lexicon, extra: Lexicon): Lexicon {
    if (extra.words.isEmpty()) return base
    val words = base.words.toMutableList()
    val codeIndex = LinkedHashMap(base.codeIndex)
    val wordSyls = LinkedHashMap(base.wordSyls)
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
    for ((w, s) in extra.wordSyls) if (w !in wordSyls) wordSyls[w] = s
    return Lexicon(words, codeIndex, wordSyls)
}
