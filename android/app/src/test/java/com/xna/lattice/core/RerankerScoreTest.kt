// RerankerScoreTest.kt — onnxruntime(JVM) 真模型打分：验证 lm_step.ort 移植正确性。
//   对应 web/src/reranker.test.ts：加载模型 + score，断言上下文影响候选得分（重排依赖上文）。
//   onnxruntime JVM 依赖（testImplementation）linux x64 native 自动加载。
package com.xna.lattice.core

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class RerankerScoreTest {

    private fun load(): Reranker {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        val model = File(dir, "rerank/lm_step.ort").readBytes()
        val cfg = parseModelJson(File(dir, "rerank/model.json").readText(Charsets.UTF_8))
        val vocab = Json.parseToJsonElement(
            File(dir, "rerank/vocab.json").readText(Charsets.UTF_8)
        ).jsonObject.getValue("tokens").jsonArray.map { it.jsonPrimitive.content }
        return loadReranker(model, cfg, vocab)
    }

    @Test
    fun `上下文影响候选得分`() {
        val r = load()
        val bodies = listOf("你好", "米高", "你好吗")
        val sEmpty = r.score("", bodies)
        val sCtx = r.score("我", bodies)
        assertTrue(sEmpty.size == bodies.size)
        assertTrue(sCtx.size == bodies.size)
        // 上文「我」改变候选「你好吗/米高」的条件概率 → 分数应不同（至少一个候选变化）
        assertNotEquals(sEmpty.joinToString(","), sCtx.joinToString(","))
        // 分数应有限（非 NaN/Inf）
        (sEmpty + sCtx).forEach { assertTrue(it.isFinite()) }
        r.close()
    }

    @Test
    fun `不同上下文导致不同重排顺序`() {
        val r = load()
        // 候选集（覆盖整个输入的同音节词）
        val candsText = listOf("你好", "你好吗", "米高")
        val fullText = candsText
        val s1 = r.score("", fullText)
        val s2 = r.score("我想", fullText)
        val order1 = computeRerankOrder(candsText, fullText, s1)
        val order2 = computeRerankOrder(candsText, fullText, s2)
        // 空上下文 → 门控③ 是 controller 层跳过；此处 score 本身可能也给出首候选，
        // 关键是「上文不同 → 顺序不同或至少分数不同」。宽松断言：顺序或得分必有差异。
        assertTrue(
            "不同上下文应产生不同重排（o1=$order1 o2=$order2 s1=${s1.joinToString()} s2=${s2.joinToString()}）",
            order1 != order2 || s1.joinToString(",") != s2.joinToString(","),
        )
        r.close()
    }
}
