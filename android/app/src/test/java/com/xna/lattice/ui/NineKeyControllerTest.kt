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

    class FakeHost : CursorHost {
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
        val copyCalls = mutableListOf<String?>()
        val pastedTexts = mutableListOf<String>()
        override fun commitText(text: String) { committed.add(text) }
        override fun backspaceChar() { backspaces++ }
        override fun vibrate() { vibrations++ }
        override fun contextText(): String = context
        override fun cursorMove(dir: CursorDir, extend: Boolean) { cursorMoves.add(dir to extend) }
        override fun cursorHome() { homes++ }
        override fun cursorEnd() { ends++ }
        override fun cursorSelectAll() { selectAlls++ }
        override fun cursorCopy(): String? { copyCalls.add(copied); return copied }
        override fun cursorPaste() { pastes++ }
        override fun cursorPasteText(text: String) { pastedTexts.add(text) }
    }

    class FakeStore : UserStore {
        var counts: UserCounts = emptyMap()
        var userLexicon: String = ""
        override fun loadCounts(): UserCounts = counts
        override fun saveCounts(counts: UserCounts) { this.counts = counts }
        override fun loadUserLexicon(): String = userLexicon
        override fun saveUserLexicon(tsv: String) { userLexicon = tsv }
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
    fun `光标面板复位：清空拼音组合并复位选择态`() {
        val (c, _) = controller()
        c.onKey("6")
        assertTrue(c.buffer.isNotEmpty())
        c.cursor.toggleSelect() // 先有残留选择态
        c.resetCursorPanel()
        assertTrue("复位应清空拼音组合", c.buffer.isEmpty())
        assertTrue("复位应复位选择模式", !c.cursor.cursorSelecting)
    }

    @Test
    fun `开始选择 toggle；方向键移动带不带选择标志`() {
        val (c, host) = controller()
        c.cursor.toggleSelect()
        assertTrue(c.cursor.cursorSelecting)
        c.cursor.move(CursorDir.Left)
        assertEquals(listOf(CursorDir.Left to true), host.cursorMoves)
        c.cursor.toggleSelect()
        assertTrue(!c.cursor.cursorSelecting)
        c.cursor.move(CursorDir.Right)
        assertEquals(CursorDir.Right to false, host.cursorMoves.last())
    }

    @Test
    fun `行首行尾全选粘贴转发宿主`() {
        val (c, host) = controller()
        c.cursor.home(); c.cursor.end(); c.cursor.selectAll(); c.cursor.paste(); c.cursor.backspace()
        assertEquals(1, host.homes)
        assertEquals(1, host.ends)
        assertEquals(1, host.selectAlls)
        assertEquals(1, host.pastes)
        assertEquals(1, host.backspaces)
    }

    @Test
    fun `复制走 host 写系统剪贴板（历史由 ClipboardStore 经系统监听收录）`() {
        val (c, host) = controller()
        host.copied = "甲"
        c.cursor.copy()
        assertEquals("甲", host.copyCalls.lastOrNull())
    }

    @Test
    fun `学词组：分两段确认 你看看你 → 记入用户词库并再次输入成候选`() {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val host = FakeHost()
        val store = FakeStore()
        val c = NineKeyController(scheme, createDecoder(lexicon, scheme), assoc, host, store)
        // 按 64555564（ni kan kan ni）
        for (d in "64555564") c.onKey(d.toString())
        val i1 = c.es.cands.indexOfFirst { it.text == "你看看" }
        assertTrue("候选应含你看看", i1 >= 0)
        c.commitAt(i1) // 确认前 3 音节（ni kan kan）
        val i2 = c.es.cands.indexOfFirst { it.text == "你" }
        assertTrue("剩余候选应含你", i2 >= 0)
        c.commitAt(i2) // 确认末音节（ni）→ 全确认
        // 整段「你看看你」一次上屏 + 用户词库存该词组
        assertEquals(listOf("你看看你"), host.committed)
        assertTrue("用户词库应记录你看看你: ${store.userLexicon}", store.userLexicon.contains("你看看你"))
        // 再次输入同键序 → 候选含「你看看你」（用户词库并入词典）
        for (d in "64555564") c.onKey(d.toString())
        val i3 = c.es.cands.indexOfFirst { it.text == "你看看你" }
        assertTrue("再次输入候选应含你看看你: ${c.es.cands.take(6).map { it.text }}", i3 >= 0)
    }

    @Test
    fun `restDisplay 首候选为输入前缀时顶栏读音随候选`() {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val c = NineKeyController(scheme, createDecoder(lexicon, scheme), createAssoc(read("assoc.tsv")), FakeHost(), FakeStore())
        for (d in "64555564") c.onKey(d.toString())
        // 前置：首候选「你看看」(ni kan kan) 是输入 64555564 的前缀（未覆盖尾码 64）
        assertEquals("你看看", c.es.cands[0].text)
        // 修复前回退 partialDisplay 得 mi kan kan mi（mi≠ni）；修复后随候选读音 + 尾码默认
        assertEquals("ni kan kan mi", restDisplay(c.es, scheme))
    }

    @Test
    fun `上屏 @ 出邮箱域名候选；其它字符清空；点域名上屏并清空`() {
        val (c, host) = controller()
        c.commitChar("@")
        assertEquals(EMAIL_SUFFIXES, c.emailSuggestions)
        assertEquals(listOf("@"), host.committed)
        // 继续输入 → 候选清空（不再纠缠）
        c.commitChar("a")
        assertTrue(c.emailSuggestions.isEmpty())
        // 清空顶栏候选（面板切换 / × / 退格共用）
        c.commitChar("@")
        assertTrue(c.emailSuggestions.isNotEmpty())
        c.clearTopBarSuggestions()
        assertTrue(c.emailSuggestions.isEmpty())
        // 点域名：直接上屏域名并清空候选（走 commitChar，域名不以 @ 结尾），不影响中文联想
        c.commitChar("@")
        c.commitChar("gmail.com")
        assertEquals("gmail.com", host.committed.last())
        assertTrue(c.emailSuggestions.isEmpty())
        assertTrue(c.suggestions.isEmpty())
    }
}
