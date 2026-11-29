// Reranker.kt — onnxruntime-android 绑定：lm_step.ort 张量封装 + 打分。
//   移植自 web/src/reranker.ts 的 loadReranker/run/score（onnxruntime-web → onnxruntime-android Java API）。
//   纯数据构造在 Rerank.kt（JVM 可测）；本文件只做「张量 ↔ 模型」往返。
package com.xna.lattice.core

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** 重排器加载状态（状态栏显示；off 态由 aiRerank 开关表达，不在此）。 */
enum class RerankerStatus { Loading, Ready, Failed }

/** 模块级单例（与 web current/status 对应）：加载结果写这里，消费方每次读当前值。 */
object RerankerHolder {
    @Volatile var instance: Reranker? = null
    @Volatile var status: RerankerStatus = RerankerStatus.Loading
}

/** 不可变重排器句柄（onnx session + 配置 + 字符词表）。 */
class Reranker internal constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    val cfg: ModelJson,
    val charId: Map<String, Int>,
) : AutoCloseable {

    /** 重排：context = 已上屏上文，bodies = 候选词。返回分数（越高越顺）。同步阻塞（IO 线程调用）。 */
    fun score(context: String, bodies: List<String>): FloatArray {
        val ctx = intArrayOf(cfg.bos) + charIds(charId, context.takeLast(cfg.contextChars), cfg.unk)
        val bodyIds = bodies.map { charIds(charId, it, cfg.unk) }
        // ① 上下文进空缓存（占位候选，分数忽略）。
        val c0 = emptyCache()
        val cIn = contextInputs(ctx)
        val f1 = feeds(c0, cIn)
        val cOut = try {
            session.run(f1.map)
        } finally {
            f1.owned.forEach { it.close() } // cIn 输入张量
            c0.close() // 空缓存张量（模型已消费）
        }
        // ② 候选逐键打分（从上下文缓存续）。
        val cache = Cache(
            cOut.tensor("next_k"),
            cOut.tensor("next_v"),
            cOut.tensor("next_h"),
            cOut.tensor("next_z"),
        )
        val sIn = stepInputs(ctx.size, bodyIds)
        val f2 = feeds(cache, sIn)
        val sOut = try {
            session.run(f2.map)
        } finally {
            f2.owned.forEach { it.close() } // sIn 输入张量（cache 由 cOut.close 连带）
            cOut.close() // 复用缓存后关闭上下文输出（连带 next_* 张量）
        }
        return try {
            val t = sOut.tensor("scores")
            val fb = t.floatBuffer ?: FloatBuffer.wrap(FloatArray(0))
            FloatArray(fb.remaining()) { fb.get() }
        } finally {
            sOut.close()
        }
    }

    override fun close() { session.close() }

    // ---- 张量封装 ----

    private fun OrtSession.Result.tensor(name: String): OnnxTensor =
        get(name).orElseThrow() as OnnxTensor

    private data class Cache(val k: OnnxTensor, val v: OnnxTensor, val h: OnnxTensor, val z: OnnxTensor) {
        fun close() { k.close(); v.close(); h.close(); z.close() }
    }

    /** feeds 结果：map 供 run；owned = 新建输入张量（run 后调用方 close，不含 cache 复用）。 */
    private data class Feeds(val map: Map<String, OnnxTensor>, val owned: List<OnnxTensor>)

    private fun emptyCache(): Cache {
        val c = cfg
        return Cache(
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(0)), longArrayOf(c.layers.toLong(), c.heads.toLong(), 0L, c.headDim.toLong())),
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(0)), longArrayOf(c.layers.toLong(), c.heads.toLong(), 0L, c.headDim.toLong())),
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(0)), longArrayOf(0L, c.width.toLong())),
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(0)), longArrayOf(0L)),
        )
    }

    private fun feeds(cache: Cache, inputs: StepInputs): Feeds {
        val i64 = LongBuffer.wrap(LongArray(inputs.nodes.size) { inputs.nodes[it].toLong() })
        val nodeShape = longArrayOf(inputs.nodes.size.toLong())
        val bool = ByteBuffer.wrap(ByteArray(inputs.visible.size * inputs.visibleCols) { i ->
            inputs.visible[i / inputs.visibleCols][i % inputs.visibleCols].toByte()
        })
        val boolShape = longArrayOf(inputs.visible.size.toLong(), inputs.visibleCols.toLong())
        val candFlat = LongArray(inputs.candidates.size * inputs.width) { i ->
            inputs.candidates[i / inputs.width][i % inputs.width].toLong()
        }
        val candShape = longArrayOf(inputs.candidates.size.toLong(), inputs.width.toLong())
        val stepFlat = LongArray(inputs.steps.size * inputs.width) { i ->
            inputs.steps[i / inputs.width][i % inputs.width].toLong()
        }
        val stepShape = longArrayOf(inputs.steps.size.toLong(), inputs.width.toLong())
        val pos = LongBuffer.wrap(LongArray(inputs.positions.size) { inputs.positions[it].toLong() })
        val len = LongBuffer.wrap(LongArray(inputs.lengths.size) { inputs.lengths[it].toLong() })
        val nodesT = OnnxTensor.createTensor(env, i64, nodeShape)
        val positionsT = OnnxTensor.createTensor(env, pos, longArrayOf(inputs.positions.size.toLong()))
        val visibleT = OnnxTensor.createTensor(env, bool, boolShape, OnnxJavaType.BOOL)
        val candidatesT = OnnxTensor.createTensor(env, LongBuffer.wrap(candFlat), candShape)
        val stepsT = OnnxTensor.createTensor(env, LongBuffer.wrap(stepFlat), stepShape)
        val lengthsT = OnnxTensor.createTensor(env, len, longArrayOf(inputs.lengths.size.toLong()))
        return Feeds(
            map = mapOf(
                "cache_k" to cache.k, "cache_v" to cache.v, "cache_h" to cache.h, "cache_z" to cache.z,
                "nodes" to nodesT, "positions" to positionsT, "visible" to visibleT,
                "candidates" to candidatesT, "steps" to stepsT, "lengths" to lengthsT,
            ),
            owned = listOf(nodesT, positionsT, visibleT, candidatesT, stepsT, lengthsT),
        )
    }
}

/** 从模型字节 + cfg + vocab 构造重排器（onnxruntime-android 仅 Android 可用）。 */
fun loadReranker(modelBytes: ByteArray, cfg: ModelJson, vocabTokens: List<String>): Reranker {
    val env = OrtEnvironment.getEnvironment()
    val opts = OrtSession.SessionOptions()
    val session = env.createSession(modelBytes, opts)
    return Reranker(env, session, cfg, buildCharId(vocabTokens))
}
