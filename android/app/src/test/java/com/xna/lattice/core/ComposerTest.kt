// ComposerTest.kt — 音节选择状态机（纯 el 转移；digits + picks + 候选派生输入）。
//   移植 web test/composer.test.ts。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class ComposerTest {
    companion object {
        private lateinit var scheme: Scheme

        @BeforeClass
        @JvmStatic
        fun setup() {
            scheme = TestData.scheme()
        }
    }

    /** 纯 el 转移壳：elts + 动作（失败返回 false 且状态不变）。撤销/清空是 UI 层职责，不在此测。 */
    private class Harness(private val scheme: Scheme) {
        var elts: List<El> = emptyList()
            private set

        fun act(f: () -> List<El>): Boolean {
            val next = f()
            val ok = next !== elts
            elts = next
            return ok
        }

        fun key(d: String) = act { keyElts(scheme, elts, d) }
        fun pick(syl: String) = act { pickElts(scheme, elts, syl) }
        fun pinInit(init: String) = act { pinInitElts(scheme, elts, init) }
        fun pickWord(syls: List<String>, hanzi: String) = act { pickWordElts(scheme, elts, syls, hanzi) }
        fun digits() = digits(elts)
        fun picks() = picks(elts)
        fun rest() = rest(elts)
        fun chunk() = currentChunk(elts)
        fun init() = currentInit(elts)
        fun sealed() = sealed(elts)
    }

    private fun typed(input: String): Harness {
        val c = Harness(scheme)
        for (d in input) c.key(d.toString())
        return c
    }

    @Test
    fun `输入 6447 → digits·rest·currentChunk`() {
        val c = typed("6447")
        assertEquals("6447", c.digits())
        assertEquals(emptyList<Pick>(), c.picks())
        assertEquals("6447", c.rest())
        assertEquals("64", c.chunk())
    }

    @Test
    fun `选 ni → picks 推进，rest 变 47，currentChunk=47`() {
        val c = typed("6447")
        assertTrue(c.pick("ni"))
        assertEquals(listOf(Pick("64", "ni")), c.picks())
        assertEquals("47", c.rest())
        assertEquals("47", c.chunk())
    }

    @Test
    fun `选 ni+hao → 全部确认，rest 空`() {
        val c = typed("6447")
        c.pick("ni")
        c.pick("hao")
        assertEquals(listOf(Pick("64", "ni"), Pick("47", "hao")), c.picks())
        assertEquals("", c.rest())
    }

    @Test
    fun `用户例：64 选 ni 打 4（撤销是 UI 层职责，不再由 composer 测）`() {
        val c = typed("64")
        c.pick("ni")
        c.key("4")
        assertEquals("644", c.digits())
        assertEquals(listOf(Pick("64", "ni")), c.picks())
        assertEquals("4", c.rest()) // 尾 digit 未确认
    }

    @Test
    fun `选非法音节（码不符）→ false`() {
        val c = typed("64")
        assertFalse(c.pick("hao")) // hao 码=47 ≠ 64
    }

    @Test
    fun `选不存在的音节 → false`() {
        val c = typed("64")
        assertFalse(c.pick("zzz"))
    }

    @Test
    fun `部分码：644 选 ni 后 rest=4 无完整音节 → currentChunk null`() {
        val c = typed("644")
        assertEquals("64", c.chunk())
        c.pick("ni")
        assertNull(c.chunk())
    }

    @Test
    fun `单键码 6 无音节（m·n 已移除，全部音节 2 位）`() {
        val c = typed("6")
        assertNull(c.chunk())
        assertFalse(c.pick("m"))
        assertEquals(emptyList<Pick>(), c.picks())
    }

    @Test
    fun `非法键被忽略（非 0-9）`() {
        val c = typed("")
        c.key("a")
        c.key(" ")
        c.key(".")
        assertEquals("", c.digits())
    }

    @Test
    fun `0 是合法码：20·60 为完整音节码（bei·bu·ei… · mei·mu·nei…）`() {
        val c = typed("20")
        assertEquals("20", c.digits())
        assertEquals("20", c.chunk())
        assertTrue(c.pick("bei"))
        assertEquals(listOf(Pick("20", "bei")), c.picks())
        val d = typed("60")
        assertEquals("60", d.chunk())
        assertTrue(d.pick("nei"))
    }

    @Test
    fun `pickWord 确认词全部音节，剩余码保留（643361948 → 你的名字，余 8）`() {
        val c = typed("643361948")
        assertTrue(c.pickWord(listOf("ni", "de", "ming", "zi"), "你的名字"))
        assertEquals(
            listOf(
                Pick("64", "ni", "你"),
                Pick("33", "de", "的"),
                Pick("61", "ming", "名"),
                Pick("94", "zi", "字"),
            ),
            c.picks(),
        )
        assertEquals("8", c.rest()) // 剩余不完整尾
        assertEquals("643361948", c.digits()) // digits 不变
    }

    @Test
    fun `pickWord 词码等于 rest（完整候选）→ 确认全部音节（引擎据此自动上屏）`() {
        val c = typed("6447")
        assertTrue(c.pickWord(listOf("ni", "hao"), "你好"))
        assertEquals(listOf(Pick("64", "ni", "你"), Pick("47", "hao", "好")), c.picks())
        assertEquals("", c.rest())
    }

    @Test
    fun `pickWord partial 尾：648 点「你这」→ 末槽 digit(8) 补全为 confirmChar`() {
        val c = typed("648")
        assertTrue(c.pickWord(listOf("ni", "zhei"), "你这"))
        assertEquals(
            listOf(El.ConfirmChar("64", "ni", "你"), El.ConfirmChar("80", "zhei", "这")),
            c.elts,
        )
        assertEquals("", c.rest())
    }

    @Test
    fun `数组不变式：6447→syl64 syl47；13→d1 d3；6→d6；pickWord 后 confirmChar 序列；pick→confirmSyl→pickWord→confirmChar`() {
        assertEquals(listOf(El.Syl("64"), El.Syl("47")), typed("6447").elts)
        assertEquals(listOf(El.Digit("1"), El.Digit("3")), typed("13").elts)
        assertEquals(listOf(El.Digit("6")), typed("6").elts)
        val c = typed("643361948")
        c.pickWord(listOf("ni", "de", "ming", "zi"), "你的名字")
        assertEquals(
            listOf(
                El.ConfirmChar("64", "ni", "你"),
                El.ConfirmChar("33", "de", "的"),
                El.ConfirmChar("61", "ming", "名"),
                El.ConfirmChar("94", "zi", "字"),
                El.Digit("8"),
            ),
            c.elts,
        )
        assertTrue(c.sealed())
        // 左列点音节 → confirmSyl（选定音节，参与推导）；点「你好」→ pickWord 补字 + 确认
        val d = typed("6447")
        assertTrue(d.pick("ni"))
        assertEquals(listOf(El.ConfirmSyl("64", "ni"), El.Syl("47")), d.elts)
        assertTrue(d.pickWord(listOf("ni", "hao"), "你好"))
        assertEquals(
            listOf(El.ConfirmChar("64", "ni", "你"), El.ConfirmChar("47", "hao", "好")),
            d.elts,
        )
        assertTrue(d.sealed())
    }

    @Test
    fun `多音字：得 归档码 33（de）——word_syls 取高频词条读音（de，非旧 dei）`() {
        val c = typed("336194")
        assertTrue(c.pickWord(listOf("de"), "得"))
        assertEquals(listOf(Pick("33", "de", "得")), c.picks())
        assertEquals("6194", c.rest())
    }

    @Test
    fun `键长度上限 15`() {
        val c = typed("")
        repeat(16) { c.key("6") }
        assertEquals(15, c.digits().length)
    }

    @Test
    fun `6 → pinInit(n) → confirmDigit；同 n 再点取消；换 m 改声母`() {
        val c = typed("6")
        assertTrue(c.pinInit("n"))
        assertEquals(listOf(El.ConfirmDigit("6", "n")), c.elts)
        assertEquals("n", c.init())
        assertNull(c.chunk())
        assertEquals("6", c.digits())
        assertEquals("6", c.rest())
        // 同 init 再点取消
        assertTrue(c.pinInit("n"))
        assertEquals(listOf(El.Digit("6")), c.elts)
        assertNull(c.init())
        // 再 pin n 后换 m
        assertTrue(c.pinInit("n"))
        assertTrue(c.pinInit("m"))
        assertEquals(listOf(El.ConfirmDigit("6", "m")), c.elts)
    }

    @Test
    fun `6+n → 按 4 → semiSyl(64,n)（pin 随 key 合并），digits 不变`() {
        val c = typed("6")
        c.pinInit("n")
        c.key("4")
        assertEquals(listOf(El.SemiSyl("64", "n")), c.elts)
        assertEquals("64", c.chunk())
        assertEquals("n", c.init())
        assertEquals("64", c.digits())
        assertEquals("64", c.rest())
    }

    @Test
    fun `semiSyl(64,n)：pick(ni) 成功、pick(nie) 成功、pick(mi) 失败（声母不符）`() {
        val c = typed("6")
        c.pinInit("n")
        c.key("4")
        assertTrue(c.pick("ni"))
        assertEquals(listOf(El.ConfirmSyl("64", "ni")), c.elts)
        val d = typed("6")
        d.pinInit("n")
        d.key("4")
        assertFalse(d.pick("mi")) // mi 声母 m ≠ n
        assertTrue(d.pick("nie")) // nie 声母 n ✓
    }

    @Test
    fun `非裸数字不能 pin：syl(64) 完整码 → false`() {
        val c = typed("64")
        assertFalse(c.pinInit("n"))
        assertEquals(listOf(El.Syl("64")), c.elts)
    }
}
