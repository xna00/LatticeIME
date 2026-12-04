// Helpers.kt — 状态/候选展示纯函数（移植自 web/src/ui/helpers.ts；AI 重排经 rerankedOrder 参与展示）。
package com.xna.lattice.ui

import com.xna.lattice.core.Cand
import com.xna.lattice.core.El
import com.xna.lattice.core.Engine
import com.xna.lattice.core.Lexicon
import com.xna.lattice.core.RerankerStatus
import com.xna.lattice.core.Scheme
import com.xna.lattice.core.bufferText
import com.xna.lattice.core.codeCount
import com.xna.lattice.core.codeOf
import com.xna.lattice.core.engineCurrentChunk
import com.xna.lattice.core.engineCurrentInit
import com.xna.lattice.core.enginePicks
import com.xna.lattice.core.engineRest
import com.xna.lattice.core.initialOf
import com.xna.lattice.core.partialDisplay
import com.xna.lattice.core.splitCodes
import com.xna.lattice.core.wordCount

/** 候选集 key：变 → 允许对新候选集重排（清 rerankedOrder）。editor = 已上屏上文（IME 用 getTextBeforeCursor）。 */
fun candKey(es: Engine, editor: String = ""): String =
    bufferText(es) + "\u0000" + editor + "\u0000" + es.cands.joinToString(",") { it.text }

/** 实际渲染顺序的候选：重排生效时按 rerankedOrder，否则原序。候选行/状态栏共用，保证一致。 */
fun displayCands(es: Engine, rerankedOrder: List<Int>?): List<Cand> {
    val cands = es.cands
    if (rerankedOrder == null) return cands
    return rerankedOrder.mapNotNull { cands.getOrNull(it) }
}

/** 当前组合的总音节槽位数 n（= derive 完整 2 位块数 + 尾块；decoder.candidates 同款算法）。 */
fun slotCount(es: Engine, scheme: Scheme): Int {
    val els = es.elts
    var lastChar = -1
    for (i in els.indices.reversed()) {
        if (els[i] is El.ConfirmChar) { lastChar = i; break }
    }
    val derive = els.drop(lastChar + 1).joinToString("") { it.code }
    val blocks = splitCodes(scheme, derive)
    return blocks.size + (if (derive.length > 2 * blocks.size) 1 else 0)
}

/** 状态数组元素 → 紧凑显示（状态栏调试用；对齐 web fmtEl）。 */
fun fmtEl(e: El): String {
    fun initLabel(init: String): String = if (init == "") "零" else init
    return when (e) {
        is El.Digit -> "d${e.code}"
        is El.ConfirmDigit -> "D${e.code}:${initLabel(e.initial)}"
        is El.Syl -> "s${e.code}"
        is El.SemiSyl -> "Y${e.code}:${initLabel(e.initial)}"
        is El.ConfirmSyl -> "S${e.code}:${e.syl}"
        is El.ConfirmChar -> "C${e.code}:${e.syl}:${e.hanzi}"
    }
}

/** rest 默认读音：与首候选词音节一致（候选词以已选音节为前缀且码匹配时），
 *  否则回退 partialDisplay 第一个组合。保证顶栏读音 = 显示首位候选词（6447 → ni'hao，非 mi'gao）；
 *  候选词为输入前缀（覆盖部分码块）时 = 候选读音 + 尾码默认读音（64555564 → ni'kan'kan'mi，非 mi'kan'kan'mi）；
 *  重排生效时按 rerankedOrder 的显示首位取读音，避免顶栏与首位不一致。 */
fun restDisplay(es: Engine, scheme: Scheme, rerankedOrder: List<Int>? = null): String {
    val rest = engineRest(es)
    if (rest.isEmpty()) return ""
    // 裸尾数字已确认声母（confirmDigit）：直接显示该声母（如 6→n）
    val init = engineCurrentInit(es)
    if (engineCurrentChunk(es) == null && init != null) return init
    val first = es.cands.getOrNull(rerankedOrder?.get(0) ?: 0)
    if (first != null) {
        val parts = first.syls
        val picked = enginePicks(es)
        var sub: List<String>? = null
        if (picked.any { it.hanzi != null }) {
            sub = parts
        } else {
            var match = picked.size < parts.size
            var i = 0
            while (match && i < picked.size) {
                if (picked[i].syl != parts[i]) match = false
                i++
            }
            sub = if (match) parts.drop(picked.size) else null
        }
        if (sub != null) {
            val subCode = codeOf(scheme, sub)
            if (subCode == rest) return sub.joinToString(" ")
            if (subCode != null && subCode.startsWith(rest)) {
                val last = sub.last()
                return (sub.dropLast(1) + initialOf(scheme, last)).joinToString(" ")
            }
            // 候选词为输入严格前缀（覆盖部分码块）：候选读音 + 剩余尾码默认读音。
            if (subCode != null && subCode.isNotEmpty() && rest.startsWith(subCode)) {
                val tail = rest.removePrefix(subCode)
                return (sub + partialDisplay(scheme, tail).orEmpty()).joinToString(" ")
            }
        }
    }
    return partialDisplay(scheme, rest)?.joinToString(" ") ?: rest
}

/** 拼音串（无分隔符）：已确认音节（汉字优先）+ 未确认 rest 的读音。 */
fun pinyinRaw(es: Engine, scheme: Scheme, rerankedOrder: List<Int>? = null): String {
    val parts = mutableListOf<String>()
    for (p in enginePicks(es)) parts.add(p.hanzi ?: p.syl)
    val rest = engineRest(es)
    if (rest.isNotEmpty()) parts.add(restDisplay(es, scheme, rerankedOrder).replace(" ", ""))
    return parts.joinToString("")
}

/** 状态栏文本（调试用；重排状态/顺序参与展示）。 */
fun statusText(
    es: Engine,
    lex: Lexicon,
    editor: String = "",
    rerankedOrder: List<Int>? = null,
    rerankerState: RerankerStatus? = null,
): String {
    val shown = displayCands(es, rerankedOrder)
    return "输入=${editor.ifEmpty { "(空)" }}" +
        " 候选词=${shown.take(5).joinToString(" ") { it.text }}" +
        "  arr=[${es.elts.joinToString(" ") { fmtEl(it) }}]" +
        "  buffer=${bufferText(es).ifEmpty { "(空)" }} 候选=${es.cands.size}" +
        "  码=${codeCount(lex)} 词=${wordCount(lex)}" +
        (rerankerState?.let { " 重排=${if (it == RerankerStatus.Ready) "ready" else if (it == RerankerStatus.Loading) "loading" else "failed"}" } ?: "")
}

// ---- 编辑器动作（EditorInfo.imeOptions/inputType → 回车键形态） ----
//   常量值对齐 android.view.inputmethod.EditorInfo / android.text.InputType；
//   此处自持以保持 ui 层纯 Kotlin（单测无需 android 桩）。

/** IME_ACTION_* 动作码。 */
object EditorActions {
    const val NONE = 0x1
    const val GO = 0x2
    const val SEARCH = 0x3
    const val SEND = 0x4
    const val NEXT = 0x5
    const val DONE = 0x6
    const val PREVIOUS = 0x7
}

private const val IME_MASK_ACTION = 0xff
private const val IME_FLAG_NO_ENTER_ACTION = 0x40000000
private const val TYPE_MASK_CLASS = 0xf
private const val TYPE_CLASS_TEXT = 0x1
private const val TYPE_TEXT_FLAG_MULTI_LINE = 0x20000

/**
 * imeOptions/inputType → 动作码：NO_ENTER_ACTION 或多行文本 → NONE（回车 = 换行）。
 * 微信/企业微信聊天框即 DONE|NO_ENTER_ACTION 的多行框（实测 0x40000006），必须保持换行。
 */
fun editorAction(imeOptions: Int, inputType: Int): Int {
    if ((imeOptions and IME_FLAG_NO_ENTER_ACTION) != 0) return EditorActions.NONE
    val text = (inputType and TYPE_MASK_CLASS) == TYPE_CLASS_TEXT
    if (text && (inputType and TYPE_TEXT_FLAG_MULTI_LINE) != 0) return EditorActions.NONE
    val a = imeOptions and IME_MASK_ACTION
    return if (a == 0) EditorActions.NONE else a
}

/** 动作码 → 回车键文案（null = 保持 ⏎ 图标）。 */
fun editorActionLabel(action: Int): String? = when (action) {
    EditorActions.SEARCH -> "搜索"
    EditorActions.SEND -> "发送"
    EditorActions.GO -> "前往"
    EditorActions.DONE -> "完成"
    EditorActions.NEXT -> "下一项"
    EditorActions.PREVIOUS -> "上一项"
    else -> null
}
