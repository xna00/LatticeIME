// ClipboardPanel.kt — 剪贴板面板：header + 历史条目列表 + 底部清空。历史存 ClipboardStore（持久化）。
package com.xna.lattice.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 剪贴板面板（光标面板「剪贴板」按钮进入）：header + 历史条目列表 + 底部清空。
 *  条目白底圆角卡：点卡=粘贴（文本 commitText；图片 commitContent/降级）；右侧 ✕ 删单条。历史存 ClipboardStore（持久化）。
 *  store 经 LocalClipboardStore 取（服务在 Compose 根提供）；null 则不渲染（测试可不包 provider）。 */
@Composable
fun ClipboardPanel(host: CursorHost, onClose: () -> Unit) {
    val store = LocalClipboardStore.current ?: return
    val m = kbMetrics()
    val gapX = m.gapX.dp
    PanelShell {
        OverlayHeader("剪贴板", onClose, vibrate = { KeyFeedback.tap() }, center = {
            // 清空上移 header 中间：省底部一行（列表更高）；危险操作，点直接清空全部（整 header 高可点）。
            Box(Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
                HeaderAction(
                    onClick = { KeyFeedback.tap(); store.clear() },
                    modifier = Modifier.widthIn(min = 48.dp).padding(horizontal = 12.dp),
                ) {
                    Text("清空", fontSize = fixedSp(14.625f), color = Color(0xFF9E9EA6))
                }
            }
        })
        Spacer(Modifier.height(m.candGap.dp))
        if (store.history.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("暂无剪贴板内容", fontSize = fixedSp(14.625f), color = Color(0xFF9E9EA6))
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                verticalArrangement = Arrangement.spacedBy(m.gapY.dp),
            ) {
                // key=稳定 String（Text 按内容、Image 按 id 唯一且 Bundle 兼容）：删除/插入时按身份复用。
                items(store.history, key = { it.key }) { item ->
                    when (item) {
                        is ClipItem.Text -> ClipTextRow(host, store, item)
                        is ClipItem.Image -> ClipImageRow(host, store, item)
                    }
                }
            }
            Spacer(Modifier.height(m.gapY.dp))
        }
    }
}

/** 文本条目卡：点=粘贴上屏（面板不关），右 ✕ 删除。 */
@Composable
private fun ClipTextRow(host: CursorHost, store: ClipboardStore, item: ClipItem.Text) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { KeyFeedback.tap(); host.cursorPasteText(item.text) }
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.text, Modifier.weight(1f),
            fontSize = fixedSp(14.625f), color = KbColors.CandText,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        ClipDeleteBox(host, store, item)
    }
}

/** 图片条目卡：缩略图（高 96dp，宽按比例，圆角），点=粘贴图片（commitContent/降级），右 ✕ 删除。 */
@Composable
private fun ClipImageRow(host: CursorHost, store: ClipboardStore, item: ClipItem.Image) {
    val file = remember(item.id) { store.imageFile(item.id) }
    val bmp = remember(item.id) {
        runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color.White)
            .clickable { KeyFeedback.tap(); host.pasteImage(item.id) }
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bmp != null) {
            // 缩略图等比：高 96dp，宽随比例（限屏宽内），Clip(圆角) + Fit。
            val hDp = 96.dp
            val wDp = (hDp.value * bmp.width / bmp.height).dp
            Image(
                bmp.asImageBitmap(), contentDescription = "剪贴板图片",
                modifier = Modifier
                    .width(wDp).height(hDp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Box(Modifier.height(96.dp).width(96.dp), contentAlignment = Alignment.Center) {
                Text("图片", fontSize = fixedSp(13f), color = Color(0xFF9E9EA6))
            }
        }
        // 弹性占位：删除框靠右且 clickable 只覆盖 28dp 本身（weight 若加在删除框上会把整行余宽变成删除热区）。
        Spacer(Modifier.weight(1f))
        ClipDeleteBox(host, store, item)
    }
}

/** 条目右 ✕ 删除。 */
@Composable
private fun ClipDeleteBox(host: NineKeyHost, store: ClipboardStore, item: ClipItem) {
    Box(
        Modifier.size(28.dp).clickable { KeyFeedback.tap(); store.remove(item) }
            .semantics { contentDescription = "删除" },
        contentAlignment = Alignment.Center,
    ) {
        Text("✕", fontSize = fixedSp(14f), color = Color(0xFF9E9EA6))
    }
}
