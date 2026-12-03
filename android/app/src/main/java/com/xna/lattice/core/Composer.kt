// Composer.kt — 音节选择状态机（纯 el 转移；撤销栈/上屏由 UI 层管理）。移植自 web/src/composer.ts。
//
// 状态 = List<El>（按输入顺序，确认度递增）：
//   Digit        单个数字（待配对 / 无效尾 / 不完整尾）
//   ConfirmDigit 半个音节（尾部唯一 digit），声母已确认（左列点声母，如 6→n）
//   Syl          未确认的完整 2 位音节（已按 2 位优先分组）
//   SemiSyl      完整 2 位码，声母已确认、音节未定（待左列选音节，如 64+n→ni/nie）
//   ConfirmSyl   已选定音节（左列点音节：消歧选定该码的音节，拼音已定、字/词未定）
//   ConfirmChar  已确认汉字（点候选字/词：音节+字都定）
//
// 不变式：confirmed(ConfirmSyl|ConfirmChar) 码拼接 = 输入前缀；未确认段 = [Syl|SemiSyl…, Digit|ConfirmDigit…]。
// 词推导从「最后一个 ConfirmChar 之后」开始（ConfirmChar 封口；ConfirmSyl 是已定音节前缀，参与推导）。
//
// 函数式：状态是**不可变 List<El>**；转移函数为纯函数（动作 → 新列表；失败/无操作返回原引用）。
// 查询（digits/picks/rest/…）为纯函数。无撤销栈、无上屏 effect——引擎只做「el 转移 + 候选派生」。

package com.xna.lattice.core

sealed interface El {
    /** 元素的码贡献：Digit/ConfirmDigit → 单个数字；其余 → 完整码。 */
    val code: String

    data class Digit(override val code: String) : El
    data class ConfirmDigit(override val code: String, val initial: String) : El
    data class Syl(override val code: String) : El
    data class SemiSyl(override val code: String, val initial: String) : El
    data class ConfirmSyl(override val code: String, val syl: String) : El
    data class ConfirmChar(override val code: String, val syl: String, val hanzi: String) : El
}

/** 已确认音节/字（顶栏读音、候选过滤用）。 */
data class Pick(val code: String, val syl: String, val hanzi: String? = null)

// ---- 转移（纯，不可变；失败/无操作返回原引用） ----

fun keyElts(scheme: Scheme, elts: List<El>, d: String): List<El> {
    if (d.length != 1 || d[0] !in '0'..'9') return elts
    if (digits(elts).length >= 15) return elts
    return withKey(scheme, elts, d)
}

fun pinInitElts(scheme: Scheme, elts: List<El>, initial: String): List<El> {
    val i = firstUnconfirmed(elts)
    val el = elts.getOrNull(i) ?: return elts
    return when (el) {
        is El.Digit -> {
            val next = elts.toMutableList()
            next[i] = El.ConfirmDigit(el.code, initial)
            next
        }
        is El.ConfirmDigit -> {
            val next = elts.toMutableList()
            // 同 initial 再点取消；换 initial 改声母
            next[i] = if (el.initial == initial) El.Digit(el.code) else El.ConfirmDigit(el.code, initial)
            next
        }
        else -> elts // Syl/SemiSyl/ConfirmSyl/ConfirmChar → 非裸数字，不能 pin 声母
    }
}

fun pickElts(scheme: Scheme, elts: List<El>, syl: String): List<El> {
    val chunk = currentChunk(elts) ?: return elts
    if (codeOf(scheme, listOf(syl)) != chunk) return elts
    val i = firstUnconfirmed(elts)
    val el = elts.getOrNull(i) ?: return elts
    when (el) {
        is El.Syl -> if (el.code != chunk) return elts
        is El.SemiSyl -> {
            // 半确认音节：所选音节必须匹配已确认声母（如 64+n → ni/nie，不能 mi/mie）
            if (el.code != chunk || initialOf(scheme, syl) != el.initial) return elts
        }
        else -> return elts
    }
    val next = elts.toMutableList()
    next[i] = El.ConfirmSyl(chunk, syl)
    return next
}

fun pickWordElts(scheme: Scheme, elts: List<El>, syls: List<String>, hanzi: String): List<El> {
    val chars = hanzi.map { it.toString() }
    if (chars.size != syls.size) return elts
    val start = deriveStart(elts)
    val next = elts.toMutableList()
    for (k in syls.indices) {
        val sk = syls[k]
        val ch = chars[k]
        val el = elts.getOrNull(start + k) ?: return elts
        val ck: String = when (el) {
            is El.ConfirmSyl -> {
                if (el.syl != sk) return elts
                el.code
            }
            is El.Syl, is El.SemiSyl -> el.code
            else -> {
                if (start + k == elts.size - 1) {
                    // partial 尾（derive 末槽 Digit/ConfirmDigit 半音节）：词最后音节补全该槽 → 转 ConfirmChar。
                    //   如 648 点「你太」→ 末槽 digit(8) 补 tai → ConfirmChar(code="84")；全确认后 UI 判提交。
                    val full = codeOf(scheme, listOf(sk)) ?: return elts
                    full
                } else {
                    return elts // Digit/ConfirmDigit 非末槽 → 结构 bug（decoder 仅末槽半音节）
                }
            }
        }
        next[start + k] = El.ConfirmChar(ck, sk, ch)
    }
    return next
}

// ---- 查询（纯，从状态推导） ----

fun digits(elts: List<El>): String = elts.joinToString("") { it.code }

fun picks(elts: List<El>): List<Pick> {
    val out = mutableListOf<Pick>()
    for (e in elts) {
        when (e) {
            is El.ConfirmSyl -> out.add(Pick(e.code, e.syl))
            is El.ConfirmChar -> out.add(Pick(e.code, e.syl, e.hanzi))
            else -> {}
        }
    }
    return out
}

/** 未确认部分 = 未确认段的码拼接。 */
fun rest(elts: List<El>): String =
    elts.drop(firstUnconfirmed(elts)).joinToString("") { it.code }

/** 当前音节块码：未确认段首个完整音节码；无完整码返回 null。 */
fun currentChunk(elts: List<El>): String? {
    val el = elts.getOrNull(firstUnconfirmed(elts))
    return when (el) {
        is El.Syl, is El.SemiSyl -> el.code
        else -> null
    }
}

/** 当前未确认首元素的声母 pin（SemiSyl/ConfirmDigit 的 init；Syl/Digit 无 → null）。 */
fun currentInit(elts: List<El>): String? {
    val el = elts.getOrNull(firstUnconfirmed(elts))
    return when (el) {
        is El.SemiSyl -> el.initial
        is El.ConfirmDigit -> el.initial
        else -> null
    }
}

/** 词边界封口：最后一个已确认元素是 ConfirmChar（字定）→ true。 */
fun sealed(elts: List<El>): Boolean {
    for (i in elts.indices.reversed()) {
        val e = elts[i]
        if (e is El.ConfirmSyl || e is El.ConfirmChar) return e is El.ConfirmChar
    }
    return false
}

// ---- 私有辅助（纯） ----

/** derive 段起始 = 最后一个 ConfirmChar 之后（ConfirmChar 封口；ConfirmSyl 参与推导）。 */
private fun deriveStart(state: List<El>): Int {
    for (i in state.indices.reversed()) {
        if (state[i] is El.ConfirmChar) return i + 1
    }
    return 0
}

private fun firstUnconfirmed(state: List<El>): Int {
    for (i in state.indices) {
        val k = state[i]
        if (k !is El.ConfirmSyl && k !is El.ConfirmChar) return i
    }
    return state.size
}

/**
 * key 的状态推进：尾部数字串追加 d 后按 2 位优先重新分组。
 * 未确认段 = [Syl…, Digit…]（不变式），digit 运行从第一个 Digit 起；重分组只作用于该运行。
 */
private fun withKey(scheme: Scheme, state: List<El>, d: String): List<El> {
    // 未确认段 = [Syl…, Digit…]，confirmed 段无 Digit → 首个 Digit 即尾部运行起点。
    val digitStart = state.indexOfFirst { it is El.Digit || it is El.ConfirmDigit }
    if (digitStart < 0) return state + El.Digit(d)
    val run = state.drop(digitStart).joinToString("") { it.code } + d
    // run 首元素的声母 pin：合成完整码后传给首元素（Syl→SemiSyl，Digit→ConfirmDigit）
    val startEl = state[digitStart]
    val pin0 = if (startEl is El.ConfirmDigit) startEl.initial else null
    val sylCodes = splitCodes(scheme, run)
    // splitCodes 恒切 2 位块，故已消费 = 块数*2，剩余为 Digit 尾。
    val tail = mutableListOf<El>()
    for (code in sylCodes) tail.add(El.Syl(code))
    for (ch in run.drop(sylCodes.size * 2)) tail.add(El.Digit(ch.toString()))
    if (pin0 != null && tail.isNotEmpty()) {
        val first = tail[0]
        tail[0] = when (first) {
            is El.Syl -> El.SemiSyl(first.code, pin0)
            is El.Digit -> El.ConfirmDigit(first.code, pin0)
            else -> first
        }
    }
    return state.take(digitStart) + tail
}
