// NineKeyControllerTest.kt — 九键状态闭环单测（UI 层；对应 web NineKeys 交互行为）。
//   真实 assets（lexicon/syllables/assoc）+ fake host/store；Compose mutableStateOf 在 JVM 可读。
//   会话状态（es/撤销栈/重排/上文）由 Harness 显式持有（模拟面板 remember(session)），controller 不持有。
package com.xna.lattice.ui

import androidx.compose.runtime.mutableStateOf
import com.xna.lattice.core.El
import com.xna.lattice.core.Engine
import com.xna.lattice.core.UserCounts
import com.xna.lattice.core.bufferText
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

    /** 会话状态模拟：es/撤销栈/重排/上文（同面板 remember(session) 持有并显式传入 controller）。 */
    class Harness(val c: NineKeyController) {
        val es = mutableStateOf(c.initialEs())
        val undo = mutableListOf<List<El>>()
        val rerank = mutableStateOf<NineKeyController.RerankCache?>(null)
        val editor = mutableStateOf("")
        val state: Engine get() = es.value
        val buffer: String get() = bufferText(es.value)
        fun onKey(d: String) = c.onKey(es, undo, rerank, editor, d)
        fun commitAt(i: Int) = c.commitAt(es, undo, rerank, editor, i)
        fun backspace() = c.backspace(es, undo, rerank, editor)
        fun space() = c.space(es, undo, rerank, editor)
        fun confirmPinyin() = c.confirmPinyin(es, undo, rerank, editor)
        fun symbol(ch: String) = c.symbol(es, undo, rerank, editor, ch)
        fun commitAssoc(w: String) = c.commitAssoc(es, undo, rerank, editor, w)
        fun clearAll() = c.clearAll(es, undo, rerank, editor)
    }

    private fun controller(): Pair<Harness, FakeHost> {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val decoder = createDecoder(lexicon, scheme)
        val host = FakeHost()
        return Harness(NineKeyController(scheme, decoder, assoc, host, FakeStore())) to host
    }

    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }

    @Test
    fun `键入 6447 出候选；点你好 → 上屏你好并出联想、清组合`() {
        val (h, host) = controller()
        for (d in "6447") h.onKey(d.toString())
        assertEquals("6447", h.buffer)
        assertTrue(h.state.cands.isNotEmpty())
        val idx = h.state.cands.indexOfFirst { it.text == "你好" }
        assertTrue("候选应含你好: ${h.state.cands.take(5).map { it.text }}", idx >= 0)
        val src = h.commitAt(idx)
        assertEquals(listOf("你好"), host.committed)
        assertTrue(h.buffer.isEmpty())
        // 真实 assoc.tsv 无「你好」键 → 联想为空；候选源作为返回值交给 Panel，controller 不持有
        assertTrue("你好无 assoc 词条 → 联想为空", src == null)
    }

    @Test
    fun `键入后 backspace 逐级撤销组合（外部快照栈）`() {
        val (h, _) = controller()
        h.onKey("6"); h.onKey("4")
        assertEquals("64", h.buffer)
        h.backspace()
        assertEquals("6", h.buffer)
        h.backspace()
        assertEquals("", h.buffer)
    }

    @Test
    fun `空缓冲 backspace → 宿主退格（删上屏字符）`() {
        val (h, host) = controller()
        h.backspace()
        assertEquals(1, host.backspaces)
    }

    @Test
    fun `空缓冲 space → 上屏空格`() {
        val (h, host) = controller()
        h.space()
        assertEquals(listOf(" "), host.committed)
    }

    @Test
    fun `有候选 space → 上屏首位候选`() {
        val (h, host) = controller()
        for (d in "6447") h.onKey(d.toString())
        h.space()
        assertEquals(listOf("你好"), host.committed)
    }

    @Test
    fun `confirmPinyin 上屏拼音串（6447 → nihao）并清组合`() {
        val (h, host) = controller()
        for (d in "6447") h.onKey(d.toString())
        h.confirmPinyin()
        assertEquals(listOf("nihao"), host.committed)
        assertTrue(h.buffer.isEmpty())
    }

    @Test
    fun `symbol 有缓冲 → 先上屏候选再上屏符号`() {
        val (h, host) = controller()
        for (d in "6447") h.onKey(d.toString())
        h.symbol("，")
        assertEquals(listOf("你好", "，"), host.committed)
        assertTrue(h.buffer.isEmpty())
    }

    @Test
    fun `commitAssoc 上屏联想词并计用户词频·链式联想`() {
        val (h, host) = controller()
        val src = h.commitAssoc("我们")
        assertEquals(listOf("我们"), host.committed)
        assertEquals(1, h.state.userCounts["我们"])
        assertTrue("我们 有 assoc 词条 → 联想非空", src is CandSource.Assoc)
    }

    @Test
    fun `空缓冲按 0·1 直接上屏`() {
        val (h, host) = controller()
        h.onKey("0")
        assertEquals(listOf("0"), host.committed)
        h.onKey("1")
        assertEquals(listOf("0", "1"), host.committed)
    }

    @Test
    fun `clearAll 清空组合`() {
        val (h, _) = controller()
        for (d in "6447") h.onKey(d.toString())
        assertTrue(h.buffer.isNotEmpty())
        h.clearAll()
        assertTrue(h.buffer.isEmpty())
    }

    @Test
    fun `控制器纯逻辑：按键不直接触发反馈（反馈归组件 KeyFeedback）`() {
        val (h, host) = controller()
        h.onKey("6")
        assertEquals("反馈应由组件层（KeyFeedback）统一触发，控制器不再直接振动", 0, host.vibrations)
    }

    // ---- 光标控制面板（工具栏 `‹I›`） ----

    @Test
    fun `光标面板离开：只复位选择态（组合随面板卸载清空，不在此清）`() {
        val (h, _) = controller()
        h.onKey("6")
        assertTrue(h.buffer.isNotEmpty())
        h.c.cursor.toggleSelect() // 先有残留选择态
        h.c.resetCursorPanel()
        // 行为调整：resetCursorPanel 不再清组合（状态归九键面板，面板卸载自然清空）；只复位选择模式
        assertTrue("组合保留到面板卸载", h.buffer.isNotEmpty())
        assertTrue("复位应复位选择模式", !h.c.cursor.cursorSelecting)
    }

    @Test
    fun `开始选择 toggle；方向键移动带不带选择标志`() {
        val (h, host) = controller()
        h.c.cursor.toggleSelect()
        assertTrue(h.c.cursor.cursorSelecting)
        h.c.cursor.move(CursorDir.Left)
        assertEquals(listOf(CursorDir.Left to true), host.cursorMoves)
        h.c.cursor.toggleSelect()
        assertTrue(!h.c.cursor.cursorSelecting)
        h.c.cursor.move(CursorDir.Right)
        assertEquals(CursorDir.Right to false, host.cursorMoves.last())
    }

    @Test
    fun `行首行尾全选粘贴转发宿主`() {
        val (h, host) = controller()
        h.c.cursor.home(); h.c.cursor.end(); h.c.cursor.selectAll(); h.c.cursor.paste(); h.c.cursor.backspace()
        assertEquals(1, host.homes)
        assertEquals(1, host.ends)
        assertEquals(1, host.selectAlls)
        assertEquals(1, host.pastes)
        assertEquals(1, host.backspaces)
    }

    @Test
    fun `复制走 host 写系统剪贴板（历史由 ClipboardStore 经系统监听收录）`() {
        val (h, host) = controller()
        host.copied = "甲"
        h.c.cursor.copy()
        assertEquals("甲", host.copyCalls.lastOrNull())
    }

    @Test
    fun `学词组：分两段确认 你看看你 → 记入用户词库并再次输入成候选`() {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val assoc = createAssoc(read("assoc.tsv"))
        val host = FakeHost()
        val store = FakeStore()
        val h = Harness(NineKeyController(scheme, createDecoder(lexicon, scheme), assoc, host, store))
        // 按 64555564（ni kan kan ni）
        for (d in "64555564") h.onKey(d.toString())
        val i1 = h.state.cands.indexOfFirst { it.text == "你看看" }
        assertTrue("候选应含你看看", i1 >= 0)
        h.commitAt(i1) // 确认前 3 音节（ni kan kan）
        val i2 = h.state.cands.indexOfFirst { it.text == "你" }
        assertTrue("剩余候选应含你", i2 >= 0)
        h.commitAt(i2) // 确认末音节（ni）→ 全确认
        // 整段「你看看你」一次上屏 + 用户词库存该词组
        assertEquals(listOf("你看看你"), host.committed)
        assertTrue("用户词库应记录你看看你: ${store.userLexicon}", store.userLexicon.contains("你看看你"))
        // 再次输入同键序 → 候选含「你看看你」（用户词库并入词典）
        for (d in "64555564") h.onKey(d.toString())
        val i3 = h.state.cands.indexOfFirst { it.text == "你看看你" }
        assertTrue("再次输入候选应含你看看你: ${h.state.cands.take(6).map { it.text }}", i3 >= 0)
    }

    @Test
    fun `restDisplay 首候选为输入前缀时顶栏读音随候选`() {
        val scheme = TestData.scheme()
        val lexicon = TestData.lexicon()
        val h = Harness(NineKeyController(scheme, createDecoder(lexicon, scheme), createAssoc(read("assoc.tsv")), FakeHost(), FakeStore()))
        for (d in "64555564") h.onKey(d.toString())
        // 前置：首候选「你看看」(ni kan kan) 是输入 64555564 的前缀（未覆盖尾码 64）
        assertEquals("你看看", h.state.cands[0].text)
        // 修复前回退 partialDisplay 得 mi kan kan mi（mi≠ni）；修复后随候选读音 + 尾码默认
        assertEquals("ni kan kan mi", restDisplay(h.state, scheme))
    }

    @Test
    fun `邮箱候选由面板渲染期派生：@ → Email，其它字符 → 空；上屏只走 host`() {
        assertEquals(EMAIL_SUFFIXES, (emailSourceOf("@") as? CandSource.Email)?.suffixes)
        assertTrue(emailSourceOf("a") == null)
        assertTrue(emailSourceOf("gmail.com") == null)
        val (h, host) = controller()
        h.c.commitAscii("@")
        h.c.commitAscii("gmail.com") // 点域名：直接上屏（域名不以 @ 结尾）
        assertEquals(listOf("@", "gmail.com"), host.committed)
    }
}
