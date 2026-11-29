// HelpersTest.kt — 展示/重排相关纯函数单测（ui 层；对齐 web/src/ui/helpers.ts）。
package com.xna.lattice.ui

import com.xna.lattice.core.RerankerStatus
import com.xna.lattice.core.TestData
import com.xna.lattice.core.createAssoc
import com.xna.lattice.core.createDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HelpersTest {

    private fun controller(): NineKeyController {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val decoder = createDecoder(lexicon, scheme)
        return NineKeyController(scheme, decoder, assoc, NineKeyControllerTest.FakeHost(), NineKeyControllerTest.FakeStore())
    }

    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }

    @Test
    fun `slotCount 完整双音节为 2`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        assertEquals(2, slotCount(c.es, c.scheme))
    }

    @Test
    fun `slotCount 尾不完整 644 为 2`() {
        val c = controller()
        for (d in "644") c.onKey(d.toString())
        assertEquals(2, slotCount(c.es, c.scheme))
    }

    @Test
    fun `displayCands 重排生效按序否则原序`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val cands = c.es.cands
        assertTrue(cands.size >= 3)
        // 原序
        assertEquals(cands.map { it.text }, displayCands(c.es, null).map { it.text })
        // 重排 [2,0,1,...]
        val order = listOf(2, 0, 1) + (3 until cands.size).toList()
        val shown = displayCands(c.es, order)
        assertEquals(cands[2].text, shown[0].text)
        assertEquals(cands[0].text, shown[1].text)
        assertEquals(cands.size, shown.size)
    }

    @Test
    fun `candKey 含缓冲与候选文本`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val k1 = candKey(c.es, "上文")
        val k2 = candKey(c.es, "上文")
        val k3 = candKey(c.es, "另一上文")
        assertEquals(k1, k2)
        assertTrue(k1 != k3) // 上文不同 → key 不同
        assertTrue(k1.contains("6447"))
    }

    @Test
    fun `statusText 重排状态与顺序参与展示`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val t = statusText(c.es, TestData.lexicon(), "", null, RerankerStatus.Ready)
        assertTrue(t.startsWith("输入=(空)"))
        assertTrue(t.contains("重排=ready"))
        assertTrue(t.contains("候选="))
        val tOff = statusText(c.es, TestData.lexicon())
        assertTrue(!tOff.contains("重排="))
    }

    @Test
    fun `rerankedOrder 关闭时恒 null`() {
        val c = controller()
        assertNull(c.rerankedOrder)
    }
}
