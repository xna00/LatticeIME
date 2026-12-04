// LexiconTest.kt — 词库纯函数单测（mergeLexicon：用户词库并入静态词典）。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LexiconTest {

    @Test
    fun `mergeLexicon 空 extra 返回 base 同一引用`() {
        val base = createLexicon("64\tni\t你\t10")
        assertSame(base, mergeLexicon(base, createLexicon("")))
    }

    @Test
    fun `mergeLexicon 新码追加组、同码词追加到组尾`() {
        val base = createLexicon("64\tni\t你\t10\n6455\tni kan\t你看\t5")
        val extra = createLexicon("64\tni\t拟\t1\n64555564\tni kan kan ni\t你看看你\t1")
        val m = mergeLexicon(base, extra)
        assertEquals(listOf("你", "拟"), wordsOf(m, "64").map { it.text })
        assertEquals(listOf("你看"), wordsOf(m, "6455").map { it.text })
        assertEquals(listOf("你看看你"), wordsOf(m, "64555564").map { it.text })
        assertEquals("ni", wordSylsOf(m, "拟"))
        assertEquals("ni kan kan ni", wordSylsOf(m, "你看看你"))
        // base 原数据不被改动
        assertEquals(listOf("你"), wordsOf(base, "64").map { it.text })
        assertEquals("ni", wordSylsOf(base, "你"))
    }

    @Test
    fun `withWord 增量加词：同码追加、新码缺省、补音节、等价 mergeLexicon`() {
        val base = createLexicon("64\tni\t你\t10\n6455\tni kan\t你看\t5")
        // 同码追加 + 补音节；base 不变
        val m1 = base.withWord("64", "ni", "拟", 1)
        assertEquals(listOf("你", "拟"), wordsOf(m1, "64").map { it.text })
        assertEquals("ni", wordSylsOf(m1, "拟"))
        assertEquals(listOf("你"), wordsOf(base, "64").map { it.text })
        // 新码（基表无）→ wordsOf 回落基表空组 + 增量
        val m2 = m1.withWord("6468", "nie", "捏", 2)
        assertEquals(listOf("捏"), wordsOf(m2, "6468").map { it.text })
        assertEquals("nie", wordSylsOf(m2, "捏"))
        // 词首次出现才补音节；base 已有音节不覆盖
        assertEquals("ni kan", wordSylsOf(m2, "你看"))
        // 增量结果 ≡ mergeLexicon(base, 用户词库只含学习新词)（学习语义等价）
        val tsv = "64\tni\t拟\t1\n6468\tnie\t捏\t2"
        val eq = mergeLexicon(base, createLexicon(tsv))
        for (code in listOf("64", "6455", "6468")) {
            assertEquals(wordsOf(eq, code).map { it.text }, wordsOf(m2, code).map { it.text })
        }
        assertEquals(wordSylsOf(eq, "拟"), wordSylsOf(m2, "拟"))
        assertEquals(wordSylsOf(eq, "捏"), wordSylsOf(m2, "捏"))
    }
}
