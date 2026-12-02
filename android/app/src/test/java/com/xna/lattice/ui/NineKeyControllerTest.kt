// NineKeyControllerTest.kt — 九键状态闭环单测（UI 层；对应 web NineKeys 交互行为）。
//   真实 assets（lexicon/syllables/assoc）+ fake host/store；Compose mutableStateOf 在 JVM 可读。
package com.xna.lattice.ui

import com.xna.lattice.core.UserCounts
import com.xna.lattice.core.createAssoc
import com.xna.lattice.core.createDecoder
import com.xna.lattice.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NineKeyControllerTest {

    class FakeHost : NineKeyHost {
        val committed = mutableListOf<String>()
        var backspaces = 0
        var vibrations = 0
        var context = ""
        val cursorMoves = mutableListOf<Pair<CursorDir, Boolean>>()
        var homes = 0
        var ends = 0
        var selectAlls = 0
        var pastes = 0
        var copied: String? = null
        val pastedTexts = mutableListOf<String>()
        override fun commitText(text: String) { committed.add(text) }
        override fun backspaceChar() { backspaces++ }
        override fun vibrate() { vibrations++ }
        override fun contextText(): String = context
        override fun cursorMove(dir: CursorDir, extend: Boolean) { cursorMoves.add(dir to extend) }
        override fun cursorHome() { homes++ }
        override fun cursorEnd() { ends++ }
        override fun cursorSelectAll() { selectAlls++ }
        override fun cursorCopy(): String? = copied
        override fun cursorPaste() { pastes++ }
        override fun cursorPasteText(text: String) { pastedTexts.add(text) }
    }

    class FakeStore : UserStore {
        var counts: UserCounts = emptyMap()
        override fun loadCounts(): UserCounts = counts
        override fun saveCounts(counts: UserCounts) { this.counts = counts }
    }

    private fun controller(): Pair<NineKeyController, FakeHost> {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val decoder = createDecoder(lexicon, scheme)
        val host = FakeHost()
        return NineKeyController(scheme, decoder, assoc, host, FakeStore()) to host
    }

    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }

    @Test
    fun `键入 6447 出候选；点你好 → 上屏你好并出联想、清组合`() {
        val (c, host) = controller()
        for (d in "6447") c.onKey(d.toString())
        assertEquals("6447", c.buffer)
        assertTrue(c.es.cands.isNotEmpty())
        val idx = c.es.cands.indexOfFirst { it.text == "你好" }
        assertTrue("候选应含你好: ${c.es.cands.take(5).map { it.text }}", idx >= 0)
        c.commitAt(idx)
        assertEquals(listOf("你好"), host.committed)
        assertTrue(c.buffer.isEmpty())
        // 真实 assoc.tsv 无「你好」键 → 联想为空（上屏联想表无此词条）
        assertTrue("你好无 assoc 词条 → 联想为空", c.suggestions.isEmpty())
    }

    @Test
    fun `键入后 backspace 逐级撤销组合（外部快照栈）`() {
        val (c, _) = controller()
        c.onKey("6"); c.onKey("4")
        assertEquals("64", c.buffer)
        c.backspace()
        assertEquals("6", c.buffer)
        c.backspace()
        assertEquals("", c.buffer)
    }

    @Test
    fun `空缓冲 backspace → 宿主退格（删上屏字符）`() {
        val (c, host) = controller()
        c.backspace()
        assertEquals(1, host.backspaces)
    }

    @Test
    fun `空缓冲 space → 上屏空格`() {
        val (c, host) = controller()
        c.space()
        assertEquals(listOf(" "), host.committed)
    }

    @Test
    fun `有候选 space → 上屏首位候选`() {
        val (c, host) = controller()
        for (d in "6447") c.onKey(d.toString())
        c.space()
        assertEquals(listOf("你好"), host.committed)
    }

    @Test
    fun `confirmPinyin 上屏拼音串（6447 → nihao）并清组合`() {
        val (c, host) = controller()
        for (d in "6447") c.onKey(d.toString())
        c.confirmPinyin()
        assertEquals(listOf("nihao"), host.committed)
        assertTrue(c.buffer.isEmpty())
    }

    @Test
    fun `symbol 有缓冲 → 先上屏候选再上屏符号`() {
        val (c, host) = controller()
        for (d in "6447") c.onKey(d.toString())
        c.symbol("，")
        assertEquals(listOf("你好", "，"), host.committed)
        assertTrue(c.buffer.isEmpty())
    }

    @Test
    fun `commitAssoc 上屏联想词并计用户词频·链式联想`() {
        val (c, host) = controller()
        c.commitAssoc("我们")
        assertEquals(listOf("我们"), host.committed)
        assertEquals(1, c.es.userCounts["我们"])
        assertTrue("我们 有 assoc 词条 → 联想非空", c.suggestions.isNotEmpty())
    }

    @Test
    fun `空缓冲按 0·1 直接上屏`() {
        val (c, host) = controller()
        c.onKey("0")
        assertEquals(listOf("0"), host.committed)
        c.onKey("1")
        assertEquals(listOf("0", "1"), host.committed)
    }

    @Test
    fun `clearAll 清空组合`() {
        val (c, _) = controller()
        for (d in "6447") c.onKey(d.toString())
        assertTrue(c.buffer.isNotEmpty())
        c.clearAll()
        assertTrue(c.buffer.isEmpty())
    }

    @Test
    fun `候选变化触发振动（每次按键）`() {
        val (c, host) = controller()
        c.onKey("6")
        assertTrue("按键应振动", host.vibrations > 0)
    }

    // ---- 光标控制面板（工具栏 `‹I›`） ----

    @Test
    fun `光标开关 toggle 面板；进入清空拼音组合并复位选择历史态`() {
        val (c, _) = controller()
        c.onKey("6")
        assertTrue(c.buffer.isNotEmpty())
        c.toggleCursorSelect() // 先有残留选择态
        c.toggleCursorPanel()
        assertTrue(c.cursorPanelOpen)
        assertTrue("进入面板应清空拼音组合", c.buffer.isEmpty())
        assertTrue("进入面板应复位选择模式", !c.cursorSelecting)
        c.toggleCursorPanel()
        assertTrue(!c.cursorPanelOpen)
    }

    @Test
    fun `开始选择 toggle；方向键移动带不带选择标志`() {
        val (c, host) = controller()
        c.toggleCursorSelect()
        assertTrue(c.cursorSelecting)
        c.cursorMove(CursorDir.Left)
        assertEquals(listOf(CursorDir.Left to true), host.cursorMoves)
        c.toggleCursorSelect()
        assertTrue(!c.cursorSelecting)
        c.cursorMove(CursorDir.Right)
        assertEquals(CursorDir.Right to false, host.cursorMoves.last())
    }

    @Test
    fun `行首行尾全选粘贴转发宿主`() {
        val (c, host) = controller()
        c.cursorHome(); c.cursorEnd(); c.cursorSelectAll(); c.cursorPaste(); c.cursorBackspace()
        assertEquals(1, host.homes)
        assertEquals(1, host.ends)
        assertEquals(1, host.selectAlls)
        assertEquals(1, host.pastes)
        assertEquals(1, host.backspaces)
    }

    @Test
    fun `复制结果入剪贴板历史（去重置顶）；点历史条粘贴该文本`() {
        val (c, host) = controller()
        host.copied = "甲"
        c.cursorCopy()
        host.copied = "乙"
        c.cursorCopy()
        assertEquals(listOf("乙", "甲"), c.clipHistory)
        host.copied = "甲" // 再复制甲 → 去重置顶（非追加重复）
        c.cursorCopy()
        assertEquals(listOf("甲", "乙"), c.clipHistory)
        c.cursorPasteHistory("乙")
        assertEquals(listOf("乙"), host.pastedTexts)
    }

    @Test
    fun `复制为空不入历史；剪贴板按钮 toggle 历史行`() {
        val (c, host) = controller()
        host.copied = null
        c.cursorCopy()
        assertTrue(c.clipHistory.isEmpty())
        host.copied = ""
        c.cursorCopy()
        assertTrue(c.clipHistory.isEmpty())
        assertTrue(!c.clipHistoryOpen)
        c.toggleClipHistory()
        assertTrue(c.clipHistoryOpen)
        c.closeClipHistory()
        assertTrue(!c.clipHistoryOpen)
    }
}
