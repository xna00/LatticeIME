// Deps.kt — 启动依赖（scheme/lexicon/assoc/decoder）加载 + IME 顶层 Composable。
package com.xna.lattice.ui

import android.content.Context
import android.util.Log
import java.io.FileInputStream
import java.nio.channels.FileChannel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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
import com.xna.lattice.core.createMmapLexicon
import com.xna.lattice.core.loadReranker
import com.xna.lattice.core.parseModelJson
import com.xna.lattice.core.parseScheme
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.MainActivity
import com.xna.lattice.voice.VoiceController
import kotlinx.coroutines.CancellationException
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

/** 从 assets 加载依赖（lexicon.bin/syllables.json/assoc.tsv——共享 data/ 真源）。IO 线程调用。 */
fun loadDeps(context: Context): ImeDeps {
    val scheme = parseScheme(readAsset(context, "syllables.json"))
    val lexicon = loadLexicon(context)
    val assoc = createAssoc(readAsset(context, "assoc.tsv"))
    return ImeDeps(scheme, lexicon, assoc, createDecoder(lexicon, scheme))
}

private fun readAsset(context: Context, name: String): String =
    context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

/** 静态词库：mmap data/lexicon.bin（APK 内未压缩 asset，file-backed 不进 Dalvik heap）。
 *  APK 只打包 .bin（build.gradle 排除 .tsv），失败即抛（调用方降级为失败重试）。 */
private fun loadLexicon(context: Context): Lexicon {
    val afd = context.assets.openFd("lexicon.bin")
    val buf = try {
        val fis = FileInputStream(afd.fileDescriptor)
        try {
            fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
        } finally {
            fis.close()
        }
    } finally {
        afd.close()
    }
    return createMmapLexicon(buf)
}

/** 加载 AI 重排器（lm_step.ort + cfg + vocab——共享 data/rerank 真源）。IO 线程调用；失败抛异常。 */
private fun loadRerankerAsset(context: Context) {
    if (RerankerHolder.status == RerankerStatus.Ready) return   // 幂等：已加载（进程内只读一次 8MB 模型）
    val model = context.assets.open("rerank/lm_step.ort").use { it.readBytes() }
    val cfg = parseModelJson(readAsset(context, "rerank/model.json"))
    val vocabJson = Json.parseToJsonElement(readAsset(context, "rerank/vocab.json")).jsonObject
    val tokens = vocabJson.getValue("tokens").jsonArray.map { it.jsonPrimitive.content }
    RerankerHolder.instance = loadReranker(model, cfg, tokens)
    RerankerHolder.status = RerankerStatus.Ready
}

/** 依赖进程级缓存：loadDeps 只执行一次（IME 服务预热 + 键盘复用）；词库为 mmap（不重复解析）。 */
object DepsCache {
    @Volatile private var cached: ImeDeps? = null

    /** 已加载的 deps（未加载返回 null）；UI 首次读它避免不必要加载态。 */
    fun ready(): ImeDeps? = cached

    /** 幂等加载：成功缓存后直接返回；重复调用不再解析。Default/IO 线程调用。 */
    fun load(context: Context): ImeDeps =
        cached ?: synchronized(this) { cached ?: loadDeps(context).also { cached = it } }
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
    // 依赖进程级缓存：预热后 ready() 立即返回，弹键盘无加载态；失败置 failed（UI 点重试）。
    //   key=retry：失败重试时重启 produceState 重新 load（成功则 value 非空触发重组）。
    var retry by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val deps by produceState<ImeDeps?>(initialValue = DepsCache.ready(), retry) {
        value = value ?: try {
            // CPU 密集（13MB TSV 解析）用 Default（IO 是文件/网络池，CPU 重活不该占它）。
            withContext(Dispatchers.Default) { DepsCache.load(context) }
                .also { failed = false }   // 成功复位：状态自洽（d!=null 时虽无人读，但避免 stale）
        } catch (e: CancellationException) {
            throw e   // 正常取消（键盘收起）：透传，不算失败
        } catch (e: Throwable) {
            // 含 OOM(Error)/数据错误：降级到"失败重试"而非崩溃（OutOfMemoryError 是 Error，Exception 抓不到）
            failed = true
            null
        }
    }
    val d = deps
    if (d == null) {
        // 未就绪/失败：只占位（高度同键盘，无 loading 动画）。预热在 IME onCreate，
        //   正常场景此处几乎不出现（仅进程重启后首次弹键盘时短暂空白）；失败时给重试入口。
        val m = kbMetrics()
        Box(
            Modifier.fillMaxWidth()
                .padding(top = BUBBLE_ZONE_DP.dp, bottom = navBarBottomDp())
                .height(m.totalH.dp)
                .background(KbColors.Bg),
            contentAlignment = Alignment.Center,
        ) {
            if (failed) Text(
                "词库加载失败，点击重试", color = KbColors.Sub, fontSize = fixedSp(11f),
                // 不重置 failed：重试期间仍显示文字，不再闪空白（失败则一直挂着）。
                modifier = Modifier.clickable { retry++ },
            )
        }
    } else {
        val scope = rememberCoroutineScope()
        val controller = remember(d) { NineKeyController(d.scheme, d.decoder, d.assoc, host, userStore, scope = scope) }
        LaunchedEffect(controller) { onControllerReady(controller) }
        // AI 重排器：后台加载（8MB 模型）；失败降级（保持原序，不崩溃）。
        //   模型状态全局 RerankerHolder，九键面板的状态栏/重排直接读它，无需回写 controller。
        LaunchedEffect(Unit) {
            try {
                withContext(Dispatchers.IO) { loadRerankerAsset(context) }
            } catch (e: Throwable) {
                // 含 UnsatisfiedLinkError/ExceptionInInitializerError（ORT 版本/ABI 不匹配时抛 Error）：
                //   用 Throwable 才能降级而不是崩键盘，并留日志定位。
                Log.w("LatticeReranker", "重排器加载失败（降级：保持原序）", e)
                RerankerHolder.instance = null
                RerankerHolder.status = RerankerStatus.Failed
            }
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
            if (p.isOverlay && !(p == KbPanel.Emoji && panel == KbPanel.Num) && !(p == KbPanel.Clip && panel == KbPanel.Cursor)) panelStack.add(panel)
            panel = p
        }
        // 覆盖面板「返回/关闭」：弹栈回源（栈空兜底回九键）。
        val closeOverlay: () -> Unit = { panel = panelStack.removeLastOrNull() ?: KbPanel.Nine }
        // 左下角「切换输入法」按钮开关（app 主界面设置；ImeSettings 已在 onCreate 载入）。
        // 读总线状态：AppScreen 改动即时触发本窗口重组（无需重开键盘）。
        val showImeSwitch by ImeStatusBus.showImeSwitch
        // 拼音串气泡区（按流，像底部 Nav 一样占位）+ 面板 + 底部 nav 空白盒。
        //   根 Column 不设背景（整根透明）：顶部气泡区透明（气泡悬浮、周围透出底层 App，
        //   对齐百度）；面板/Nav 各自 background(Bg)。insets 不含气泡区（App 只压缩到面板顶）。
        Column(Modifier.fillMaxWidth()) {
            // 气泡区：透明占位，高度 = BUBBLE_ZONE_DP（与 onComputeInsets 的 bubblePx 对齐）。
            //   气泡本体写在 NineKeyKeyboard 内，用负 offset 画进本区；归九键面板所有，Deps 不再跨面板分派。
            Box(Modifier.fillMaxWidth().height(BUBBLE_ZONE_DP.dp))
            // 键盘面板 + 底部 nav 空白盒，外包一层 Box：PTT 录音浮层（仅九键/QWERTY）盖在其上，
            //   拦截其它按键；语音面板自绘反馈，不叠此层。matchParentSize 撑满键盘区（含 nav）。
            Box(Modifier.fillMaxWidth().background(KbColors.Bg)) {
                Column(Modifier.fillMaxWidth()) {
                    when (panel) {
                    KbPanel.Nine -> NineKeyKeyboard(
                        controller,
                        setPanel = openPanel,
                        lexicon = d.lexicon,
                        onHideKb = onHideKb,
                        voice = voice,
                    )
                    KbPanel.Qwerty -> QwertyKeyboard(
                        host, controller,
                        setPanel = openPanel,
                        onHideKb = onHideKb,
                        voice = voice,
                    )
                    KbPanel.Num -> NumKeyboard(
                        host, controller,
                        setPanel = openPanel,
                        onBack = closeOverlay,
                        onHideKb = onHideKb,
                    )
                    KbPanel.Symbols -> SymbolKeyboard(host, onClose = closeOverlay)
                    KbPanel.Emoji -> EmojiKeyboard(host, onClose = closeOverlay)
                    KbPanel.Settings -> SettingsPanel(onClose = closeOverlay)
                    KbPanel.Cursor -> CursorPanel(controller.cursor, controller, onClose = closeOverlay, onOpenClip = { openPanel(KbPanel.Clip) })
                    KbPanel.Clip -> ClipboardPanel(host, onClose = closeOverlay)
                    KbPanel.Voice -> VoicePanel(voice, controller, host, onClose = closeOverlay)
                    KbPanel.Ai -> AiPanel(onClose = closeOverlay)
                    KbPanel.Phrase -> PhrasePanel(
                        host,
                        onClose = closeOverlay,
                        onEdit = {
                            // 跳转前先收起键盘：设置页不再被 IME 窗口盖住（Activity 已在前台，系统不会自动收）。
                            onHideKb()
                            context.startActivity(MainActivity.phraseIntent(context))
                        },
                    )
                    }
                    // 底部 nav 空白盒（高度 = 导航栏）：原由各面板 padding 占位，改为统一空白盒，
                    //   空白区左下角放「切换输入法」图标（开关控制）。
                    Box(
                        Modifier.fillMaxWidth().height(navBarBottomDp()).padding(horizontal = kbGapX()),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        // 点击区 = 最大尺寸：不超过 NAV_BTN_DP，也不超过当前 nav 高度（nav 高度可调：
                        //   navBarBottomDp() 随 ImeStatusBus.navHeightDp 变化）。nav 调低时自动收缩不溢出，
                        //   调高时保持 26dp 不铺满——底角小方块防误触，图标 18dp 居中。
                        val navBtnSize = minOf(NAV_BTN_DP.dp, navBarBottomDp())
                        if (showImeSwitch) {
                            Box(
                                Modifier.size(navBtnSize)
                                    .clickable { KeyFeedback.tap(); onImeSwitch() }
                                    .semantics { contentDescription = "切换输入法" },
                                contentAlignment = Alignment.Center,
                            ) {
                                ImeSwitchIcon(Modifier.size(18.dp))
                            }
                        }
                        // 右下角「常用语」按钮：点开常用语面板（开着点=关回来源，toggle）。
                        Box(
                            Modifier.size(navBtnSize).align(Alignment.CenterEnd)
                                .clickable { KeyFeedback.tap(); if (panel == KbPanel.Phrase) closeOverlay() else openPanel(KbPanel.Phrase) }
                                .semantics { contentDescription = "常用语" },
                            contentAlignment = Alignment.Center,
                        ) {
                            PhraseIcon(Modifier.size(18.dp))
                        }
                    }
                }
                if (panel == KbPanel.Nine || panel == KbPanel.Qwerty) {
                    VoicePttOverlay(voice, Modifier.matchParentSize())
                }
            }
        }
    }
}

