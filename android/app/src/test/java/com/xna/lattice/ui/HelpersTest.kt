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

    private fun controller(): NineKeyControllerTest.Harness {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val decoder = createDecoder(lexicon, scheme)
        return NineKeyControllerTest.Harness(NineKeyController(scheme, decoder, assoc, NineKeyControllerTest.FakeHost(), NineKeyControllerTest.FakeStore()))
    }

    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }

    @Test
    fun `slotCount 完整双音节为 2`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        assertEquals(2, slotCount(c.state, c.c.scheme))
    }

    @Test
    fun `slotCount 尾不完整 644 为 2`() {
        val c = controller()
        for (d in "644") c.onKey(d.toString())
        assertEquals(2, slotCount(c.state, c.c.scheme))
    }

    @Test
    fun `displayCands 重排生效按序否则原序`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val cands = c.state.cands
        assertTrue(cands.size >= 3)
        // 原序
        assertEquals(cands.map { it.text }, displayCands(c.state, null).map { it.text })
        // 重排 [2,0,1,...]
        val order = listOf(2, 0, 1) + (3 until cands.size).toList()
        val shown = displayCands(c.state, order)
        assertEquals(cands[2].text, shown[0].text)
        assertEquals(cands[0].text, shown[1].text)
        assertEquals(cands.size, shown.size)
    }

    @Test
    fun `candKey 含缓冲与候选文本`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val k1 = candKey(c.state, "上文")
        val k2 = candKey(c.state, "上文")
        val k3 = candKey(c.state, "另一上文")
        assertEquals(k1, k2)
        assertTrue(k1 != k3) // 上文不同 → key 不同
        assertTrue(k1.contains("6447"))
    }

    @Test
    fun `statusText 重排状态与顺序参与展示`() {
        val c = controller()
        for (d in "6447") c.onKey(d.toString())
        val t = statusText(c.state, TestData.lexicon(), "", null, RerankerStatus.Ready)
        assertTrue(t.startsWith("输入=(空)"))
        assertTrue(t.contains("重排=ready"))
        assertTrue(t.contains("候选="))
        val tOff = statusText(c.state, TestData.lexicon())
        assertTrue(!tOff.contains("重排="))
    }

    @Test
    fun `rerankedOrder 关闭时恒 null`() {
        val c = controller()
        assertNull(c.c.rerankedOrder(c.state, "", c.rerank.value))
    }

    // ---- 编辑器动作（EditorInfo → 回车键形态） ----

    @Test
    fun `editorAction 设置搜索框 SEARCH`() {
        // 实测 mars 设置搜索框：inputType=0x90001 imeOptions=0x10000003
        assertEquals(EditorActions.SEARCH, editorAction(0x10000003, 0x90001))
    }

    @Test
    fun `editorAction 短信会话 SEND 但 NO_ENTER_ACTION 换行`() {
        // 实测 mars 短信会话：inputType=0x2c041 imeOptions=0x50000004（SEND|NO_ENTER_ACTION）
        assertEquals(EditorActions.NONE, editorAction(0x50000004, 0x2c041))
    }

    @Test
    fun `editorAction 企业微信聊天 DONE 但 NO_ENTER_ACTION 换行`() {
        // 实测 mars 企业微信聊天框：inputType=0x20001 imeOptions=0x40000006（DONE|NO_ENTER_ACTION）
        assertEquals(EditorActions.NONE, editorAction(0x40000006, 0x20001))
    }

    @Test
    fun `editorAction 多行文本无 flag 也换行`() {
        // 多行 + 无 NO_ENTER_ACTION（漏设 flag 的 App 兜底）：仍换行
        assertEquals(EditorActions.NONE, editorAction(EditorActions.SEARCH, 0x20001))
    }

    @Test
    fun `editorAction 各动作码透传`() {
        assertEquals(EditorActions.GO, editorAction(EditorActions.GO, 0x1))
        assertEquals(EditorActions.SEND, editorAction(EditorActions.SEND, 0x1))
        assertEquals(EditorActions.NEXT, editorAction(EditorActions.NEXT, 0x1))
        assertEquals(EditorActions.DONE, editorAction(EditorActions.DONE, 0x1))
        assertEquals(EditorActions.PREVIOUS, editorAction(EditorActions.PREVIOUS, 0x1))
    }

    @Test
    fun `editorAction 无动作位为 NONE`() {
        assertEquals(EditorActions.NONE, editorAction(0, 0x1))
        assertEquals(EditorActions.NONE, editorAction(0x10000000, 0x1))
    }

    @Test
    fun `editorActionLabel 全动作映射与未知为 null`() {
        assertEquals("搜索", editorActionLabel(EditorActions.SEARCH))
        assertEquals("发送", editorActionLabel(EditorActions.SEND))
        assertEquals("前往", editorActionLabel(EditorActions.GO))
        assertEquals("完成", editorActionLabel(EditorActions.DONE))
        assertEquals("下一项", editorActionLabel(EditorActions.NEXT))
        assertEquals("上一项", editorActionLabel(EditorActions.PREVIOUS))
        assertNull(editorActionLabel(EditorActions.NONE))
        assertNull(editorActionLabel(0))
    }
}
