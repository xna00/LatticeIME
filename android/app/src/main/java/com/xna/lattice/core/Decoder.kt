// Decoder.kt — 纯解码逻辑：状态(List<El>) → 候选（移植自 web/src/decoder.ts）。
//   词推导段 derive = 「最后一个 ConfirmChar 之后」的所有元素（ConfirmChar 封口）。
//   候选按「音节数 k = n, n-1, …, 1」逐级分组（用户规则）：第 k 组 = 词码 = derive 码前 k 个
//   音节槽拼接的词（槽 k 完整）——可确认（pickWord）；derive 尾槽不完整 → 第 n 组兜底上屏。
//   有已定槽（ConfirmSyl 定音节 / ConfirmDigit·SemiSyl 定声母）：候选按 slotsMatch 逐槽过滤。
//   候选统一带 syls（词读音数据）；可确认性由 Engine.pickWord 运行时判定。
//
// 读音以「行」为单位（Word.syls），不用全局 word→syls：多音词同词不同码有不同读音
//   （如 长@35=chang / 长@85=zhang）。lexicon.tsv 每行 syls 与 code 一致（fix_lexicon_syls.py 已修），
//   解码按行严格匹配：行读音与码段不符（数据脏行）直接跳过，不猜读音、不做通配。
//
// 函数式：Decoder 是不可变依赖容器（scheme/lexicon/user），candidates 为纯函数。

package com.xna.lattice.core

/** 候选。syls = 词逐音节读音（数据）。可确认性由 engine.pickWord 运行时判定。 */
data class Cand(
    val text: String,
    val weight: Long,
    val score: Double,
    val syls: List<String>,
)

/** 解码依赖（不可变）：scheme 拆码、lexicon 查词。userCounts 是可变数据，调用方显式传入。 */
data class Decoder(val lexicon: Lexicon, val scheme: Scheme)

fun createDecoder(lexicon: Lexicon, scheme: Scheme): Decoder = Decoder(lexicon, scheme)

/** 排序中间态（带行读音/词码，供严格匹配；score 只算分排序）。 */
private data class Scored(
    val text: String,
    val weight: Long,
    val score: Double,
    val code: String,
    val syls: String,
)

/**
 * 状态 → 候选。score = ln(1+词频) + USER_W·ln(1+用户词频)。
 * derive 码为空（状态全 ConfirmChar）→ 引擎负责自动上屏，这里返回空。
 */
fun candidates(state: List<El>, d: Decoder, userCounts: UserCounts, limit: Int = 200): List<Cand> {
    // 词推导段 derive = 「最后一个 ConfirmChar 之后」的元素
    var lastChar = -1
    for (i in state.indices.reversed()) {
        if (state[i] is El.ConfirmChar) { lastChar = i; break }
    }
    val derive = state.drop(lastChar + 1)
    // derive 段元素 = 音节槽（ConfirmSyl 定音节、ConfirmDigit/SemiSyl 定声母，见 slotsMatch）
    val restStr = derive.joinToString("") { it.code }
    if (restStr.isEmpty()) return emptyList()

    val sylCodes = splitCodes(d.scheme, restStr)
    // splitCodes 纯 2 位块 → 已消费长 = 2×块数；余下为不完整尾（如 "644" 的 "4"），"" 表示无
    val tail = restStr.drop(2 * sylCodes.size)
    val n = sylCodes.size + if (tail.isNotEmpty()) 1 else 0
    // 每组上限 = limit 均分（保证短音节组也有词，不被长组挤掉），总 ≤ limit
    val perGroup = maxOf(1, limit / n)

    val out = mutableListOf<Cand>()
    var k = n
    while (k >= 1 && out.size < limit) {
        // 尾槽不完整（rest 尾 1 位 digit）→ 第 n 组 = 词码 = rest+尾位补全（2n 位）、恰好 n 音节，
        // 带 syls 但尾槽半音节 pickWord 确认必失败 → 直接上屏兜底。
        val isPartial = k == n && tail.length == 1
        val pool: MutableList<Pair<Word, String>>
        if (isPartial) {
            pool = mutableListOf()
            for (v in 0..9) {
                val code = restStr + v
                for (w in wordsOf(d.lexicon, code)) pool.add(w to code)
            }
        } else if (k <= sylCodes.size) {
            // 槽 k 完整 → 词码 = 前 k 个音节槽拼接（精确）
            val code = sylCodes.take(k).joinToString("")
            pool = wordsOf(d.lexicon, code).map { it to code }.toMutableList()
        } else {
            pool = mutableListOf()
        }
        val cap = if (isPartial) minOf(perGroup, 30) else perGroup
        var cnt = 0
        // rank 不截断：先 slotsMatch 过滤再计数截断（pin 声母时排名靠前的异声母词不挤占额度）。
        for (c in rank(pool, userCounts)) {
            if (cnt >= cap || out.size >= limit) break
            // 行级读音（Word.syls）；空（词库异常行）→ 跳过。
            if (c.syls.isEmpty()) continue
            val seq = c.syls.split(" ")
            // 音节数须 = k（partial 时 k===n，恒为 k）——儿化等逐字不匹配 → 跳过
            if (seq.size != k) continue
            // 数据一致性兜底：行读音与码段不符（词典脏行）→ 跳过，不猜读音。
            if (!rowMatchesCode(d.scheme, seq, c.code)) continue
            if (!slotsMatch(seq, derive, k, d.scheme)) continue
            out.add(Cand(c.text, c.weight, c.score, seq))
            cnt++
        }
        k--
    }
    return out
}

private fun rank(words: List<Pair<Word, String>>, userCounts: UserCounts): List<Scored> {
    // 去重：同一词文本在多码下重复（多音字 两读音仅末位不同 → partial 池并集出现两次），
    // 保留权重最高的一条（连同该行的码与读音）。单码组本来无重复。
    val best = LinkedHashMap<String, Pair<Word, String>>()
    for ((w, code) in words) {
        val cur = best[w.text]
        if (cur == null || w.weight > cur.first.weight) best[w.text] = w to code
    }
    return best.values
        .map { (w, code) ->
            Scored(
                w.text, w.weight,
                Math.log(1.0 + w.weight) + USER_W * Math.log(1.0 + count(userCounts, w.text)),
                code, w.syls,
            )
        }
        .sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.weight })
}

/** 行读音逐音节码是否与行码段一致（数据修复后恒真；脏行跳过）。 */
private fun rowMatchesCode(scheme: Scheme, seq: List<String>, code: String): Boolean {
    if (code.length != 2 * seq.size) return false
    for (i in seq.indices) {
        val s = seq[i]
        if (s.isEmpty()) return false
        val codeOfSyl = scheme.sylToCode[s] ?: return false
        if (codeOfSyl != code.substring(2 * i, 2 * i + 2)) return false
    }
    return true
}

/**
 * derive 前 [upTo] 个音节槽对候选词音节序列的约束：
 *   ConfirmSyl → seq[i] === syl；ConfirmDigit/SemiSyl → 声母(seq[i]) === init；Syl/Digit → 无额外约束。
 * 不变式：derive 元素索引 = 音节槽索引，仅对 k ≤ sylCodes.size 的组成立（此时只查前 k 个 2 位完整元素）。
 * partial 组（tail=1）恰 1 个尾 Digit/ConfirmDigit 对应末槽；tail ≥ 2 时 k=n 组 pool 空。
 */
private fun slotsMatch(seq: List<String>, derive: List<El>, upTo: Int, scheme: Scheme): Boolean {
    for (i in 0 until upTo) {
        val e = derive.getOrNull(i) ?: return false
        val s = seq.getOrNull(i) ?: return false
        when (e) {
            is El.ConfirmSyl -> if (s != e.syl) return false
            is El.ConfirmDigit -> if (initialOf(scheme, s) != e.initial) return false
            is El.SemiSyl -> if (initialOf(scheme, s) != e.initial) return false
            else -> {}
        }
    }
    return true
}
