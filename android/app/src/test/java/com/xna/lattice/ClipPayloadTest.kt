// ClipPayloadTest.kt — 剪贴板同步 payload 序列化（kotlinx.serialization）单测：
//   钉住转义行为，防手写/替换实现回归（引号、反斜杠、控制符、中文、emoji）。
package com.xna.lattice

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipPayloadTest {
    @Test
    fun plainAndChinese() {
        assertEquals(
            """{"type":"text","text":"你好，世界"}""",
            encodeClipPayload("你好，世界"),
        )
    }

    @Test
    fun escapesQuotesBackslashAndControlChars() {
        assertEquals(
            """{"type":"text","text":"a\"b\\c\nd\u0001😀"}""",
            encodeClipPayload("a\"b\\c\nd\u0001😀"),
        )
    }

    @Test
    fun roundTripKeepsOriginalText() {
        val text = "换行\n制表\t\"引号\" \\反斜杠 😀\u0001"
        assertEquals(text, Json.decodeFromString<ClipPayload>(encodeClipPayload(text)).text)
    }
}
