// Deps.kt — 启动依赖（scheme/lexicon/assoc/decoder）：assets 加载 + 顶层 Composable。
//   只在九键消费（九键是唯一需要输入方案/词库/联想表的组件）；加载失败由异常冒泡（IME 层兜底）。
package com.xna.lattice.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalContext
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
        // 状态栏（app 侧）：九键引擎状态发布到 ImeStatusBus（web 顶栏 status 线，仅九键显示；离开九键清空）。
        LaunchedEffect(controller, controller.es, controller.rerank, controller.aiRerank, controller.rerankerState, panel) {
            ImeStatusBus.text.value = if (panel == KbPanel.Nine) {
                statusText(controller.es, d.lexicon, "", controller.rerankedOrder, controller.rerankerState)
            } else ""
        }
        when (panel) {
            KbPanel.Nine -> NineKeyKeyboard(
                controller,
                onNum = { controller.clearAll(); panelFrom = KbPanel.Nine; panel = KbPanel.Num },
                onToggleKb = { controller.clearAll(); panel = KbPanel.Qwerty },
                onSymbols = { controller.clearAll(); panelFrom = KbPanel.Nine; panel = KbPanel.Symbols },
            )
            KbPanel.Qwerty -> QwertyKeyboard(
                host, controller,
                onNum = { panelFrom = KbPanel.Qwerty; panel = KbPanel.Num },
                onToggleKb = { panel = KbPanel.Nine },
                onSymbols = { panelFrom = KbPanel.Qwerty; panel = KbPanel.Symbols },
            )
            KbPanel.Num -> NumKeyboard(
                host, controller,
                onSymbols = { panelFrom = KbPanel.Num; panel = KbPanel.Symbols },
                onBack = { panel = panelFrom },
            )
            KbPanel.Symbols -> SymbolKeyboard(host, onClose = { panel = panelFrom })
        }
    }
}
