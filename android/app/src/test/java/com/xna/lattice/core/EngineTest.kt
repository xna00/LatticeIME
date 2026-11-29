// EngineTest.kt — Engine 集成（key/pick/退格/上屏/清空；全确认自动上屏）。移植 web test/engine.test.ts。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class EngineTest {
    companion object {
        private lateinit var scheme: Scheme
        private lateinit var lexicon: Lexicon

        @BeforeClass
        @JvmStatic
        fun setup() {
            scheme = TestData.scheme()
            lexicon = TestData.lexicon()
        }
    }

    /** Engine 壳：状态 + dispatch + 外部撤销栈（模拟 NineKeys 的 UI 撤销）+ 上屏收集。 */
    private class Harness(scheme: Scheme, lexicon: Lexicon) {
        private val eng = createEngine(scheme, createDecoder(lexicon, scheme))
        var es: Engine = eng.empty(emptyMap())
            private set
        private var undoStack: MutableList<List<El>> = mutableListOf()
        val committed = mutableListOf<String>()

        fun dispatch(a: EngineAction): Boolean {
            val before = es
            val r = es.reduce(a)
            if (r.elts !== es.elts) undoStack.add(es.elts) // 候选集变 → 压撤销栈
            val auto = commitText(r)
            if (auto != null) {
                committed.add(auto)
                undoStack = mutableListOf() // 上屏 → 清组合级撤销
                es = r.clear().withCounts(bumpCounts(r.userCounts, auto))
            } else {
                es = r
            }
            return es !== before
        }

        fun backspace(): Boolean {
            val prev = undoStack.removeLastOrNull() ?: return false
            es = es.restore(prev)
            return true
        }

        fun commit(i: Int) {
            val c = es.cands.getOrNull(i) ?: return
            dispatch(EngineAction.PickWord(c.syls, c.text))
        }

        fun onKey(d: String) = dispatch(EngineAction.Key(d))
        fun pick(syl: String) = dispatch(EngineAction.Pick(syl))
        fun pinInit(init: String) = dispatch(EngineAction.PinInit(init))
        fun buffer() = bufferText(es)
        fun chunk() = engineCurrentChunk(es)
        fun init() = engineCurrentInit(es)
        fun picks() = enginePicks(es)
        fun rest() = engineRest(es)
        fun cands() = es.cands
    }

    private fun fresh() = Harness(scheme, lexicon)

    @Test
    fun `onKey 6447 → buffer，pick ni 推进（confirmSyl 选定音节，参与推导）`() {
        val e = fresh()
        for (d in "6447") e.onKey(d.toString())
        assertEquals("6447", e.buffer())
        assertEquals("64", e.chunk())
        assertTrue(e.pick("ni"))
        assertEquals(listOf(Pick("64", "ni")), e.picks()) // 无汉字
        assertEquals("47", e.rest())
        assertEquals("你好", e.cands()[0].text) // 候选以 ni 开头
    }

    @Test
    fun `commit 上屏候选词并清组合（longer 候选直接上屏）`() {
        val e = fresh()
        for (d in "644") e.onKey(d.toString())
        val cands = e.cands()
        assertTrue(cands.isNotEmpty())
        e.commit(0) // 644 无精确 → 你好(longer) 直接上屏（effect）
        assertEquals(listOf(cands[0].text), e.committed)
        assertEquals("", e.buffer())
        assertEquals(emptyList<Pick>(), e.picks())
    }

    @Test
    fun `backspace 撤销组合动作，空则 false（删上屏字符）`() {
        val e = fresh()
        e.onKey("6")
        assertTrue(e.backspace())
        assertFalse(e.backspace())
    }

    @Test
    fun `pick 非法 → false 且状态不变`() {
        val e = fresh()
        for (d in "64") e.onKey(d.toString())
        assertFalse(e.pick("hao"))
        assertEquals(emptyList<Pick>(), e.picks())
        assertEquals("64", e.buffer())
    }

    @Test
    fun `commit 前缀候选 → 确认词音节（不上屏），剩余码保留、不清空`() {
        val e = fresh()
        for (d in "643361948") e.onKey(d.toString())
        val cands = e.cands()
        val ni = cands.indexOfFirst { it.text == "你的名字" }
        assertTrue(ni >= 0)
        e.commit(ni)
        assertEquals(emptyList<String>(), e.committed) // 未上屏
        assertEquals("643361948", e.buffer()) // 组合未清
        assertEquals("8", e.rest()) // 剩余保留
        assertEquals(
            listOf(
                Pick("64", "ni", "你"),
                Pick("33", "de", "的"),
                Pick("61", "ming", "名"),
                Pick("94", "zi", "字"),
            ),
            e.picks(),
        )
    }

    @Test
    fun `exact-full 候选点击 → 全部确认 → 自动上屏（effect）`() {
        val e = fresh()
        for (d in "6447") e.onKey(d.toString())
        val cands = e.cands()
        assertEquals("你好", cands[0].text) // 完整 2 音节组
        assertEquals(listOf("ni", "hao"), cands[0].syls)
        e.commit(0) // pickWord + 自动上屏（effect）
        assertEquals(listOf("你好"), e.committed)
        assertEquals("", e.buffer())
        assertEquals(emptyList<Pick>(), e.picks())
    }

    @Test
    fun `左列点 ni → 候选按音节数分组（2音节组·1音节组）→ 点你（1音节组）→ 点好 → 自动上屏「你好」`() {
        val e = fresh()
        for (d in "6447") e.onKey(d.toString())
        assertTrue(e.pick("ni")) // confirmSyl 选定 ni，参与推导
        val cands = e.cands()
        assertEquals("你好", cands[0].text)
        assertEquals(listOf("ni", "hao"), cands[0].syls)
        val ni = cands.indexOfFirst { it.text == "你" }
        assertTrue(ni >= 0)
        e.commit(ni) // 点你 → pickWord 确认 ni=你
        assertEquals(listOf(Pick("64", "ni", "你")), e.picks())
        val after = e.cands()
        assertEquals("好", after[0].text) // confirmChar 封口 → rest=47 独立成词
        assertTrue(after[0].syls.isNotEmpty())
        e.commit(0) // 点好 → pickWord → 自动上屏
        assertEquals(listOf("你好"), e.committed)
    }

    @Test
    fun `rest 独立成词兜底：6468 选 nie（confirmSyl）→ 候选=nie 单字 → 点捏（定字）→ rest=68 → 点能 → 自动上屏「捏能」`() {
        val e = fresh()
        for (d in "6468") e.onKey(d.toString())
        assertTrue(e.pick("nie")) // 左列选 nie，选定音节
        val chars = e.cands()
        assertEquals("捏", chars[0].text) // nie 单字（1 音节组）
        assertEquals(listOf("nie"), chars[0].syls)
        e.commit(0) // 点捏 → pickWord([nie],捏) → confirmChar
        assertEquals(listOf(Pick("64", "nie", "捏")), e.picks())
        val cands = e.cands()
        assertEquals("能", cands[0].text) // 68 码词频最高
        assertTrue(cands[0].syls.isNotEmpty())
        e.commit(0) // 能 完整组 → 确认 → 自动上屏
        assertEquals(listOf("捏能"), e.committed)
        assertEquals("", e.buffer())
    }

    @Test
    fun `partial 尾候选点击：648 点「你这」→ 末槽 digit 补全 → 自动上屏「你这」`() {
        val e = fresh()
        for (d in "648") e.onKey(d.toString())
        val idx = e.cands().indexOfFirst { it.text == "你这" }
        assertTrue(idx >= 0)
        e.commit(idx)
        assertEquals(listOf("你这"), e.committed)
        assertEquals("", e.buffer())
    }

    @Test
    fun `用户场景：你的名字 + 84（是）→ 自动上屏「你的名字是」`() {
        val e = fresh()
        for (d in "643361948") e.onKey(d.toString())
        val zi = e.cands().indexOfFirst { it.text == "你的名字" }
        assertTrue(zi >= 0)
        e.commit(zi) // prefix 确认音节
        e.onKey("4") // rest 8→84 = shi
        val cands = e.cands()
        assertEquals("是", cands[0].text)
        assertTrue(cands[0].syls.isNotEmpty())
        e.commit(0) // 是 exact-full → 确认 → 自动上屏
        assertEquals(listOf("你的名字是"), e.committed)
    }

    @Test
    fun `词边界封口 engine：6447 点「迷」→ 候选无 米糕 有 好·欢 → 点欢自动上屏「迷欢」`() {
        val e = fresh()
        for (d in "6447") e.onKey(d.toString())
        val idx = e.cands().indexOfFirst { it.text == "迷" }
        assertTrue(idx >= 0)
        e.commit(idx) // 确认 迷，词边界封口
        val cands = e.cands()
        assertTrue(cands.none { it.text == "米糕" }) // 不再续 mi gao
        val huan = cands.indexOfFirst { it.text == "欢" }
        assertTrue(huan >= 0)
        e.commit(huan) // 欢 exact-full → 确认 → 自动上屏
        assertEquals(listOf("迷欢"), e.committed) // 迷 + 欢
    }

    @Test
    fun `多音字前缀候选：336194 点「得」（word_syls 高频词条=de，与归档码 33 一致）可选中`() {
        val e = fresh()
        for (d in "336194") e.onKey(d.toString())
        val idx = e.cands().indexOfFirst { it.text == "得" }
        assertTrue(idx >= 0)
        e.commit(idx) // prefix 确认音节，不上屏
        assertEquals(listOf(Pick("33", "de", "得")), e.picks())
        assertEquals("6194", e.rest())
        assertTrue(e.cands().isNotEmpty()) // 剩余码出候选（名字…）
        assertEquals(emptyList<String>(), e.committed)
    }

    @Test
    fun `声母 pin：6 → pinInit(n) 收窄候选（有你无米）→ 按 4 成 semiSyl 仍收窄`() {
        val e = fresh()
        e.onKey("6")
        assertTrue(e.cands().map { it.text }.contains("米")) // 未 pin 有米
        assertTrue(e.pinInit("n"))
        var texts = e.cands().map { it.text }
        assertTrue(texts.contains("你"))
        assertTrue(!texts.contains("米")) // pin n 过滤米
        assertNull(e.chunk()) // 仍半音节
        e.onKey("4")
        assertEquals("64", e.chunk()) // 合并成 semiSyl(64,n)
        assertEquals("n", e.init())
        texts = e.cands().map { it.text }
        assertTrue(texts.contains("你"))
        assertTrue(!texts.contains("米"))
    }
}
