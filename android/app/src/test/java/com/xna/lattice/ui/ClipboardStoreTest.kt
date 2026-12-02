// ClipboardStoreTest.kt — 剪贴板历史 store 单测（纯 JVM：load/save 注入，不依赖 Context）。
package com.xna.lattice.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardStoreTest {

    private fun store(initial: List<String> = emptyList()): Pair<ClipboardStore, MutableList<List<String>>> {
        val saved = mutableListOf<List<String>>()
        val s = ClipboardStore(load = { initial }, save = { saved.add(it) })
        return s to saved
    }

    @Test
    fun `新条目置顶；重复条目去重置顶`() {
        val (s, _) = store()
        s.add("甲")
        s.add("乙")
        assertEquals(listOf("乙", "甲"), s.history)
        s.add("甲") // 再收甲 → 去重置顶（非追加重复）
        assertEquals(listOf("甲", "乙"), s.history)
    }

    @Test
    fun `空白条目不入历史（trim 后为空丢弃）`() {
        val (s, _) = store()
        s.add("")
        s.add("   ")
        s.add("\n\t")
        assertEquals(emptyList<String>(), s.history)
        s.add("  甲乙  ")
        assertEquals(listOf("甲乙"), s.history) // trim 后入
    }

    @Test
    fun `超上限淘汰最旧`() {
        val (s, _) = store()
        repeat(ClipboardStore.MAX_HISTORY + 3) { s.add("条目$it") }
        assertEquals(ClipboardStore.MAX_HISTORY, s.history.size)
        assertEquals("条目${ClipboardStore.MAX_HISTORY + 2}", s.history.first()) // 最新在首
        assertEquals("条目3", s.history.last()) // 最旧 0/1/2 被淘汰
    }

    @Test
    fun `删除单条与清空；均触发持久化`() {
        val (s, saved) = store(listOf("甲", "乙", "丙"))
        assertEquals(listOf("甲", "乙", "丙"), s.history) // 启动加载
        s.remove("乙")
        assertEquals(listOf("甲", "丙"), s.history)
        s.clear()
        assertEquals(emptyList<String>(), s.history)
        assertEquals(listOf(listOf("甲", "丙"), emptyList<String>()), saved) // 每次变更落盘
    }
}
