// SymbolsTest.kt — 符号面板数据单测（recentDefault：最近成对符号保留 cursorBack 回中）。
package com.xna.lattice.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SymbolsTest {
    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }

    private val cbByText: Map<String, Int> by lazy {
        buildSymbolCats(read("symbols.rules.json")) { true }
            .flatMap { it.items }.associate { it.text to it.cursorBack }
    }

    @Test
    fun `中文 tab 成对双引号 cb=1`() {
        assertEquals(1, cbByText["“”"])
    }

    @Test
    fun `最近成对符号保留 cursorBack（修复前丢为 0）`() {
        // 最近重建后成对项仍 cb=1（光标回中）
        assertEquals(1, recentDefault(listOf("“”"), cbByText)[0].cursorBack)
        // 默认常用里的成对项「《》」也回中
        assertEquals(1, recentDefault(emptyList(), cbByText).first { it.text == "《》" }.cursorBack)
        // 非成对/未知符号 cb=0
        assertEquals(0, recentDefault(listOf("你"), cbByText)[0].cursorBack)
    }
}
