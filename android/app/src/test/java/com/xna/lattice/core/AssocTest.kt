// AssocTest.kt — 上屏联想表：TSV 解析 / 查表 / 上屏键边界（移植 web test/assoc.test.ts）。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AssocTest {
    @Test
    fun `解析 TSV：上词 → 下一词列表；跳过空行·注释·无下一词`() {
        val a = createAssoc("# 注释\n你\t好\t们\t的\n我们\t一起\t公司\n\n坏行\n")
        assertEquals(listOf("好", "们", "的"), assocOf(a, "你"))
        assertEquals(listOf("一起", "公司"), assocOf(a, "我们"))
        assertEquals(emptyList<String>(), assocOf(a, "坏行"))
        assertEquals(emptyList<String>(), assocOf(a, "无"))
    }

    @Test
    fun `同名上词取首行`() {
        val a = createAssoc("你\t好\n你\t们\n")
        assertEquals(listOf("好"), assocOf(a, "你"))
    }

    @Test
    fun `assocKeyOf 只认纯汉字`() {
        assertEquals("你好", assocKeyOf("你好"))
        assertEquals("你", assocKeyOf("你"))
        assertEquals("", assocKeyOf("你好，"))
        assertEquals("", assocKeyOf(" "))
        assertEquals("", assocKeyOf("abc"))
        assertEquals("", assocKeyOf(""))
    }
}
