// Rerank.kt — AI 逐键候选重排：数据构造与选择逻辑（移植自 web/src/reranker.ts）。
//   「无 onnx 依赖」的纯函数部分：输入构造（contextInputs/stepInputs）、cfg/vocab 解析、
//   分数→顺序（computeRerankOrder）。JVM 可测。
//   onnx 张量封装/运行在 Reranker.kt（onnxruntime-android）。
package com.xna.lattice.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.boolean

/** data/rerank/model.json 的形状（只取用到的字段；与 web ModelJson 对齐）。 */
data class ModelJson(
    val layers: Int,
    val heads: Int,
    val headDim: Int,
    val width: Int,
    val maxPositions: Int,
    val contextChars: Int,
    val bos: Int,
    val unk: Int,
    val selfNormalized: Boolean,
)

/** lm_step 的一组输入（数据 + 显式列数，N=0 时也能给出正确形状）。 */
data class StepInputs(
    val nodes: IntArray,
    val positions: IntArray,
    val visible: Array<IntArray>,
    val visibleCols: Int,
    val candidates: Array<IntArray>,
    val width: Int,
    val steps: Array<IntArray>,
    val lengths: IntArray,
)

/** 解析 model.json（kotlinx.serialization；字段名与 web 一致 camelCase）。 */
fun parseModelJson(json: String): ModelJson {
    val o = Json.parseToJsonElement(json).jsonObject
    fun i(name: String) = o.getValue(name).jsonPrimitive.int
    return ModelJson(
        layers = i("layers"),
        heads = i("heads"),
        headDim = i("head_dim"),
        width = i("width"),
        maxPositions = i("max_positions"),
        contextChars = i("context_chars"),
        bos = i("bos"),
        unk = i("unk"),
        selfNormalized = o.getValue("self_normalized").jsonPrimitive.boolean,
    )
}

/** vocab.json → 字符词表 id（token 顺序 = id）。 */
fun buildCharId(tokens: List<String>): Map<String, Int> =
    tokens.mapIndexed { i, t -> t to i }.toMap()

/** 文本 → 字符 id 序列（未知字符用 unk）。 */
fun charIds(charId: Map<String, Int>, text: String, unk: Int): IntArray =
    IntArray(text.length) { i -> charId[text[i].toString()] ?: unk }

/** context_inputs：把已上屏上文（BOS 开头）编码成 lm_step 的输入（空缓存）。 */
fun contextInputs(context: IntArray): StepInputs {
    val n = context.size
    return StepInputs(
        nodes = context.copyOf(),
        positions = IntArray(n) { i -> i },
        visible = Array(n) { i -> IntArray(n) { j -> if (j <= i) 1 else 0 } },
        visibleCols = n,
        candidates = arrayOf(intArrayOf(context.getOrElse(0) { 0 })),
        width = 1,
        steps = arrayOf(intArrayOf(0)),
        lengths = intArrayOf(1),
    )
}

/** step_inputs：给定候选词（字符 id 列表）构造 lm_step 的逐键输入（无已缓存前缀）。 */
fun stepInputs(nContext: Int, bodies: List<IntArray>): StepInputs {
    // cached = []（简单版：不跨按键缓存前缀），故 index 只有新前缀，every = fresh。
    val index = LinkedHashMap<String, Int>()
    val fresh = mutableListOf<IntArray>()
    for (body in bodies) {
        for (t in 1 until body.size) {
            val prefix = body.copyOf(t)
            val key = prefix.joinToString(",")
            if (!index.containsKey(key)) {
                index[key] = nContext + fresh.size
                fresh.add(prefix)
            }
        }
    }
    val nodes = IntArray(fresh.size) { p -> fresh[p].lastOrNull() ?: 0 }
    val positions = IntArray(fresh.size) { p -> nContext + fresh[p].size - 1 }
    // visible: [N, M+N]（M=0）→ 前 nContext 列恒 True（上下文缓存），后 N 列为前缀关系。
    val visible = Array(fresh.size) { p ->
        IntArray(nContext + fresh.size) { q ->
            if (q < nContext) 1
            else {
                val qf = fresh[q - nContext]
                if (qf.size <= fresh[p].size && fresh[p].copyOf(qf.size).contentEquals(qf)) 1 else 0
            }
        }
    }
    val width = bodies.maxOfOrNull { it.size } ?: 0
    val steps = Array(bodies.size) { b ->
        val body = bodies[b]
        IntArray(width) { t ->
            when {
                t >= body.size -> 0
                t == 0 -> nContext - 1
                else -> index[body.copyOf(t).joinToString(",")] ?: 0
            }
        }
    }
    val candidates = Array(bodies.size) { b ->
        val body = bodies[b]
        IntArray(width) { t -> if (t < body.size) body[t] else 0 }
    }
    val lengths = IntArray(bodies.size) { b -> bodies[b].size }
    return StepInputs(nodes, positions, visible, nContext + fresh.size, candidates, width, steps, lengths)
}

/** 从 lm_step 分数挑最佳候选索引（web：best 初始 0，严格 > 更新；等分保留靠前）。 */
fun pickBest(scores: FloatArray): Int {
    var best = 0
    for (i in 1 until scores.size) {
        val s = scores[i]
        val bs = scores[best]
        if (s != null && (bs == null || s > bs)) best = i
    }
    return best
}

/** 分数 → 候选重排顺序（null = 无重排，记已评分）。纯：candsText 为原序候选文本。
 *  与 web NineKeys.maybeRerank 的 best/order 构造等价。 */
fun computeRerankOrder(candsText: List<String>, fullText: List<String>, scores: FloatArray): List<Int>? {
    if (fullText.isEmpty() || scores.size < fullText.size) return null
    val best = pickBest(scores)
    if (best <= 0) return null
    val target = fullText[best] ?: return null
    val at = candsText.indexOf(target)
    if (at <= 0) return null
    val order = ArrayList<Int>(candsText.size)
    order.add(at)
    for (i in candsText.indices) if (i != at) order.add(i)
    return order
}
