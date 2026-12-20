// DecoderTest.kt — 从状态推导候选 + 前缀兜底 + 词频学习 + 词边界封口（移植 web test/decoder.test.ts）。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class DecoderTest {
    companion object {
        private lateinit var decoder: Decoder
        private lateinit var scheme: Scheme

        @BeforeClass
        @JvmStatic
        fun setup() {
            scheme = TestData.scheme()
            decoder = createDecoder(TestData.lexicon(), scheme)
        }
    }

    /** 用纯 el 转移构建状态（digits 逐键 + 可选的 picks），返回 El[]（供 decoder 推导候选）。 */
    private fun typed(digits: String, picks: List<Pick>? = null): List<El> {
        var elts: List<El> = emptyList()
        for (d in digits) elts = keyElts(scheme, elts, d.toString())
        if (picks != null) {
            for (p in picks) {
                elts = if (p.hanzi == null) pickElts(scheme, elts, p.syl)
                else pickWordElts(scheme, elts, listOf(p.syl), p.hanzi)
            }
        }
        return elts
    }

    @Test
    fun `644 → 你好居首（码前缀兜底，longer 直接上屏）`() {
        val cands = candidates(typed("644"), decoder, emptyMap())
        assertTrue(cands.isNotEmpty())
        assertEquals("你好", cands[0].text)
    }

    @Test
    fun `644 → 你好居首（部分音节组带 syls），1 音节组（你·米）也在候选`() {
        val cands = candidates(typed("644"), decoder, emptyMap())
        assertEquals("你好", cands[0].text)
        assertTrue(cands[0].syls.isNotEmpty()) // 部分音节组：词读音数据在，但尾槽半音节确认必失败
        val texts = cands.map { it.text }
        assertTrue(texts.contains("你")) // k=1 组（码 64 单字）未被长组挤掉
        assertTrue(texts.contains("米"))
        assertTrue(!texts.contains("迷糊睡")) // 3 音节 > n=2 → 按「候选长度 ≤ n」滤掉
    }

    @Test
    fun `按 6（n=1 不完整尾）→ 只出 1 音节词，不漏出 牡丹江市(4音节)·木渎古镇`() {
        val cands = candidates(typed("6"), decoder, emptyMap())
        assertTrue(cands.isNotEmpty())
        val texts = cands.map { it.text }
        assertTrue(texts.contains("没")) // 码 60（mei/mu…）单字
        assertTrue(!texts.contains("牡丹江市")) // 4 音节 > n=1
        assertTrue(!texts.contains("木渎古镇")) // 4 音节 > n=1
    }

    @Test
    fun `35 → 精确命中 放 但 产 常 当 单 方 长 反 房 场 返（B 行为不掺前缀）`() {
        val cands = candidates(typed("35"), decoder, emptyMap())
        assertEquals(
            listOf("放", "但", "产", "常", "当", "单", "方", "长", "反", "房", "场", "返"),
            cands.take(12).map { it.text },
        )
    }

    @Test
    fun `35 左列选 chang → 长 保留且读音为 chang（数据修复后行 syls=chang）`() {
        val elts = typed("35", listOf(Pick("35", "chang")))
        val cands = candidates(elts, decoder, emptyMap())
        assertTrue(cands.any { it.text == "长" })
        val chang = cands.first { it.text == "长" }
        assertEquals(listOf("chang"), chang.syls)
        // 点选长 → 可确认上屏（ConfirmSyl chang 校验通过）
        val picked = pickWordElts(scheme, elts, chang.syls, chang.text)
        assertEquals(listOf(Pick("35", "chang", "长")), picks(picked))
        // 85（zhang）组仍按 zhang 命中长（同词多音，各行自带读音）
        val zhang = candidates(typed("85", listOf(Pick("85", "zhang"))), decoder, emptyMap())
        assertEquals(listOf("zhang"), zhang.first { it.text == "长" }.syls)
    }

    @Test
    fun `3535 精确命中：常常 房产 防范 …`() {
        val cands = candidates(typed("3535"), decoder, emptyMap())
        assertEquals("常常", cands[0].text)
        val texts = cands.take(12).map { it.text }
        assertTrue(texts.contains("房产"))
        assertTrue(texts.contains("防范"))
    }

    @Test
    fun `词频学习：上屏房产后重输 3535 → 房产置顶`() {
        val userCounts = bumpCounts(emptyMap(), "房产")
        val cands = candidates(typed("3535"), decoder, userCounts)
        assertEquals("房产", cands[0].text)
    }

    @Test
    fun `左列选 ni（confirmSyl）→ 候选按音节数分组：2音节组(你好·你管…)+1音节组(你·尼·拟…)，不含 米糕·好`() {
        val cands = candidates(typed("6447", listOf(Pick("64", "ni"))), decoder, emptyMap())
        val texts = cands.map { it.text }
        assertEquals("你好", cands[0].text)
        assertEquals(listOf("ni", "hao"), cands[0].syls)
        assertTrue(texts.contains("你管")) // 2 音节组：ni.guan（词码 6447）
        assertTrue(texts.contains("你")) // 1 音节组：词码 64
        assertTrue(texts.contains("拟"))
        assertTrue(!texts.contains("米糕")) // mi 前缀 → 被 ni 过滤
        assertTrue(!texts.contains("迷幻"))
        assertTrue(!texts.contains("好")) // confirmSyl 参与推导，rest 47 不独立成词
        assertTrue(!texts.contains("搞"))
        // 分组序：2 音节组全在 1 音节组前
        val two = cands.indexOfFirst { it.syls.size == 2 }
        val one = cands.indexOfFirst { it.syls.size == 1 }
        assertTrue(one > two)
    }

    @Test
    fun `左列选 ha（confirmSyl）→ 候选以 ha 开头：哈哈·蛤蛤·哈·蛤`() {
        val cands = candidates(typed("424299", listOf(Pick("42", "ha"))), decoder, emptyMap())
        val texts = cands.take(200).map { it.text }
        assertTrue(texts.contains("哈哈")) // prefix：词码 4242（ha ha）
        assertTrue(texts.contains("蛤"))
        assertTrue(texts.contains("哈"))
        assertTrue(cands.all { (it.syls.firstOrNull() ?: "") == "ha" }) // 全部 ha 开头
    }

    @Test
    fun `定字（你，confirmChar）后 → rest=47 独立成词：含好 不含你好·米糕（词边界封口）`() {
        val cands = candidates(typed("6447", listOf(Pick("64", "ni", "你"))), decoder, emptyMap())
        val texts = cands.take(200).map { it.text }
        assertTrue(texts.contains("好"))
        assertTrue(!texts.contains("米糕")) // mi gao 是 64 词，非 rest 47
        assertTrue(!texts.contains("你好")) // 你好是整词 6447，rest=47 起新词后不再出现
        assertTrue(cands[0].syls.isNotEmpty()) // rest 独立成词，可确认
    }

    @Test
    fun `无 picks → 不过滤（6447 含迷幻）`() {
        val cands = candidates(typed("6447"), decoder, emptyMap())
        val texts = cands.take(200).map { it.text }
        assertTrue(texts.contains("迷幻"))
    }

    @Test
    fun `空码 → 空候选`() {
        assertEquals(emptyList<Cand>(), candidates(emptyList(), decoder, emptyMap()))
    }

    @Test
    fun `0 码候选：20 → bei·bu 词（北·不·杯…）`() {
        val cands = candidates(typed("20"), decoder, emptyMap())
        assertTrue(cands.isNotEmpty())
        assertEquals("不", cands[0].text)
    }

    @Test
    fun `6447 含 1 音节组候选「你」（可确认 syls=ni），2 音节组居首`() {
        val cands = candidates(typed("6447"), decoder, emptyMap())
        val ni = cands.firstOrNull { it.text == "你" }
        assertTrue(ni != null)
        assertEquals(listOf("ni"), ni!!.syls)
        // 完整 2 音节组在前（首候选你好）
        assertEquals("你好", cands[0].text)
        assertEquals(listOf("ni", "hao"), cands[0].syls)
    }

    @Test
    fun `643361948 无完整匹配 → 音节数降序分组：你的名字·你的命·你的·你`() {
        val cands = candidates(typed("643361948"), decoder, emptyMap())
        // 音节数降序分组：你的名字(4) → 你的命(3) → 你的(2) → 你(1)
        val idx = { w: String -> cands.indexOfFirst { it.text == w } }
        assertTrue(idx("你的名字") >= 0)
        assertTrue(idx("你的命") > idx("你的名字"))
        assertTrue(idx("你的") > idx("你的命"))
        assertTrue(idx("你") > idx("你的"))
        // 全部候选带 syls（部分音节组也带，pickWord 确认失败 → 直接上屏兜底）
        assertTrue(cands.all { it.syls.isNotEmpty() })
    }

    @Test
    fun `rest 独立成词兜底：6468 + 选 nie(捏) → rest=68 的词`() {
        val cands = candidates(typed("6468", listOf(Pick("64", "nie", "捏"))), decoder, emptyMap())
        assertTrue(cands.isNotEmpty())
        assertEquals("能", cands[0].text) // 68 码词频最高
        assertEquals(1, cands[0].syls.size)
    }

    @Test
    fun `词边界封口：6447 确认「迷」后候选只从 rest=47 出，不再有 米糕（mi gao）`() {
        val cands = candidates(typed("6447", listOf(Pick("64", "mi", "迷"))), decoder, emptyMap())
        assertTrue(cands.none { it.text == "米糕" })
        assertTrue(cands.any { it.text == "好" })
        assertTrue(cands.any { it.text == "欢" })
    }

    @Test
    fun `6 无 pin 对照：米(mi)、你(ni) 都在；6+n → 只出 n 声母（有你无米）`() {
        val off = candidates(typed("6"), decoder, emptyMap()).map { it.text }
        assertTrue(off.contains("你"))
        assertTrue(off.contains("米"))
        // pinInit(n)：digit → confirmDigit
        var elts: List<El> = keyElts(scheme, emptyList(), "6")
        elts = pinInitElts(scheme, elts, "n")
        val texts = candidates(elts, decoder, emptyMap()).map { it.text }
        assertTrue(texts.contains("你")) // ni 声母 n
        assertTrue(!texts.contains("米")) // mi 声母 m 被 pin 过滤
    }

    @Test
    fun `6+n → 按 4 成 semiSyl(64,n)：64 候选只出 n 声母词（有你无米）`() {
        var elts: List<El> = keyElts(scheme, emptyList(), "6")
        elts = pinInitElts(scheme, elts, "n")
        elts = keyElts(scheme, elts, "4")
        val texts = candidates(elts, decoder, emptyMap()).map { it.text }
        assertTrue(texts.contains("你")) // ni 声母 n
        assertTrue(!texts.contains("米")) // mi 声母 m 被过滤
    }
}
