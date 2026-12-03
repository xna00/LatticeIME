// Deps.kt — 启动依赖（scheme/lexicon/assoc/decoder）：assets 加载 + 顶层 Composable。
//   只在九键消费（九键是唯一需要输入方案/词库/联想表的组件）；加载失败由异常冒泡（IME 层兜底）。
package com.xna.lattice.ui

import android.content.Context
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xna.lattice.R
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
import com.xna.lattice.voice.VoiceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    host: CursorHost,
    userStore: UserStore,
    onControllerReady: (NineKeyController) -> Unit = {},
    /** 左下角「切换输入法」按钮动作（由 IME 服务实现；不进面板/宿主接口，仅根组件使用）。 */
    onImeSwitch: () -> Unit = {},
    /** 收起键盘（工具条最右图标；由 IME 服务实现 requestHideSelf）。 */
    onHideKb: () -> Unit = {},
    /** 语音输入控制器（实验：豆包内部接口；IME 服务持有并传入）。 */
    voice: VoiceController? = null,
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
        // 剪贴板历史（Service 级持久化 store）+ 系统剪贴板监听：任何 App 复制文本/图片自动入历史。
        val clipStore = remember { ClipboardStore.create(context.applicationContext) }
        DisposableEffect(clipStore) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val listener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
                val clip = cm.primaryClip?.takeIf { it.itemCount > 0 } ?: return@OnPrimaryClipChangedListener
                val item = clip.getItemAt(0)
                when {
                    clip.description.hasMimeType("image/*") -> {
                        // 图片：后台解码 + 缩放缩略图（~256px）+ PNG 落盘；失败忽略。
                        val id = "img_${System.currentTimeMillis()}"
                        scope.launch(Dispatchers.IO) {
                            val bmp = runCatching {
                                item.uri?.let { uri ->
                                    context.contentResolver.openInputStream(uri)?.use {
                                        android.graphics.BitmapFactory.decodeStream(it)
                                    }
                                }
                            }.getOrNull() ?: return@launch
                            val scaled = scaleImage(bmp, 256)
                            val out = java.io.ByteArrayOutputStream()
                            scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, out)
                            val bytes = out.toByteArray()
                            scaled.recycle(); bmp.recycle()
                            // history 是 Compose 快照状态：写回须在主线程（IO 写不合规；且主线程串行化
                            // 消除连续两次图片入库的读改写竞态）。文件写小（256px PNG），主线程可接受。
                            withContext(Dispatchers.Main) { clipStore.addImage(id, bytes) }
                        }
                    }
                    clip.description.hasMimeType("text/*") ->
                        item.coerceToText(context)?.toString()?.let { clipStore.addText(it) }
                    // 其余（纯 Intent/非文本 uri）不入历史。
                }
            }
            cm.addPrimaryClipChangedListener(listener)
            onDispose { cm.removePrimaryClipChangedListener(listener) }
        }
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
        // AI 开关已移至 MainActivity（总线）：关 → 清重排缓存（同旧 toggleAiRerank 语义）。
        LaunchedEffect(controller.aiRerank) {
            if (!controller.aiRerank) controller.clearRerank()
        }
        // 当前面板 + 覆盖面板来源栈（「返回/关闭」弹栈回源；覆盖面板可嵌套：数字→符号→返回数字→返回回底层）。
        var panel by remember { mutableStateOf(KbPanel.Nine) }
        val panelStack = remember { mutableListOf<KbPanel>() }
        // 输入法关闭（Lifecycle ON_PAUSE = LatticeImeService.onFinishInputView）：面板回九键、清来源栈，
        //   键盘重开不再停留在旧面板（emoji/设置/光标/剪贴板）。用 Compose 侧 Lifecycle，无需 Service 发信号。
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val obs = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) { panel = KbPanel.Nine; panelStack.clear() }
            }
            lifecycle.addObserver(obs)
            onDispose { lifecycle.removeObserver(obs) }
        }
        // 集中式切面板：覆盖面板（数字/符号/emoji/设置）压栈来源；emoji 从 123 进不入栈（返回回 123 的来源，
        // 用户要求「123 不用返回 emoji 面板」）。剪贴板从光标面板进也 replaceState：光标面板只是入口，
        // 剪贴板返回直接回来源（不回光标面板）。九键切走的 clearAll 在 NineKeyKeyboard 内部（九键的事九键管）。
        val openPanel: (KbPanel) -> Unit = { p ->
            val isOverlay = p == KbPanel.Num || p == KbPanel.Symbols || p == KbPanel.Emoji || p == KbPanel.Settings || p == KbPanel.Cursor || p == KbPanel.Clip || p == KbPanel.Voice
            if (isOverlay && !(p == KbPanel.Emoji && panel == KbPanel.Num) && !(p == KbPanel.Clip && panel == KbPanel.Cursor)) panelStack.add(panel)
            panel = p
        }
        // 覆盖面板「返回/关闭」：弹栈回源（栈空兜底回九键）。
        val closeOverlay: () -> Unit = { panel = panelStack.removeLastOrNull() ?: KbPanel.Nine }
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
            // 气泡区：高 BUBBLE_ZONE，透明占位。像面板一样按 KbPanel 显示不同内容：
            //   九键 → PinyinBubble（气泡 fillMaxHeight 撑满、底贴面板顶、左贴屏、周围透出底层）；
            //   其它面板暂不需要气泡 → null。显示内容仍由 PinyinBubble 自决（无拼音时为空）。
            Box(Modifier.fillMaxWidth().height(BUBBLE_ZONE_DP.dp)) {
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
                    setPanel = openPanel,
                    onHideKb = onHideKb,
                    voice = voice,
                )
                KbPanel.Qwerty -> QwertyKeyboard(
                    host, controller,
                    setPanel = openPanel,
                    onHideKb = onHideKb,
                )
                KbPanel.Num -> NumKeyboard(
                    host, controller,
                    setPanel = openPanel,
                    onBack = closeOverlay,
                    onHideKb = onHideKb,
                )
                KbPanel.Symbols -> SymbolKeyboard(host, onClose = closeOverlay)
                KbPanel.Emoji -> EmojiKeyboard(host, onClose = closeOverlay)
                KbPanel.Settings -> SettingsPanel(host, onClose = closeOverlay)
                KbPanel.Cursor -> CursorPanel(controller.cursor, controller, onClose = closeOverlay, onOpenClip = { openPanel(KbPanel.Clip) })
                KbPanel.Clip -> ClipboardPanel(host, clipStore, onClose = closeOverlay)
                KbPanel.Voice -> VoicePanel(voice, controller, host, onClose = closeOverlay)
                }
                // 底部 nav 空白盒（高度 = 导航栏）：原由各面板 padding 占位，改为统一空白盒，
                //   空白区左下角放「切换输入法」图标（开关控制）。
                Box(
                    Modifier.fillMaxWidth().height(navBarBottomDp()).padding(horizontal = kbGapX()),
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

/** 地球图标（切换输入法）：百度 intl_keymap_select_icon_earth 实心经纬地球。 */
@Composable
private fun ImeSwitchIcon(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.bd_globe), contentDescription = null, modifier = modifier)
}

/** 等比缩到位图长边 ≤ maxPx（剪贴板图片缩略图；返回新位图，原图不回收）。 */
private fun scaleImage(src: android.graphics.Bitmap, maxPx: Int): android.graphics.Bitmap {
    val w = src.width; val h = src.height
    if (w <= maxPx && h <= maxPx) return src
    val scale = maxPx.toFloat() / maxOf(w, h)
    return android.graphics.Bitmap.createScaledBitmap(src, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
}
