// ClipboardStoreTest.kt — 剪贴板历史 store 单测（纯 JVM：load/save/imgDir 注入，不依赖 Context）。
package com.xna.lattice.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipboardStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(initial: List<ClipItem> = emptyList()): Triple<ClipboardStore, MutableList<List<ClipItem>>, File> {
        val saved = mutableListOf<List<ClipItem>>()
        val dir = File(tmp.root, "clip_imgs")
        val s = ClipboardStore(load = { initial }, save = { saved.add(it) }, imgDir = dir)
        return Triple(s, saved, dir)
    }

    @Test
    fun `新文本置顶；重复去重置顶；空白丢弃`() {
        val (s, _) = store()
        s.addText("甲")
        s.addText("乙")
        assertEquals(listOf(ClipItem.Text("乙"), ClipItem.Text("甲")), s.history)
        s.addText("甲")
        assertEquals(listOf(ClipItem.Text("甲"), ClipItem.Text("乙")), s.history)
        s.addText("   ")
        assertEquals(2, s.history.size) // 空白不入
    }

    @Test
    fun `文本超限淘汰最旧`() {
        val (s, _) = store()
        repeat(ClipboardStore.TEXT_MAX + 3) { s.addText("T$it") }
        assertEquals(ClipboardStore.TEXT_MAX, s.history.count { it is ClipItem.Text })
        assertEquals(ClipItem.Text("T${ClipboardStore.TEXT_MAX + 2}"), s.history.first())
    }

    @Test
    fun `图片写入文件并置顶；去重`() {
        val (s, _, dir) = store(listOf(ClipItem.Text("甲")))
        s.addImage("i1", byteArrayOf(1, 2, 3))
        assertTrue(File(dir, "i1.png").exists())
        assertEquals(ClipItem.Image("i1"), s.history.first())
        assertEquals(ClipItem.Text("甲"), s.history[1])
        s.addImage("i2", byteArrayOf(4))
        assertEquals(ClipItem.Image("i2"), s.history.first())
        assertEquals(listOf(ClipItem.Image("i1"), ClipItem.Text("甲")), s.history.drop(1))
    }

    @Test
    fun `图片超限淘汰最旧图片；文本不受影响`() {
        val (s, _) = store()
        repeat(ClipboardStore.IMG_MAX + 2) { s.addImage("i$it", byteArrayOf(it.toByte())) }
        assertEquals(ClipboardStore.IMG_MAX, s.history.count { it is ClipItem.Image })
        // 最新（i12、i11）在首，最旧 i0 被淘汰。
        assertEquals(ClipItem.Image("i${ClipboardStore.IMG_MAX + 1}"), s.history.first())
        assertFalse(s.history.contains(ClipItem.Image("i0")))
    }

    @Test
    fun `删除单条（图片删文件）与清空（清文件）`() {
        val (s, _) = store()
        s.addText("甲")
        s.addImage("i1", byteArrayOf(1))
        val f = s.imageFile("i1")
        assertTrue(f.exists())
        s.remove(ClipItem.Image("i1"))
        assertFalse(f.exists())
        assertEquals(listOf(ClipItem.Text("甲")), s.history)
        s.addImage("i2", byteArrayOf(2))
        s.clear()
        assertTrue(s.history.isEmpty())
        assertEquals(0, s.imageFile("i2").parentFile!!.listFiles()?.size ?: 0)
    }
}
