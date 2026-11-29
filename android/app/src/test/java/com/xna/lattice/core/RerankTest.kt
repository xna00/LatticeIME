// RerankTest.kt — AI 重排纯逻辑单测（core/Rerank.kt；对齐 web/src/reranker.ts + NineKeys.maybeRerank 语义）。
package com.xna.lattice.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RerankTest {

    // ---- charIds ----

    @Test
    fun `charIds 已知字符取 id 未知用 unk`() {
        val charId = mapOf("你" to 3, "好" to 7)
        val ids = charIds(charId, "你好啊", unk = 1)
        assertArrayEquals(intArrayOf(3, 7, 1), ids)
    }

    @Test
    fun `buildCharId 按 token 顺序`() {
        val m = buildCharId(listOf("a", "你", "b"))
        assertEquals(1, m["你"])
        assertEquals(2, m["b"])
    }

    // ---- contextInputs ----

    @Test
    fun `contextInputs 单上下文编码`() {
        val ctx = intArrayOf(2, 5, 9) // [bos, 你, 好]
        val si = contextInputs(ctx)
        assertArrayEquals(intArrayOf(2, 5, 9), si.nodes)
        assertArrayEquals(intArrayOf(0, 1, 2), si.positions)
        assertEquals(3, si.visibleCols)
        // visible 下三角（j<=i 为 1）
        assertArrayEquals(intArrayOf(1, 0, 0), si.visible[0])
        assertArrayEquals(intArrayOf(1, 1, 0), si.visible[1])
        assertArrayEquals(intArrayOf(1, 1, 1), si.visible[2])
        // 占位候选（分数忽略）
        assertArrayEquals(intArrayOf(2), si.candidates[0])
        assertEquals(1, si.width)
        assertArrayEquals(intArrayOf(0), si.steps[0])
        assertArrayEquals(intArrayOf(1), si.lengths)
    }

    // ---- stepInputs ----

    @Test
    fun `stepInputs 两候选词前缀唯一化`() {
        // 词1 = [a,b,c]，词2 = [a,b,d]（id 用 10,20,30,40 表示不同字）
        val bodies = listOf(intArrayOf(10, 20, 30), intArrayOf(10, 20, 40))
        val nCtx = 3
        val si = stepInputs(nCtx, bodies)
        // fresh 真前缀唯一化 = [10], [10,20]（两词共享前缀，共 2 个）
        assertEquals(2, si.nodes.size)
        assertArrayEquals(intArrayOf(10, 20), si.nodes)
        assertArrayEquals(intArrayOf(3, 4), si.positions)
        // visibleCols = nCtx + fresh.size = 5
        assertEquals(5, si.visibleCols)
        assertEquals(3, si.width)
        // steps 两词同：t0 = nCtx-1 = 2；t1 = index([10]) = 3（nCtx+0）；t2 = index([10,20]) = 4（nCtx+1）
        assertArrayEquals(intArrayOf(2, 3, 4), si.steps[0])
        assertArrayEquals(intArrayOf(2, 3, 4), si.steps[1])
        // candidates 补零到 width
        assertArrayEquals(intArrayOf(10, 20, 30), si.candidates[0])
        assertArrayEquals(intArrayOf(10, 20, 40), si.candidates[1])
        assertArrayEquals(intArrayOf(3, 3), si.lengths)
    }

    // ---- pickBest / computeRerankOrder ----

    @Test
    fun `pickBest 上升取最高分`() {
        assertEquals(2, pickBest(floatArrayOf(1f, 2f, 5f, 4f)))
        assertEquals(0, pickBest(floatArrayOf(9f, 1f, 2f)))
        assertEquals(1, pickBest(floatArrayOf(1f, 9f, 2f)))
    }

    @Test
    fun `pickBest 等分保留靠前`() {
        assertEquals(0, pickBest(floatArrayOf(3f, 3f, 3f)))
    }

    @Test
    fun `computeRerankOrder 最佳非首位则移到首位`() {
        // cands = 你好 你 米（原序）；full 只含「覆盖整个输入」的（这里假设 3 个都是）
        val candsText = listOf("你好", "你", "米")
        val fullText = listOf("你好", "你", "米")
        val scores = floatArrayOf(0.1f, 0.2f, 9.9f) // 米 最佳
        val order = computeRerankOrder(candsText, fullText, scores)
        assertEquals(listOf(2, 0, 1), order)
    }

    @Test
    fun `computeRerankOrder 最佳是首位则 null 无重排`() {
        val candsText = listOf("你好", "你", "米")
        val scores = floatArrayOf(9.9f, 0.2f, 0.1f)
        assertNull(computeRerankOrder(candsText, candsText, scores))
    }

    @Test
    fun `computeRerankOrder 最佳不在候选集则 null`() {
        val candsText = listOf("你好", "你")
        val fullText = listOf("米", "好") // 含候选集外的词
        val scores = floatArrayOf(0.1f, 9.9f)
        assertNull(computeRerankOrder(candsText, fullText, scores))
    }

    @Test
    fun `computeRerankOrder 分数不足则 null`() {
        assertNull(computeRerankOrder(listOf("a"), listOf("a"), floatArrayOf()))
    }

    // ---- parseModelJson ----

    @Test
    fun `parseModelJson 取用字段`() {
        val cfg = parseModelJson(
            """{"layers":6,"heads":4,"head_dim":64,"width":256,"max_positions":256,
               "context_chars":64,"bos":2,"unk":1,"self_normalized":true}"""
        )
        assertEquals(6, cfg.layers)
        assertEquals(64, cfg.contextChars)
        assertEquals(2, cfg.bos)
        assertTrue(cfg.selfNormalized)
    }
}
