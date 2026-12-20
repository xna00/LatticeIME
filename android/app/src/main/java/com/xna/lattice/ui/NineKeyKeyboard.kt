// NineKeyKeyboard.kt — 中文九键键盘 Compose 组件树（移植自 web/src/ui/NineKeys.tsx 渲染层）。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

import com.xna.lattice.R
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.QuickActionService
import com.xna.lattice.voice.VoiceController
import com.xna.lattice.core.El
import com.xna.lattice.core.Engine
import com.xna.lattice.core.Lexicon
import com.xna.lattice.core.RerankerHolder
import com.xna.lattice.core.engineCurrentChunk
import com.xna.lattice.core.engineCurrentInit
import com.xna.lattice.core.enginePicks
import com.xna.lattice.core.engineRest
import com.xna.lattice.core.initialOf
import com.xna.lattice.core.initialsOf
import com.xna.lattice.core.keyHint
import com.xna.lattice.core.syllablesOf

/** 九键键盘根：候选区（可展开成面板）+ 键区 + 底行（纯 285dp 内容；底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun NineKeyKeyboard(
    controller: NineKeyController,
    /** 切面板（Deps.openPanel 集中覆盖来源栈；九键内部切换前自己清组合）。 */
    setPanel: (KbPanel) -> Unit,
    /** 状态栏文本用的词库（来自启动依赖）。 */
    lexicon: Lexicon,
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
    /** 语音输入控制器（空格长按 PTT；null = 无语音，空格照旧）。 */
    voice: VoiceController? = null,
) {
    val m = kbMetrics()
    val gapX = m.gapX9.dp
    // 会话状态全部归本面板：引擎状态 / 撤销栈 / 重排 / 上文 / 候选源 / 展开态同一次会话重建。
    val session by ImeStatusBus.session
    val es = remember(session) { mutableStateOf(controller.initialEs()) }
    val undo = remember(session) { mutableListOf<List<El>>() }
    val rerank = remember(session) { mutableStateOf<NineKeyController.RerankCache?>(null) }
    val editor = remember(session) { mutableStateOf("") }
    val bar = remember(session) { CandidateBar() }
    var candExpanded by remember(session) { mutableStateOf(false) }
    // 快捷回复（聊天输入页）：onStartInputView 预查询缓存（视图合成前），首帧 consume 读走 → 无工具条闪变。
    //   服务未启用/非聊天页 → null → 工具条；× 置 null 会话级关闭（下会话 onStartInputView 重查）。
    var quickActions by remember(session) {
        mutableStateOf(QuickActionService.consumePending()?.let { CandSource.QuickAction(it) })
    }

    val esValue = es.value
    val order = controller.rerankedOrder(esValue, editor.value, rerank.value)
    val hasPinyin = esValue.elts.isNotEmpty()

    // 状态发布：面板自有状态 → ImeStatusBus → MainActivity.StatusLine（卸载时清空）。
    DisposableEffect(Unit) { onDispose { ImeStatusBus.text.value = "" } }
    LaunchedEffect(esValue, order, controller.aiRerank) {
        ImeStatusBus.text.value = statusText(esValue, lexicon, "", order, RerankerHolder.status)
    }
    // app「清用户词」信号 → 清组合 + 词频归零持久化（状态在面板，动作在 controller）。
    LaunchedEffect(ImeStatusBus.resetUser.value) {
        if (ImeStatusBus.resetUser.value > 0) controller.resetUserCounts(es, undo, rerank, editor)
    }
    // AI 开关关闭 → 清重排缓存。
    LaunchedEffect(controller.aiRerank) { if (!controller.aiRerank) rerank.value = null }

    // 事件分发：显式把会话状态交给 controller；controller 不持有任何会话字段。
    //   handler 闭包只捕获稳定引用（controller/bar/es/undo/rerank/editor 均 remember(session)；setPanel 行为恒定），
    //   按会话 remember 固定成单槽：按键重组（es/editor 变）时，不依赖 es 的子树（Grid/FuncCol/Bottom 键面）跳过重组。
    val h = remember(session) {
        object {
            val collapseIfEmpty = { if (es.value.cands.isEmpty()) candExpanded = false }
            val onCommitAt: (Int) -> Unit = { i ->
                bar.set(controller.commitAt(es, undo, rerank, editor, i)); collapseIfEmpty()
            }
            val onKey: (String) -> Unit = { d -> bar.set(controller.onKey(es, undo, rerank, editor, d)) }
            val onDigit: (String) -> Unit = { d -> bar.set(controller.digit(es, undo, rerank, editor, d)) }
            val onBackspace = { if (controller.backspace(es, undo, rerank, editor)) bar.set(null) }
            val clearCombo = { controller.clearAll(es, undo, rerank, editor) }
            val onSymbol: (String) -> CandSource.Assoc? = { ch -> controller.symbol(es, undo, rerank, editor, ch) }
            val onPick: (String) -> CandSource.Assoc? = { syl -> controller.pick(es, undo, rerank, editor, syl) }
            val onPin: (String) -> CandSource.Assoc? = { ini -> controller.pin(es, undo, rerank, editor, ini) }
            val onAssoc: (String) -> CandSource.Assoc? = { w -> controller.commitAssoc(es, undo, rerank, editor, w) }
            val onSpace = { bar.set(controller.space(es, undo, rerank, editor)) }
            val onConfirm = { bar.set(controller.confirmPinyin(es, undo, rerank, editor)) }
            // 九键切面板前清空拼音/候选（九键的事九键管；调用方各自带 tap，这里不再振动）。
            val open: (KbPanel) -> Unit = { p -> clearCombo(); setPanel(p) }
        }
    }

    Box(Modifier.fillMaxWidth()) {
        // 拼音气泡归九键面板所有：负 offset 把气泡画到面板上方的 BUBBLE_ZONE_DP 透明区。
        //   offset 只位移不改布局尺寸（面板高度不变）；依赖父布局不 clipToBounds（当前全链无裁剪）。
        PinyinBubble(controller, Modifier.offset(y = (-BUBBLE_ZONE_DP).dp).height(BUBBLE_ZONE_DP.dp), esValue, order)
        Column(
            Modifier.fillMaxWidth().background(KbColors.Bg)
                .height(m.totalH.dp),
            // 候选栏→键区间距用 candGap（百度候选栏几乎贴键区 4px），键区上缘与 26 键对齐。
            // 横向 padding 已下放到各键区（根容器不 pad，避免共享全宽工具条受键区间隙影响而抖动）。
            verticalArrangement = Arrangement.spacedBy(m.candGap.dp),
        ) {
            val candModifier = if (candExpanded) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth().height(m.candH.dp)
            }
            if (esValue.elts.isNotEmpty()) {
                // 拼音串已移到悬浮气泡（键盘根 Box），候选行/面板独占候选栏，不占流。
                Box(candModifier.padding(horizontal = gapX)) {
                    when {
                        esValue.cands.isEmpty() -> Box(
                            Modifier.fillMaxSize().padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text("（无匹配）", fontSize = fixedSp(14f), color = Color(0xFFAAAAAA)) }
                        candExpanded -> ExpandedPanel(controller, bar, { candExpanded = it }, Modifier.fillMaxSize(),
                            esValue, order, h.onCommitAt, h.onSymbol, h.onPick, h.onPin, { es.value.cands.isEmpty() })
                        else -> CollapsedCand(controller, bar, { candExpanded = it }, Modifier.fillMaxSize(), esValue, order, h.onCommitAt)
                    }
                }
            } else {
                // 无拼音：有联想/邮箱/剪贴板候选 → 统一候选行，否则工具条（统一逻辑见 TopBar）。
                TopBar(
                    bar = bar,
                    controller = controller,
                    openPanel = { p -> h.open(p) },
                    onHideKb = { onHideKb() },
                    modifier = candModifier,
                    onAssoc = h.onAssoc,
                    quickActions = quickActions,
                    onDismissQuickAction = { quickActions = null },
                )
            }
            if (!candExpanded) {
                // 键区：3 网格行 + 底行，行间用 gapY9（百度数字键纵隙）；键区整体 weight 撑满 = 26 键键区高。
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(m.gapY9.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f).padding(horizontal = gapX),
                        horizontalArrangement = Arrangement.spacedBy(gapX),
                    ) {
                        PinyinCol(controller, bar::set, Modifier.weight(0.15f).fillMaxHeight(), esValue, h.onSymbol, h.onPick, h.onPin)
                        Grid(controller, bar, Modifier.weight(0.7f).fillMaxHeight(), h.onKey, h.onDigit)
                        FuncCol(controller, bar, Modifier.weight(0.15f).fillMaxHeight(), h.onKey, h.onBackspace,
                            { h.clearCombo() })
                    }
                    // 底行与网格行同高（百度数字行高 rowH9，非 QWERTY 行高 keyH）。
                    Bottom(controller, bar, h.open, Modifier.fillMaxWidth().height(m.rowH9.dp).padding(horizontal = gapX),
                        hasPinyin, h.onSpace, h.onConfirm,
                        onPttStart = voice?.let { { h.clearCombo(); it.start() } }, // 长按语音：先清组合（语音文本不进拼音串）
                        onPttStop = voice?.let { { it.stop() } }, // 松手：仅上屏（不回车）
                        onPttCancel = voice?.let { { it.cancel() } }, // 上滑：取消不上屏
                        onPttSend = voice?.let { { // 下滑：微信聊天→点发送；其他→上屏+回车（经 controller）
                            if (QuickActionService.isWechatChatNow()) it.stop { QuickActionService.instance?.tapSend() }
                            else it.stop { controller.performImeAction() }
                        } })
                }
            }
        }
    }
}


// ---- 候选区：拼音气泡 + 收起候选行 + 展开面板 ----

/** 拼音串气泡：已确认音节（汉字优先）+ 未确认 rest 读音（空格转 '）。悬浮于候选栏上方，不占流。
 *  自决显示内容：仅九键有拼音串时渲染（展开候选仍显示，百度实拍 bd_c10 顶部「wo」）；否则空。 */
@Composable
fun PinyinBubble(controller: NineKeyController, modifier: Modifier, es: Engine, order: List<Int>?) {
    if (es.elts.isEmpty()) return
    // 形状对齐百度：仅右上角圆角（左缘贴屏幕、下缘贴面板顶，标签页式），其余直角。
    Row(
        modifier.clip(RoundedCornerShape(topEnd = 6.dp)).background(Color(0xFFE5E6E7))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val picks = enginePicks(es)
        picks.forEachIndexed { idx, p ->
            if (idx > 0) Text("'", color = KbColors.CandText, fontSize = fixedSp(12f))
            Text(p.hanzi ?: p.syl, color = KbColors.CandBlue, fontWeight = FontWeight.SemiBold, fontSize = fixedSp(12f))
        }
        val rest = engineRest(es)
        if (rest.isNotEmpty()) {
            if (picks.isNotEmpty()) Text("'", color = KbColors.CandText, fontSize = fixedSp(12f))
            Text(
                restDisplay(es, controller.scheme, order).replace(" ", "'"),
                color = KbColors.CandText, fontSize = fixedSp(12f), maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 收起态候选行：横向滚动候选 + 展开箭头。 */
@Composable
fun CollapsedCand(
    controller: NineKeyController,
    bar: CandidateBar,
    onExpandChange: (Boolean) -> Unit,
    modifier: Modifier,
    es: Engine,
    order: List<Int>?,
    onCommitAt: (Int) -> Unit,
) {
    // 展开箭头右侧留白对齐百度（30dp 触控盒 + 8.5dp 外边距，实拍 › 中心 x≈1340 与百度对齐）。
    Row(modifier.padding(end = 8.5.dp), verticalAlignment = Alignment.CenterVertically) {
        // 候选集/重排顺序变化 → 整行重建：LazyList 滚动状态随之归零，首选必在左端。
        //   注意：不要给 itemsIndexed 传真实索引 key——整行已按 (es, order) 重建，
        //   带 key 会让 LazyList 按身份锚定旧首选，把新首选挤出左缘（见本次 fix）。
        key(es, order) {
            LazyRow(
                Modifier.weight(1f).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 重排生效时按 rerankedOrder 渲染（显示序）；点击映射回真实候选索引。
                // 字号对齐百度（cand1.cnd STYLE160/210：FONT_SIZE=57→21.4sp）；首选蓝 CandBlue、其余 CandText（联想惯例）。
                // 无容器 padding/无 gap：词对称内边距 5+5=10（等价原 spacedBy10），边缘留白=单侧 5；整行高可点。
                // 懒加载：只 compose 可见候选（候选上百时避免每次按键全量建节点）。
                val shown = displayCands(es, order)
                itemsIndexed(shown) { i, c ->
                    val realIdx = order?.get(i) ?: i
                    CandWord(c.text, color = if (i == 0) KbColors.CandBlue else KbColors.CandText) { onCommitAt(realIdx) }
                }
            }
        }
        Box(
            Modifier.width(30.dp).fillMaxHeight().clickable { KeyFeedback.tap(); onExpandChange(true) }
                .semantics { contentDescription = "展开候选" },
            contentAlignment = Alignment.Center,
        ) {
            // 展开箭头：右向 › （对齐百度），实拍 33×60px≈9.4×17dp、描边≈2.4dp、圆头。
            Canvas(Modifier.size(11.dp, 19.dp)) {
                val sw = 2.4.dp.toPx()
                val inset = 2.dp.toPx()
                val midY = size.height / 2f
                val xl = inset
                val xr = size.width - inset
                drawLine(KbColors.Chevron, Offset(xl, inset), Offset(xr, midY), sw, StrokeCap.Round)
                drawLine(KbColors.Chevron, Offset(xr, midY), Offset(xl, size.height - inset), sw, StrokeCap.Round)
            }
        }
    }
}

/** 展开面板：拼音列（可 pin/pick）+ 返回 + 候选方格（同符号面板：4 列白底格、1px 细线、整格可点）。 */
@Composable
fun ExpandedPanel(
    controller: NineKeyController,
    bar: CandidateBar,
    onExpandChange: (Boolean) -> Unit,
    modifier: Modifier,
    es: Engine,
    order: List<Int>?,
    onCommitAt: (Int) -> Unit,
    onSymbol: (String) -> CandSource.Assoc?,
    onPick: (String) -> CandSource.Assoc?,
    onPin: (String) -> CandSource.Assoc?,
    candsEmpty: () -> Boolean,
) {
    // 展开面板内的引擎动作：候选源交给 bar；候选集清空 → 自动收起（读会话状态最新值，非快照）。
    val onCommit: (CandSource.Assoc?) -> Unit = { src ->
        bar.set(src)
        if (candsEmpty()) onExpandChange(false)
    }
    Row(modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.weight(0.15f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(kbMetrics().gapY9.dp), // 返回与拼音列留键隙
        ) {
            // 返回 = 拼音格的 1 格高（拼音列 4 格 + 返回 1 格 = 5 等分）。
            PinyinCol(controller, onCommit, Modifier.weight(4f).fillMaxWidth(), es, onSymbol, onPick, onPin)
            KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { onExpandChange(false) }) {
                Text("返回", fontSize = fixedSp(14.625f), color = KbColors.CandText)
            }
        }
        // 候选方格：共享 1px 细灰分隔线（对齐符号面板），整格可点；长词省略。
        Column(
            Modifier.weight(0.85f).fillMaxHeight().padding(4.dp),
        ) {
            val shown = displayCands(es, order)
            val line = Color(0xFFE4E4E4)
            val lineW = with(LocalDensity.current) { 1.toDp() } // 1 物理像素细线
            // 网格卡片圆角对齐百度符号面板（实测 r≈30px≈11dp）：clip 使格底不溢出 + 圆角描边。
            val cardShape = RoundedCornerShape(11.dp)
            // 懒加载：每行一个 lazy item（行内 4 格 + 竖分隔线），滚动只建可见行；行间横分隔线随行。
            val rows = shown.chunked(4)
            Column(Modifier.fillMaxWidth().fillMaxHeight().clip(cardShape).border(lineW, line, cardShape)) {
                LazyColumn(Modifier.fillMaxWidth().fillMaxHeight()) {
                    // key=每行首候选真实索引：重排时行身份跟候选走，不按行号错配。
                    itemsIndexed(rows, key = { ri, _ -> order?.get(ri * 4) ?: (ri * 4) }) { ri, rowCands ->
                        Row(Modifier.fillMaxWidth().height(48.dp)) {
                            repeat(4) { ci ->
                                if (ci > 0) Box(Modifier.width(lineW).fillMaxHeight().background(line))
                                val item = rowCands.getOrNull(ci)
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().background(Color.White)
                                        .then(if (item != null) Modifier.clickable {
                                            KeyFeedback.tap()
                                            onCommitAt(order?.get(ri * 4 + ci) ?: (ri * 4 + ci))
                                        } else Modifier)
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (item != null) {
                                        Text(item.text, fontSize = fixedSp(16.5f), color = KbColors.CandText,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        if (ri < rows.lastIndex) Box(Modifier.fillMaxWidth().height(lineW).background(line))
                    }
                }
            }
        }
    }
}

// ---- 键区 ----

/** 九键字母面板：数字 + 字母（可选声韵提示）。 */
@Composable
fun Grid(
    controller: NineKeyController, bar: CandidateBar, modifier: Modifier,
    onKey: (String) -> Unit, onDigit: (String) -> Unit,
) {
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
                    GridKey(d, controller, bar, Modifier.weight(1f).fillMaxHeight(), onKey, onDigit)
                }
            }
        }
    }
}

/** 九键数字键：点按 → 拼音组合；上划 → 直接上屏该数字。手势走公共 keySwipe（垂直主导、SWIPE_THRESH_DP 阈值）。 */
@Composable
fun GridKey(
    d: String, controller: NineKeyController, bar: CandidateBar, modifier: Modifier,
    onKey: (String) -> Unit, onDigit: (String) -> Unit,
) {
    val clipStore = LocalClipboardStore.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier.clip(shape).background(if (pressed) darken(KbColors.Key) else KbColors.Key)
            .keySwipe(
                onPressChange = { pressed = it },
                onTap = {
                    // 开始组合即消费剪贴板候选（打字后不再纠缠；下次复制重新出现）。
                    clipStore?.latestClip = null
                    KeyFeedback.tap()
                    onKey(d) // 未上划 → 点按（拼音组合）；剪贴板消费点也在这里
                },
                onSwipeUp = { KeyFeedback.tap(); onDigit(d) }, // 上划 → 直接上屏数字
            ),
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
fun FuncCol(
    controller: NineKeyController, bar: CandidateBar, modifier: Modifier,
    onKey: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(kbMetrics().gapY9.dp)) {
        RepeatKeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onPress = onBackspace, onSwipeUp = { bar.set(null); controller.clearInputField() }, desc = "退格") {
            BackspaceIcon()
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = onClear) {
            Text("重输", fontSize = fixedSp(16.125f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1f).fillMaxWidth(), KbColors.Gray, onClick = { onKey("0") }) {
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

/** 拼音列：缓冲空→常用符号；有完整音节块→该块音节；否则→声母。每项固定 1/4 高、顶对齐，超出可上下滚动（对齐 web）。
 *  onCommit 接收每次动作产生的候选源（主键盘传 bar::set，展开面板传带自动收起的 helper）。 */
@Composable
fun PinyinCol(
    controller: NineKeyController, onCommit: (CandSource.Assoc?) -> Unit, modifier: Modifier,
    es: Engine,
    onSymbol: (String) -> CandSource.Assoc?,
    onPick: (String) -> CandSource.Assoc?,
    onPin: (String) -> CandSource.Assoc?,
) {
    val rest = engineRest(es)
    // (label, 动作) 列表：符号 / 音节 / 声母（空声母显示"零"）。
    //   remember(es)：es 变（按键）才重建标签+闭包；同一 es 因 bar 等重组时复用旧列表，子树可跳过。
    //   闭包捕获的 onCommit/onSymbol/onPick/onPin 行为恒定（读活状态），复用安全。
    val items: List<Pair<String, () -> Unit>> = remember(es) {
        if (rest.isEmpty()) {
            COMMON_SYMBOLS.map { ch -> ch to { onCommit(onSymbol(ch)) } }
        } else {
            val chunk = engineCurrentChunk(es)
            val init = engineCurrentInit(es)
            if (chunk != null) {
                syllablesOf(controller.scheme, chunk, 8)
                    .filter { init == null || initialOf(controller.scheme, it) == init }
                    .map { syl -> syl to { onCommit(onPick(syl)) } }
            } else {
                initialsOf(controller.scheme, rest)
                    .map { ini -> (if (ini == "") "零" else ini) to { onCommit(onPin(ini)) } }
            }
        }
    }
    LazyColumn(
        modifier.clip(shape).background(KbColors.Gray).padding(4.dp),
    ) {
        // key=标签（符号/音节/声母在各自分支内唯一）：列表重建时按身份复用。
        items(items, key = { it.first }) { (label, action) ->
            Box(
                Modifier.fillParentMaxHeight(0.25f).fillMaxWidth().clickable { KeyFeedback.tap(); action() },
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

/** 底行：符 | 123 | 空格 | 中/英 | 确认（蓝）。空格长按 = 语音 PTT（onPttStart 非空时），松手上滑取消/下滑发送。 */
@Composable
fun Bottom(
    controller: NineKeyController,
    bar: CandidateBar,
    openPanel: (KbPanel) -> Unit,
    modifier: Modifier,
    hasPinyin: Boolean,
    onSpace: () -> Unit,
    onConfirm: () -> Unit,
    onPttStart: (() -> Unit)? = null,
    onPttStop: (() -> Unit)? = null,
    onPttCancel: (() -> Unit)? = null,
    onPttSend: (() -> Unit)? = null,
) {
    val gapX = kbMetrics().gapX9.dp
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gapX)) {
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { openPanel(KbPanel.Symbols) }) {
            Text("符", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { openPanel(KbPanel.Num) }) {
            Text("123", fontSize = fixedSp(16.5f), color = KbColors.CandText)
        }
        PttSpaceKey(
            Modifier.weight(3.49f).fillMaxHeight(), KbColors.Key,
            onSpace = onSpace,
            onPttStart = onPttStart,
            onPttStop = onPttStop,
            onPttCancel = onPttCancel,
            onPttSend = onPttSend,
            desc = "空格",
        ) { MicIcon() }
        KeySurface(Modifier.weight(1.6f).fillMaxHeight(), KbColors.Gray, onClick = { openPanel(KbPanel.Qwerty) }, desc = "中英") {
            LangToggleLabel(activeCn = true) // 九键=中文态：中 激活
        }
        // 右下键随态切换（百度）：有拼音=确认；无拼音=输入框动作（搜索/发送/前往…），无动作则回车箭头。
        val imeAction by ImeStatusBus.imeAction
        val actionLabel = if (hasPinyin) null else editorActionLabel(imeAction)
        KeySurface(Modifier.weight(1.61f).fillMaxHeight(), KbColors.Blue, onClick = onConfirm, desc = actionLabel ?: "确认") {
            when {
                hasPinyin ->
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


