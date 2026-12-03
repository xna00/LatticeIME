// NineKeyKeyboard.kt — 中文九键键盘 Compose 组件树（移植自 web/src/ui/NineKeys.tsx + CandArea/PinyinCol/helpers 的渲染层）。
//   AI 重排生效时按 rerankedOrder 渲染（displayCands），点击映射真实索引；AI 按钮开/关。
package com.xna.lattice.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

import com.xna.lattice.R
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.core.engineCurrentChunk
import com.xna.lattice.core.engineCurrentInit
import com.xna.lattice.core.engineRest
import com.xna.lattice.core.initialOf
import com.xna.lattice.core.initialsOf
import com.xna.lattice.core.keyHint
import com.xna.lattice.core.syllablesOf
import com.xna.lattice.voice.VoiceController
import kotlin.math.abs

/** 九键键盘根：候选区（可展开成面板）+ 键区 + 底行（纯 285dp 内容；底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun NineKeyKeyboard(
    controller: NineKeyController,
    /** 切面板（Deps.openPanel 集中覆盖面板来源栈规则；九键内部切换前自己 clearAll，不塞给 Deps）。 */
    setPanel: (KbPanel) -> Unit,
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
    /** 语音输入控制器（实验：豆包内部接口）；null 时「语音」槽保持占位。 */
    voice: VoiceController? = null,
) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    // 九键切面板前清空拼音/候选（九键的事九键管）。
    val open: (KbPanel) -> Unit = { p -> controller.clearAll(); setPanel(p) }
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().background(KbColors.Bg)
                .height(m.totalH.dp),
            // 候选栏→键区间距用 candGap（百度候选栏几乎贴键区 4px），键区上缘与 26 键对齐。
            // 横向 padding 已下放到各键区（根容器不 pad，避免共享全宽工具条受键区间隙影响而抖动）。
            verticalArrangement = Arrangement.spacedBy(m.candGap.dp),
        ) {
            val candModifier = if (controller.candExpanded) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth().height(m.candH.dp)
            }
            CandArea(controller, candModifier, onHideKb, open, voice)
            if (!controller.candExpanded) {
                // 键区：3 网格行 + 底行，行间用 gapY9（百度数字键纵隙）；键区整体 weight 撑满 = 26 键键区高。
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(m.gapY9.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                        horizontalArrangement = Arrangement.spacedBy(gapX),
                    ) {
                        PinyinCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                        Grid(controller, Modifier.weight(0.7f).fillMaxHeight())
                        FuncCol(controller, Modifier.weight(0.15f).fillMaxHeight())
                    }
                    // 底行与网格行同高（百度数字行高 rowH9，非 QWERTY 行高 keyH）。
                    Bottom(controller, open, Modifier.fillMaxWidth().height(m.rowH9.dp).padding(horizontal = gapX))
                }
            }
        }
    }
}


// ---- 键区 ----

/** 九键字母面板：数字 + 字母（可选声韵提示）。 */
@Composable
fun Grid(controller: NineKeyController, modifier: Modifier) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(m.gapY9.dp)) {
        for (row in 0..2) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gapX),
            ) {
                for (col in 0..2) {
                    val d = (row * 3 + col + 1).toString()
                    GridKey(d, controller, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

/** 九键数字键：点按 → 拼音组合；上划 → 直接上屏该数字。手势同 QwertyKey（垂直主导、>12dp 阈值）。 */
@Composable
fun GridKey(d: String, controller: NineKeyController, modifier: Modifier) {
    var pressed by remember { mutableStateOf(false) }
    // 上划阈值 ≈ 1/4 键高（约 12dp），上滑 + 垂直主导才触发（避免横滑/抖动误触）。
    val swipeThresh = with(LocalDensity.current) { 12.dp.toPx() }
    Box(
        modifier.clip(shape).background(if (pressed) darken(KbColors.Key) else KbColors.Key)
            .pointerInput(d) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    var swiped = false
                    var totalDy = 0f
                    var totalDx = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first { it.id == down.id }
                        if (change.changedToUp()) {
                            if (!swiped) controller.onKey(d) // 未上划 → 点按（拼音组合）
                            pressed = false
                            break
                        }
                        totalDy += change.positionChange().y
                        totalDx += change.positionChange().x
                        if (!swiped && totalDy < -swipeThresh && abs(totalDy) > abs(totalDx)) {
                            swiped = true
                            controller.digit(d) // 上划 → 直接上屏数字
                            pressed = false
                        }
                        if (swiped) change.consume()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val h = keyHint(controller.scheme, d)
        if (controller.keyHints && h != null) {
            // 声韵提示：声母上 / 数字中 / 韵母下。键分 3 等份 + 字号随键高缩放（声韵 0.22、数字 0.21，数字灰）
            // → 小屏/高密度（keyH 小）也不截断，且数字较小、以声韵母为主。
            val parts = h.split("|")
            val ini = parts.getOrElse(0) { "" }
            val fin = parts.getOrElse(1) { "" }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val kh = maxHeight.value
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (ini.isNotEmpty()) Text(ini, fontSize = fixedSp(kh * 0.22f), color = KbColors.CandBlue)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(d, fontSize = fixedSp(kh * 0.21f), color = KbColors.Sub)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (fin.isNotEmpty()) Text(fin, fontSize = fixedSp(kh * 0.22f), color = KbColors.Text)
                    }
                }
            }
        } else {
            // 无声韵提示：数字上 / 字母标签中。
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(d, fontSize = fixedSp(9.75f), color = KbColors.Sub, modifier = Modifier.padding(top = 6.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val label = GRID_LABELS[d]
                    if (label != null) Text(label, fontSize = fixedSp(18f), color = KbColors.Text)
                }
            }
        }
    }
}

/** 功能列：退格 / 重输 / 0（可选声韵提示）。 */
@Composable
fun FuncCol(controller: NineKeyController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(kbMetrics().gapY9.dp)) {
        RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = { controller.backspace() }, onSwipeUp = { controller.clearInputField() }, desc = "退格") {
            BackspaceIcon()
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.tap(); controller.clearAll() }) {
            Text("重输", fontSize = fixedSp(16.125f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { controller.onKey("0") }) {
            val h = keyHint(controller.scheme, "0")
            if (controller.keyHints && h != null) {
                // 与网格键同款：键分 3 等份 + 字号随键高缩放（数字 0.20 灰、声韵 0.17，窄键更小）→ 居中不偏上、小屏不截断。
                val parts = h.split("|")
                val ini = parts.getOrElse(0) { "" }
                val fin = parts.getOrElse(1) { "" }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val kh = maxHeight.value
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (ini.isNotEmpty()) Text(ini, fontSize = fixedSp(kh * 0.17f), color = KbColors.CandBlue)
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("0", fontSize = fixedSp(kh * 0.20f), color = KbColors.Sub)
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (fin.isNotEmpty()) Text(fin, fontSize = fixedSp(kh * 0.17f), color = KbColors.Text)
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("0", fontSize = fixedSp(16.125f), color = KbColors.CandText)
                }
            }
        }
    }
}

/** 拼音列：缓冲空→常用符号；有完整音节块→该块音节；否则→声母。每项固定 1/4 高、顶对齐，超出可上下滚动（对齐 web）。 */
@Composable
fun PinyinCol(controller: NineKeyController, modifier: Modifier) {
    val rest = engineRest(controller.es)
    // (label, 动作) 列表：符号 / 音节 / 声母（空声母显示"零"）。
    val items: List<Pair<String, () -> Unit>> =
        if (rest.isEmpty()) {
            COMMON_SYMBOLS.map { ch -> ch to { controller.symbol(ch) } }
        } else {
            val chunk = engineCurrentChunk(controller.es)
            val init = engineCurrentInit(controller.es)
            if (chunk != null) {
                syllablesOf(controller.scheme, chunk, 8)
                    .filter { init == null || initialOf(controller.scheme, it) == init }
                    .map { syl -> syl to { controller.pick(syl) } }
            } else {
                initialsOf(controller.scheme, rest)
                    .map { ini -> (if (ini == "") "零" else ini) to { controller.pin(ini) } }
            }
        }
    LazyColumn(
        modifier.clip(shape).background(KbColors.Gray).padding(4.dp),
    ) {
        items(items) { (label, action) ->
            Box(
                Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable { action() },
                contentAlignment = Alignment.Center,
            ) {
                // 全角标点墨迹在 em 格左半（排版惯例），容器居中后视觉偏左 ~12px，右移补偿。
                val shift = if (label in COMMON_SYMBOLS) Modifier.offset(x = 3.5.dp) else Modifier
                Text(label, fontSize = fixedSp(14.625f), color = KbColors.CandText, modifier = shift)
            }
        }
    }
}

/** 中/英切换键标签：激活语言字大/黑、未激活字小/灰（对齐百度实拍：激活≈14.7sp、未激活≈5.2sp、
 *  灰 #666768）。单 Text + AnnotatedString 多字号 span，同一基线渲染（Row 底对齐对不同字号盒度量不可靠）。 */
@Composable
fun LangToggleLabel(activeCn: Boolean, modifier: Modifier = Modifier) {
    val gray = Color(0xFF666768)
    val big = fixedSp(14.7f)
    val small = fixedSp(5.2f)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontSize = if (activeCn) big else small, color = if (activeCn) KbColors.CandText else gray)) { append("中") }
            withStyle(SpanStyle(fontSize = small, color = gray)) { append("/") }
            withStyle(SpanStyle(fontSize = if (activeCn) small else big, color = if (activeCn) gray else KbColors.CandText)) { append("英") }
        },
        modifier = modifier,
    )
}

/** 底行：符 | 123 | 空格 | 中/英 | 确认（蓝）。 */
@Composable
fun Bottom(
    controller: NineKeyController,
    openPanel: (KbPanel) -> Unit,
    modifier: Modifier,
) {
    val gapX = kbMetrics().gapX9.dp
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gapX)) {
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Symbols) }) {
            Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Num) }) {
            Text("123", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(3.49f).fillMaxHeight(), KbColors.Key, onClick = { controller.space() }, desc = "空格") {
            MicIcon()
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { controller.tap(); openPanel(KbPanel.Qwerty) }, desc = "中英") {
            LangToggleLabel(activeCn = true) // 九键=中文态：中 激活
        }
        // 右下键随态切换（百度）：有拼音=确认；无拼音=输入框动作（搜索/发送/前往…），无动作则回车箭头。
        val imeAction by ImeStatusBus.imeAction
        val actionLabel = if (controller.hasPinyin) null else editorActionLabel(imeAction)
        KeySurface(Modifier.weight(1.61f).fillMaxHeight(), KbColors.Blue, onClick = { controller.confirmPinyin() }, desc = actionLabel ?: "确认") {
            when {
                controller.hasPinyin ->
                    Text("确认", fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                actionLabel != null ->
                    Text(actionLabel, fontSize = fixedSp(16.5f), color = Color.White, fontWeight = FontWeight.SemiBold)
                else ->
                    Image(
                        painterResource(R.drawable.bd_enter), contentDescription = null,
                        modifier = Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White),
                    )
            }
        }
    }
}


