// Engine.kt — 输入引擎（纯组合状态机：el 转移 + 候选派生；撤销栈/上屏/清理由 UI 层管理）。
//   移植自 web/src/engine.ts。Engine 是不可变值：elts + 派生 cands + userCounts。
//   动作方法（key/pick/pinInit/pickWord/clear）返回**新 Engine**（失败/无操作返回 this，
//   引用相等可判突变）。无撤销栈、无上屏 effect——何时撤销/上屏/清理由 UI 决定
//   （UI 用 commitText 判「全确认→提交」、外部快照栈做撤销）。

package com.xna.lattice.core

/** 引擎动作（= 可撤销的组合动作；backspace/clear 是 UI 层职责）。 */
sealed interface EngineAction {
    data class Key(val d: String) : EngineAction
    data class PinInit(val initial: String) : EngineAction
    data class Pick(val syl: String) : EngineAction
    data class PickWord(val syls: List<String>, val hanzi: String) : EngineAction
}

/** 不可变引擎值：el 状态 + 派生候选 + 用户词频。 */
class Engine internal constructor(
    private val scheme: Scheme,
    private val decoder: Decoder,
    val elts: List<El>,
    val userCounts: UserCounts,
) {
    val cands: List<Cand> = candidates(elts, decoder, userCounts)

    // ---- 转移（返回新 Engine；失败/无操作返回 this） ----
    fun key(d: String): Engine = forward(keyElts(scheme, elts, d))
    fun pinInit(initial: String): Engine = forward(pinInitElts(scheme, elts, initial))
    fun pick(syl: String): Engine = forward(pickElts(scheme, elts, syl))
    fun pickWord(syls: List<String>, hanzi: String): Engine =
        forward(pickWordElts(scheme, elts, syls, hanzi))
    /** 清空组合（保留 userCounts）。UI 在「重输/上屏后」调用。 */
    fun clear(): Engine = if (elts.isEmpty()) this else forward(emptyList())
    /** 撤销恢复：从外部快照 elts 重建（cands 重新派生）。 */
    fun restore(elts: List<El>): Engine = Engine(scheme, decoder, elts, userCounts)
    /** 换 userCounts（上屏计用户词频后）。 */
    fun withCounts(userCounts: UserCounts): Engine = Engine(scheme, decoder, elts, userCounts)
    /** 按动作分发（UI 漏斗用）。 */
    fun reduce(a: EngineAction): Engine = when (a) {
        is EngineAction.Key -> key(a.d)
        is EngineAction.PinInit -> pinInit(a.initial)
        is EngineAction.Pick -> pick(a.syl)
        is EngineAction.PickWord -> pickWord(a.syls, a.hanzi)
    }

    private fun forward(nextElts: List<El>): Engine =
        if (nextElts === elts) this else Engine(scheme, decoder, nextElts, userCounts)
}

/** 引擎工厂：绑定 scheme + decoder，产出初始/恢复的 Engine。 */
class EngineFactory(private val scheme: Scheme, private val decoder: Decoder) {
    fun empty(userCounts: UserCounts): Engine = Engine(scheme, decoder, emptyList(), userCounts)
}

fun createEngine(scheme: Scheme, decoder: Decoder): EngineFactory = EngineFactory(scheme, decoder)

// ---- 查询（纯，从 Engine 派生） ----

fun bufferText(e: Engine): String = digits(e.elts)
fun enginePicks(e: Engine): List<Pick> = picks(e.elts)
fun engineRest(e: Engine): String = rest(e.elts)
fun engineCurrentChunk(e: Engine): String? = currentChunk(e.elts)
fun engineCurrentInit(e: Engine): String? = currentInit(e.elts)

/** 全确认（所有 elt 为 ConfirmChar，且非空）→ 拼接上屏文本；否则 null（UI 据此决定提交）。 */
fun commitText(e: Engine): String? {
    val els = e.elts
    if (els.isEmpty()) return null
    val sb = StringBuilder()
    for (el in els) {
        if (el !is El.ConfirmChar) return null
        sb.append(el.hanzi)
    }
    return sb.toString()
}
