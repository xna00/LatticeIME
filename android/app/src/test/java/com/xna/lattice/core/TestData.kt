// TestData.kt — 从共享 data/ 真源加载真实方案/词库（JVM 单测；对应 web test/load.ts）。
package com.xna.lattice.core

import java.io.File

object TestData {
    private var scheme: Scheme? = null
    private var lexicon: Lexicon? = null

    fun scheme(): Scheme {
        scheme?.let { return it }
        return parseScheme(read("syllables.json")).also { scheme = it }
    }

    fun lexicon(): Lexicon {
        lexicon?.let { return it }
        return createLexicon(read("lexicon.tsv")).also { lexicon = it }
    }

    /** 读 assets 数据文件：优先 systemProperty（build.gradle 注入），兜底相对路径。 */
    private fun read(name: String): String {
        val dir = System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")
        return File(dir, name).readText(Charsets.UTF_8)
    }
}
