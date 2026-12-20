// MmapLexicon.kt — mmap 只读词库后端（data/lexicon.bin；格式见 web/tools/gen_lexicon_bin.ts）。
//   静态大词库不解析进堆：直接映射二进制，按码二分 → 按需解码该码下的词（查询期少量临时对象，
//   随即回收）。页是 file-backed（APK 内未压缩 asset），内存压力下内核可直接回收，不占 Dalvik heap。
//
//   无「词→读音」全局索引：数据已修干净（每行 syls 与 code 段一致，见 fix_lexicon_syls.py），
//   解码一律以行 Word.syls 为准（见 Decoder.kt 严格匹配）。

package com.xna.lattice.core

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/** 用 lexicon.bin 的只读映射构建词库（buffer 须保持强引用：store 持有即保活）。 */
fun createMmapLexicon(buffer: ByteBuffer): Lexicon = Lexicon(MmapLexStore.open(buffer))

internal class MmapLexStore private constructor(private val buf: ByteBuffer) : LexStore {
    private val codeCount = buf.getInt(8)
    private val wordCount = buf.getInt(12)
    private val offCodeOffs = buf.getInt(16)
    private val offCodeStarts = buf.getInt(20)
    private val offWords = buf.getInt(24)
    private val offPool = buf.getInt(28)
    private val totalLen = buf.getInt(32)

    init {
        require(codeCount >= 0 && wordCount >= 0) { "lexicon.bin 计数非法" }
        require(offCodeOffs >= HEADER_SIZE && offCodeStarts >= offCodeOffs &&
            offWords >= offCodeStarts && offPool >= offWords &&
            totalLen >= offPool && totalLen <= buf.capacity()) {
            "lexicon.bin 区段偏移非法"
        }
        require(offCodeOffs + 4L * codeCount <= offCodeStarts &&
            offCodeStarts + 4L * (codeCount + 1) <= offWords &&
            offWords + 12L * wordCount <= offPool) {
            "lexicon.bin 区段长度非法"
        }
    }

    override fun codeCount(): Int = codeCount

    override fun wordCount(): Int = wordCount

    override fun wordsOf(code: String): List<Word> {
        val idx = findCode(code)
        if (idx < 0) return emptyList()
        val start = buf.getInt(offCodeStarts + idx * 4)
        val end = buf.getInt(offCodeStarts + (idx + 1) * 4)
        if (start < 0 || end <= start || end > wordCount) return emptyList()
        val out = ArrayList<Word>(end - start)
        for (r in start until end) decodeRow(out, r)
        return out
    }

    override fun forEachCode(action: (String, List<Word>) -> Unit) {
        for (i in 0 until codeCount) {
            val code = decodeAt(buf.getInt(offCodeOffs + i * 4))
            val start = buf.getInt(offCodeStarts + i * 4)
            val end = buf.getInt(offCodeStarts + (i + 1) * 4)
            val ws = ArrayList<Word>(maxOf(0, end - start))
            for (r in start until end) if (r in 0 until wordCount) decodeRow(ws, r)
            action(code, ws)
        }
    }

    private fun findCode(code: String): Int {
        val q = code.toByteArray(StandardCharsets.UTF_8)
        var lo = 0
        var hi = codeCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val off = buf.getInt(offCodeOffs + mid * 4)
            val c = comparePoolBytes(off, q)
            if (c < 0) lo = mid + 1 else if (c > 0) hi = mid - 1 else return mid
        }
        return -1
    }

    private fun decodeRow(out: MutableList<Word>, row: Int) {
        val p = offWords + row * 12
        val text = decodeAt(buf.getInt(p))
        val syls = decodeAt(buf.getInt(p + 4))
        val weight = buf.getInt(p + 8).toLong() and 0xFFFFFFFFL
        out.add(Word(text, weight, syls))
    }

    /** 字符串池记录：u8 长度 + UTF-8 字节；off 指向长度字节。 */
    private fun decodeAt(off: Int): String {
        val len = buf.get(off).toInt() and 0xFF
        if (len == 0) return ""
        val bytes = ByteArray(len)
        for (i in 0 until len) bytes[i] = buf.get(off + 1 + i)
        return String(bytes, StandardCharsets.UTF_8)
    }

    /** 池内 UTF-8 字节与查询字节的无符号字典序比较（与生成器 bytes 排序一致）。 */
    private fun comparePoolBytes(off: Int, q: ByteArray): Int {
        val len = buf.get(off).toInt() and 0xFF
        val m = minOf(len, q.size)
        for (i in 0 until m) {
            val a = buf.get(off + 1 + i).toInt() and 0xFF
            val b = q[i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return len - q.size
    }

    companion object {
        private const val HEADER_SIZE = 36
        private const val MAGIC = 0x4C584C31 // "LXL1"
        private const val VERSION = 1

        fun open(buffer: ByteBuffer): MmapLexStore {
            require(buffer.capacity() >= HEADER_SIZE) { "lexicon.bin 太小" }
            val magic = buffer.getInt(0)
            require(magic == MAGIC) { "lexicon.bin magic 不匹配: ${Integer.toHexString(magic)}" }
            val version = buffer.getInt(4)
            require(version == VERSION) { "lexicon.bin 版本不支持: $version" }
            return MmapLexStore(buffer)
        }
    }
}
