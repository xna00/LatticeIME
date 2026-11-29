// SchemeTest.kt — 方案表推导：从原始量（initials/finals/syllables）复现官方键位表（移植 web test/scheme.test.ts）。
package com.xna.lattice.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class SchemeTest {
    companion object {
        private lateinit var scheme: Scheme

        @BeforeClass
        @JvmStatic
        fun setup() {
            scheme = TestData.scheme()
        }
    }

    @Test
    fun `官方键位抽样：零声母 a=22、zh=8、ch=3、iong=6、ve→ue`() {
        assertEquals("22", codeOf(scheme, listOf("a"))) // 零声母 + a
        assertEquals("84", codeOf(scheme, listOf("zhi"))) // zh=8 + i=4
        assertEquals("32", codeOf(scheme, listOf("cha"))) // ch=3 + a=2
        assertEquals("96", codeOf(scheme, listOf("xiong"))) // x=9 + iong=6
        assertEquals("63", codeOf(scheme, listOf("nue"))) // n=6 + ue=3（ü 拼作 ue）
        assertEquals("53", codeOf(scheme, listOf("lue"))) // l=5 + ue=3
        assertEquals("60", codeOf(scheme, listOf("nv"))) // n=6 + v=0
        assertEquals("50", codeOf(scheme, listOf("lv"))) // l=5 + v=0
    }

    @Test
    fun `非 2 位码不产生：全部音节 2 位`() {
        for (s in listOf("an", "ang", "er", "o", "wu", "yi", "yu", "nv")) {
            val c = codeOf(scheme, listOf(s))
            assertNotNull(c)
            assertEquals(2, c?.length)
        }
    }

    @Test
    fun `keyHints 键位小字：与官方键位表一致`() {
        assertEquals("m n|in iong o ui uo", keyHint(scheme, "6"))
        assertEquals("sh zh t|eng iu un", keyHint(scheme, "8"))
        assertEquals("b c 零|a ai iang", keyHint(scheme, "2"))
        assertEquals("|ei u v", keyHint(scheme, "0"))
        assertEquals("|ing ong ou", keyHint(scheme, "1"))
    }

    @Test
    fun `initialsOf 声母（pin 用）：6→m·n、8→sh·zh·t、2→b·c·空（零声母）`() {
        assertEquals(listOf("m", "n"), initialsOf(scheme, "6"))
        assertEquals(listOf("sh", "zh", "t"), initialsOf(scheme, "8"))
        assertEquals(listOf("b", "c", ""), initialsOf(scheme, "2"))
    }

    @Test
    fun `initialOf 音节声母：单声母、zh·ch·sh 两字母、零声母空串`() {
        assertEquals("n", initialOf(scheme, "ni"))
        assertEquals("sh", initialOf(scheme, "sha"))
        assertEquals("zh", initialOf(scheme, "zhuang"))
        assertEquals("ch", initialOf(scheme, "cha"))
        assertEquals("", initialOf(scheme, "an"))
        assertEquals("", initialOf(scheme, "ou"))
    }

    @Test
    fun `codeToSyl 组序稳定（syllables 数组顺序）：64 → ni·nie 在 mi·mie 前`() {
        val s64 = syllablesOf(scheme, "64", 100)
        assertTrue(s64.contains("ni"))
        assertTrue(s64.contains("nie"))
        assertTrue(s64.indexOf("ni") < s64.indexOf("nie"))
    }
}
