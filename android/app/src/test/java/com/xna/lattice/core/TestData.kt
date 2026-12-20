// TestData.kt — 从共享 data/ 真源加载真实方案/词库（JVM 单测；对应 web test/load.ts）。
package com.xna.lattice.core

import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel

object TestData {
    private var scheme: Scheme? = null
    private var lexicon: Lexicon? = null

    fun scheme(): Scheme {
        scheme?.let { return it }
        return parseScheme(read("syllables.json")).also { scheme = it }
    }

    /** 词库：优先 mmap lexicon.bin（与 app 运行一致），缺则解析 lexicon.tsv。 */
    fun lexicon(): Lexicon {
        lexicon?.let { return it }
        val bin = File(dataDir(), "lexicon.bin")
        val lex = if (bin.exists()) {
            FileInputStream(bin).use { fis ->
                val ch = fis.channel
                createMmapLexicon(ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()))
            }
        } else {
            lexiconTsv()
        }
        lexicon = lex
        return lex
    }

    /** 直接解析 lexicon.tsv（MemStore）；用于与 mmap 版做一致性校验。 */
    fun lexiconTsv(): Lexicon = createLexicon(read("lexicon.tsv"))

    private fun dataDir(): File =
        System.getProperty("lattice.assets")?.let { File(it) } ?: File("../../data")

    /** 读 assets 数据文件：优先 systemProperty（build.gradle 注入），兜底相对路径。 */
    private fun read(name: String): String = File(dataDir(), name).readText(Charsets.UTF_8)
}
