// Deps.kt — 启动依赖（scheme/lexicon/assoc/decoder）：assets 加载 + 顶层 Composable。
//   只在九键消费（九键是唯一需要输入方案/词库/联想表的组件）；加载失败由异常冒泡（IME 层兜底）。
package com.xna.lattice.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.core.Assoc
import com.xna.lattice.core.Decoder
import com.xna.lattice.core.Lexicon
import com.xna.lattice.core.RerankerHolder
import com.xna.lattice.core.RerankerStatus
import com.xna.lattice.core.Scheme
import com.xna.lattice.core.createAssoc
import com.xna.lattice.core.createDecoder
import com.xna.lattice.core.createLexicon
import com.xna.lattice.core.loadReranker
import com.xna.lattice.core.parseModelJson
import com.xna.lattice.core.parseScheme
import com.xna.lattice.ImeStatusBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 九键运行所需静态依赖（不可变；加载后永不变）。 */
data class ImeDeps(
    val scheme: Scheme,
    val lexicon: Lexicon,
    val assoc: Assoc,
    val decoder: Decoder,
)

/** 从 assets 加载依赖（lexicon.tsv/syllables.json/assoc.tsv——共享 data/ 真源）。IO 线程调用。 */
fun loadDeps(context: Context): ImeDeps {
    val scheme = parseScheme(readAsset(context, "syllables.json"))
    val lexicon = createLexicon(readAsset(context, "lexicon.tsv"))
    val assoc = createAssoc(readAsset(context, "assoc.tsv"))
    return ImeDeps(scheme, lexicon, assoc, createDecoder(lexicon, scheme))
}

private fun readAsset(context: Context, name: String): String =
    context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

/** 加载 AI 重排器（lm_step.ort + cfg + vocab——共享 data/rerank 真源）。IO 线程调用；失败抛异常。 */
private fun loadRerankerAsset(context: Context) {
    val model = context.assets.open("rerank/lm_step.ort").use { it.readBytes() }
    val cfg = parseModelJson(readAsset(context, "rerank/model.json"))
    val vocabJson = Json.parseToJsonElement(readAsset(context, "rerank/vocab.json")).jsonObject
    val tokens = vocabJson.getValue("tokens").jsonArray.map { it.jsonPrimitive.content }
    RerankerHolder.instance = loadReranker(model, cfg, tokens)
    RerankerHolder.status = RerankerStatus.Ready
}

/** IME 顶层 Composable：加载依赖（后台）→ 建控制器 → 面板切换（九键/QWERTY/数字/符号）。 */
@Composable
fun LatticeImeRoot(
    host: NineKeyHost,
    userStore: UserStore,
    onControllerReady: (NineKeyController) -> Unit = {},
    /** 左下角「切换输入法」按钮动作（由 IME 服务实现；不进面板/宿主接口，仅根组件使用）。 */
    onImeSwitch: () -> Unit = {},
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
) {
    val context = LocalContext.current
    val deps by produceState<ImeDeps?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadDeps(context) }
    }
    val d = deps
    if (d == null) {
        Box(Modifier.fillMaxSize().background(KbColors.Bg), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = KbColors.Blue)
        }
    } else {
        val scope = rememberCoroutineScope()
        val controller = remember(d) { NineKeyController(d.scheme, d.decoder, d.assoc, host, userStore, scope = scope) }
        LaunchedEffect(controller) { onControllerReady(controller) }
        // AI 重排器：后台加载（8MB 模型）；失败降级（保持原序，不崩溃）。
        //   deps 就绪后启动（controller 已建）：加载完成同步 rerankerState，避免构造时竞态。
        LaunchedEffect(Unit) {
            try {
                withContext(Dispatchers.IO) { loadRerankerAsset(context) }
            } catch (_: Exception) {
                RerankerHolder.instance = null
                RerankerHolder.status = RerankerStatus.Failed
            }
            controller.syncRerankerState()
        }
        // app「清用户词」信号 → 九键清空 userCounts（含持久化）。
        LaunchedEffect(ImeStatusBus.resetUser.value) {
            if (ImeStatusBus.resetUser.value > 0) controller.resetUserCounts()
        }
        // 当前面板 + num/symbols 覆盖面板的来源（供「返回」回去）。
        var panel by remember { mutableStateOf(KbPanel.Nine) }
        var panelFrom by remember { mutableStateOf(KbPanel.Nine) }
        // 左下角「切换输入法」按钮开关（app 主界面设置；ImeSettings 已在 onCreate 载入）。
        // 读总线状态：AppScreen 改动即时触发本窗口重组（无需重开键盘）。
        val showImeSwitch by ImeStatusBus.showImeSwitch
        // 状态栏（app 侧）：九键引擎状态发布到 ImeStatusBus（web 顶栏 status 线，仅九键显示；离开九键清空）。
        LaunchedEffect(controller, controller.es, controller.rerank, controller.aiRerank, controller.rerankerState, panel) {
            ImeStatusBus.text.value = if (panel == KbPanel.Nine) {
                statusText(controller.es, d.lexicon, "", controller.rerankedOrder, controller.rerankerState)
            } else ""
        }
        // 拼音串气泡区（按流，像底部 Nav 一样占位）+ 面板 + 底部 nav 空白盒。
        //   根 Column 不设背景（整根透明）：顶部气泡区透明（气泡悬浮、周围透出底层 App，
        //   对齐百度）；面板/Nav 各自 background(Bg)。insets 不含气泡区（App 只压缩到面板顶）。
        Column(Modifier.fillMaxWidth()) {
            // 气泡区：高度随 panel（九键=BUBBLE_ZONE、其它=0，方案B：气泡区透明不遮挡，App 压缩到其下）。
            //   像面板一样按 KbPanel 显示内容：九键 → PinyinBubble；其它面板 → null。
            //   同步气泡区高度到 ImeStatusBus（service.onComputeInsets 据此返回对应 insets）。
            LaunchedEffect(panel) {
                ImeStatusBus.bubbleZoneDp.value = if (panel == KbPanel.Nine) BUBBLE_ZONE_DP else 0f
            }
            Box(Modifier.fillMaxWidth().height(if (panel == KbPanel.Nine) BUBBLE_ZONE_DP.dp else 0.dp)) {
                when (panel) {
                    KbPanel.Nine -> PinyinBubble(
                        controller, Modifier.align(Alignment.BottomStart).fillMaxHeight()
                    )
                    else -> Unit
                }
            }
            Column(Modifier.fillMaxWidth().background(KbColors.Bg)) {
                when (panel) {
                KbPanel.Nine -> NineKeyKeyboard(
                    controller,
                    onNum = { controller.clearAll(); panelFrom = KbPanel.Nine; panel = KbPanel.Num },
                    onToggleKb = { controller.clearAll(); panel = KbPanel.Qwerty },
                    onSymbols = { controller.clearAll(); panelFrom = KbPanel.Nine; panel = KbPanel.Symbols },
                    onHideKb = onHideKb,
                )
                KbPanel.Qwerty -> QwertyKeyboard(
                    host, controller,
                    onNum = { panelFrom = KbPanel.Qwerty; panel = KbPanel.Num },
                    onToggleKb = { panel = KbPanel.Nine },
                    onSymbols = { panelFrom = KbPanel.Qwerty; panel = KbPanel.Symbols },
                    onHideKb = onHideKb,
                )
                KbPanel.Num -> NumKeyboard(
                    host, controller,
                    onSymbols = { panelFrom = KbPanel.Num; panel = KbPanel.Symbols },
                    onBack = { panel = panelFrom },
                    onHideKb = onHideKb,
                )
                KbPanel.Symbols -> SymbolKeyboard(host, onClose = { panel = panelFrom })
                }
                // 底部 nav 空白盒（高度 = 导航栏）：原由各面板 padding 占位，改为统一空白盒，
                //   空白区左下角放「切换输入法」图标（开关控制）。
                Box(
                    Modifier.fillMaxWidth().height(navBarBottomDp()).padding(horizontal = GAP_DP.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (showImeSwitch) {
                        Box(
                            Modifier.fillMaxHeight().aspectRatio(1f)
                                .clickable { onImeSwitch() }
                                .semantics { contentDescription = "切换输入法" },
                            contentAlignment = Alignment.Center,
                        ) {
                            ImeSwitchIcon(Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 地球图标（切换输入法）：外圆 + 经线椭圆 + 赤道/南北回归线。 */
@Composable
private fun ImeSwitchIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val r = minOf(size.width, size.height) / 2f - stroke / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f
        // 外圆
        drawCircle(KbColors.Sub, radius = r, center = Offset(cx, cy), style = Stroke(width = stroke))
        // 经线：竖椭圆
        drawOval(
            KbColors.Sub,
            topLeft = Offset(cx - r * 0.45f, cy - r),
            size = Size(r * 0.9f, r * 2f),
            style = Stroke(width = stroke),
        )
        // 赤道
        drawLine(KbColors.Sub, Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth = stroke)
        // 南北回归线（半宽）
        val dy = r * 0.5f
        val dx = r * 0.866f
        drawLine(KbColors.Sub, Offset(cx - dx, cy - dy), Offset(cx + dx, cy - dy), strokeWidth = stroke)
        drawLine(KbColors.Sub, Offset(cx - dx, cy + dy), Offset(cx + dx, cy + dy), strokeWidth = stroke)
    }
}
