// Lexicon.kt — 「双拼码 → 词 + 词频」索引（移植自 web/src/lexicon.ts）。
//   TSV 每行 code\tsyls\tword\tweight；syls = "syl1 syl2"（该行读音，候选过滤/读音用）。
//   与 app 旧 lexicon.bin 同源，此处以 web TSV 为唯一源（bin 由 web/tools/gen_lexicon_bin.ts 生成）。
//
// 函数式：Lexicon 是**不可变数据**，全部操作为纯函数。createLexicon / createMmapLexicon 为工厂。
//
// 存储分两层：
//   - LexStore：基表只读后端。静态大词库用 mmap 二进制（MmapLexStore，不进 Dalvik heap，按需解码）；
//     小 TSV（单测、用户词库）用 MemStore。
//   - extra：增量层（学习新词/用户词库合并）叠在基表之上，O(1) 追加，不复制全库。
//
// 读音一律以「行」为单位（Word.syls）：多音词同词不同码各有独立读音（如 长@35=chang / 长@85=zhang），
// 解码器按行严格匹配，不再维护全局「词 → 音节」表（wordSylsOf 已随数据修复移除）。

package com.xna.lattice.core

/** 词条（文本 + 权重 + 该行读音，空格分隔音节）。 */
data class Word(val text: String, val weight: Long, val syls: String = "")

/** 基表只读后端。wordsOf 返回不可变结果；空结果返回 emptyList()。 */
interface LexStore {
    fun codeCount(): Int
    fun wordCount(): Int
    fun wordsOf(code: String): List<Word>
    /** 遍历所有码及其词表（供 mergeLexicon 叠加用；顺序不保证）。 */
    fun forEachCode(action: (String, List<Word>) -> Unit)
}

/** 不可变词库（基表存储 + 增量层）。
 *  extra 是「增量层」：学习新词时 O(1) 追加，不复制全库。
 *  查询 wordsOf 先看增量层再回落基表。 */
class Lexicon internal constructor(
    internal val store: LexStore,
    internal val extra: Map<String, List<Word>> = emptyMap(),
)

/** 堆内基表（小 TSV：单测、用户词库；完整 436k 词库请用 createMmapLexicon）。 */
private class MemStore(
    private val byCode: Map<String, List<Word>>,
    private val totalWords: Int,
) : LexStore {
    override fun codeCount(): Int = byCode.size
    override fun wordCount(): Int = totalWords
    override fun wordsOf(code: String): List<Word> = byCode[code] ?: emptyList()
    override fun forEachCode(action: (String, List<Word>) -> Unit) {
        for ((code, words) in byCode) action(code, words)
    }
}

/**
 * 解析扁平 TSV：每行 `code\tsyls\tword\tweight`（同码连续成组，与 lexicon.bin 顺序一致）。
 * - 按码聚合为词表（保持 TSV 行序），每行 Word 带该行 syls（行级读音，解码按码严格匹配）；
 * - 坏行（缺字段/权重非数）跳过。
 */
fun createLexicon(text: String): Lexicon {
    val byCode = LinkedHashMap<String, MutableList<Word>>()
    var total = 0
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
        total++
    }
    val frozen = LinkedHashMap<String, List<Word>>(byCode.size)
    for ((code, list) in byCode) frozen[code] = list.toList()
    return Lexicon(MemStore(frozen, total))
}

fun codeCount(lex: Lexicon): Int = lex.store.codeCount()

fun wordCount(lex: Lexicon): Int = lex.store.wordCount()

/** 词码 → 词表（基表组 + 增量层追加词；增量层空时返回基表同一引用，零拷贝）。 */
fun wordsOf(lex: Lexicon, code: String): List<Word> {
    val base = lex.store.wordsOf(code)
    val ex = lex.extra[code] ?: return base
    return if (base.isEmpty()) ex else base + ex
}

/** 增量加词（学习新词）：只在增量层追加，O(1)，不复制全库。
 *  同码词追加到该码增量组尾；新码由基表缺省（wordsOf 回落）。 */
fun Lexicon.withWord(code: String, syls: String, word: String, weight: Long): Lexicon {
    val nw = Word(word, weight, syls)
    val ex = extra[code]
    val newExtra = if (ex == null) extra + (code to listOf(nw)) else extra + (code to (ex + nw))
    return Lexicon(store, newExtra)
}

/**
 * 合并词库：base 在前，extra 追加（同码词追加到该码组尾；新码追加新组）。
 * 用户词库（学过的词组）并入静态词典后供解码查询。extra 空 → 返回 base（同一引用）。
 * 叠加实现（O(extra 词数)）：不复制 base 基表（mmap 静态词库零拷贝），把 extra 全量放入增量层。
 */
fun mergeLexicon(base: Lexicon, extra: Lexicon): Lexicon {
    if (extra.store.codeCount() == 0 && extra.extra.isEmpty()) return base
    val extraByCode = LinkedHashMap<String, List<Word>>()
    extra.store.forEachCode { code, ws -> extraByCode[code] = ws }
    for ((code, ex) in extra.extra) {
        val prev = extraByCode[code]
        extraByCode[code] = if (prev == null) ex else prev + ex
    }
    val newExtra = LinkedHashMap(base.extra)
    for ((code, exWords) in extraByCode) {
        val prev = newExtra[code]
        newExtra[code] = if (prev == null) exWords else prev + exWords
    }
    return Lexicon(base.store, newExtra)
}
