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
}
