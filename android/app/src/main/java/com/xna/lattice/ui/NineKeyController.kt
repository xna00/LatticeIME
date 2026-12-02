// NineKeyController.kt — 九键内部状态闭环（移植自 web/src/ui/NineKeys.tsx 逻辑段）。
//   持有 es（不可变 Engine）+ 组合级撤销栈（外部快照）+ 上屏联想 + 声韵hint开关。
//   AI 重排：maybeRerank 在 engineDispatch/backspace 尾部闭环（异步打分，过期 key 丢弃）。
//   宿主回调（上屏/退格/振动）与用户词频持久化经接口注入，JVM 可测。
package com.xna.lattice.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.core.Assoc
import com.xna.lattice.core.Decoder
import com.xna.lattice.core.El
import com.xna.lattice.core.Engine
import com.xna.lattice.core.EngineAction
import com.xna.lattice.core.RerankerHolder
import com.xna.lattice.core.RerankerStatus
import com.xna.lattice.core.Scheme
import com.xna.lattice.core.UserCounts
import com.xna.lattice.core.assocKeyOf
import com.xna.lattice.core.assocOf
import com.xna.lattice.core.bufferText
import com.xna.lattice.core.bumpCounts
import com.xna.lattice.core.commitText
import com.xna.lattice.core.computeRerankOrder
import com.xna.lattice.core.count
import com.xna.lattice.core.createEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
// 注意：pinyinRaw 在本包 Helpers.kt（ui 层展示函数），非 core

/** 光标控制面板方向盘方向（工具栏 `‹I›` 面板）。 */
enum class CursorDir { Up, Down, Left, Right }

/** IME 宿主：上屏/退格/振动 + 上文读取（LatticeImeService 实现；测试用 fake）。 */
interface NineKeyHost {
    fun commitText(text: String)
    /** 成对插入：插入 text 后光标回退 cursorBack（如「《》」插完光标在中间）；默认实现忽略回退。 */
    fun commitText(text: String, cursorBack: Int) {
        commitText(text)
    }
    fun backspaceChar()
    fun vibrate()
    /** 已上屏上文（光标前文本；AI 重排上下文 + 门控③ 空上文不重排）。 */
    fun contextText(): String
    /** 清空当前输入框全部文本（退格上划手势；IME 层实现，默认空操作）。 */
    fun clearInput() {}
    /** 回车键：触发输入框的编辑器动作（搜索/发送/前往…）；无动作时换行。默认实现仅换行。 */
    fun performImeAction() {
        commitText("\n")
    }

    // ---- 光标控制面板（工具栏 `‹I›`；默认 no-op，IME 层实现走 InputConnection/系统剪贴板）----

    /** 移动光标一格（extend=选择模式：扩展选区）。 */
    fun cursorMove(dir: CursorDir, extend: Boolean) {}
    /** 选择模式开关同步（「开始选择」toggle；IME 层据此重置选区锚点）。 */
    fun cursorSelectingChanged(selecting: Boolean) {}
    /** 跳到光标所在行行首。 */
    fun cursorHome() {}
    /** 跳到光标所在行行尾。 */
    fun cursorEnd() {}
    /** 全选当前输入框文本。 */
    fun cursorSelectAll() {}
    /** 复制：选区（无选区→光标所在行）写入系统剪贴板；返回复制文本（面板剪贴板历史用），失败返回 null。 */
    fun cursorCopy(): String? = null
    /** 粘贴系统剪贴板（替换当前选区）。 */
    fun cursorPaste() {}
    /** 粘贴指定文本（剪贴板历史条目；替换当前选区）。 */
    fun cursorPasteText(text: String) {}
}

/** 用户词频持久化（IME 层用 SharedPreferences；测试用 in-memory）。 */
interface UserStore {
    fun loadCounts(): UserCounts
    fun saveCounts(counts: UserCounts)
}

class NineKeyController(
    val scheme: Scheme,
    val decoder: Decoder,
    private val assoc: Assoc,
    private val host: NineKeyHost,
    private val userStore: UserStore,
    private val scope: CoroutineScope? = null,
) {
    private val engine = createEngine(scheme, decoder)

    var es by mutableStateOf(engine.empty(userStore.loadCounts()))
        private set
    var candExpanded by mutableStateOf(false)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    /** 声韵提示开关：总线共享（MainActivity 设置 ↔ 键盘渲染；持久化见 ImeSettings）。 */
    val keyHints get() = ImeStatusBus.keyHints.value

    // ---- AI 重排状态（暂缓期间字段/方法齐备，默认关；onxx 接入后可用） ----
    /** AI 重排开关：总线共享（MainActivity 设置 ↔ 键盘渲染；持久化见 ImeSettings）。 */
    val aiRerank get() = ImeStatusBus.aiRerank.value
    /** 重排缓存：{ key: 候选集, order: 重排后的索引（null=已评分无重排）}。 */
    var rerank by mutableStateOf<RerankCache?>(null)
        private set
    var rerankerState by mutableStateOf(RerankerHolder.status)
        private set

    /** 模型加载完成/失败后同步状态（Deps 调用；构造时初值可能早于加载完成）。 */
    fun syncRerankerState() { rerankerState = RerankerHolder.status }
    /** 当前上文缓存（渲染期不读 InputConnection；由 maybeRerank 刷新）。 */
    private var editorCache: String = ""

    data class RerankCache(val key: String, val order: List<Int>?)

    /** 候选集 key（含上文）：变 → 允许对新候选集重排。 */
    private val curKey: String get() = candKey(es, editorCache)
    /** 当前生效的重排顺序：仅当开启、且缓存对应当前候选集时才有值（否则原序）。 */
    val rerankedOrder: List<Int>? get() {
        val r = rerank
        return if (aiRerank && r != null && r.key == curKey) r.order else null
    }

    /** 组合撤销栈（外部管理）：elts 快照，backspace 弹栈恢复；上屏/清空时清空。 */
    private val undoStack = mutableListOf<List<El>>()

    val hasPinyin: Boolean get() = es.elts.isNotEmpty()
    val buffer: String get() = bufferText(es)

    /** 关 AI 时清重排缓存（总线开关在 MainActivity 改，本方法由 Deps 观察调用）。 */
    fun clearRerank() { rerank = null }

    /** 清用户词（app「清用户词」按钮触发）：清组合 + 词频归零持久化 + 清重排缓存。 */
    fun resetUserCounts() {
        undoStack.clear()
        val empty = emptyMap<String, Int>()
        userStore.saveCounts(empty)
        es = engine.empty(empty)
        candExpanded = false
        suggestions = emptyList()
        rerank = null
        editorCache = host.contextText()
    }

    /** 候选集变化时（engineDispatch/backspace/clearAll 内调用）触发一次重排。 */
    private fun maybeRerank(next: Engine) {
        val editor = host.contextText()
        editorCache = editor
        val key = candKey(next, editor)
        // 非响应式：模型未就绪 → null → 不重排；就绪后下一次按键自动生效（无需通知/重渲染）。
        val reranker = RerankerHolder.instance
        if (!aiRerank || reranker == null) return
        val prev = rerank
        if (prev != null && prev.key == key) return // 本候选集已评分（有/无重排）
        // 门控③空/弱上下文不重排：LM 的 BOS 先验没校准常用字频率，无上文时会顶生僻/繁体字。
        if (editor.isEmpty()) return
        val cands = next.cands
        if (cands.size < 2) return
        // 门控①只比较「覆盖整个输入」的候选（音节数 = 总槽位 n），不碰部分词。
        val n = slotCount(next, scheme)
        val full = cands.filter { it.syls.size == n }
        if (full.size < 2) return
        // 门控②不碰可信词典命中：首位是用户词 → 尊重既有选择，不动顺序。
        if (count(next.userCounts, cands.first().text) > 0) return
        val myKey = key
        val s = scope ?: return
        val fullText = full.take(50).map { it.text }
        s.launch(Dispatchers.Default) {
            val scores = try { reranker.score(editor, fullText) } catch (_: Exception) { null }
            if (scores == null) return@launch
            val order = computeRerankOrder(cands.map { it.text }, fullText, scores)
            withContext(Dispatchers.Main) {
                if (curKey != myKey) return@withContext // await 期间候选集已变 → 丢弃过期结果
                rerank = RerankCache(myKey, order)
            }
        }
    }

    // ---- 上屏（host 转发 + 更新联想词；纯汉字才有联想，其余为空） ----
    private fun commit(text: String) {
        host.commitText(text)
        suggestions = assocOf(assoc, assocKeyOf(text))
    }

    // ---- 引擎动作（可撤销；上屏/清空统一处理） ----
    private fun engineDispatch(a: EngineAction) {
        val r = es.reduce(a)
        // 候选集变化（el 变了）→ 压撤销栈（外部管理，组合级）。
        if (r.elts !== es.elts) undoStack.add(es.elts)
        // 候选清空（提交完/清空/撤回到空）→ 收起展开面板，露出键盘。
        if (r.cands.isEmpty()) candExpanded = false
        // 全确认（pickWord 把 derive 段全变 confirmChar）→ 上屏并清组合；否则直接落状态。
        val auto = commitText(r)
        val next: Engine
        if (auto != null) {
            undoStack.clear() // 上屏即重置组合级撤销历史
            commit(auto)
            next = r.clear().withCounts(bumpCounts(r.userCounts, auto))
            userStore.saveCounts(next.userCounts)
        } else {
            next = r
        }
        es = next
        // 候选集变化 → 触发重排（AI 重排在事件里闭环；未开启/模型未就绪为 no-op）
        maybeRerank(next)
    }

    fun commitAt(idx: Int) {
        val c = es.cands.getOrNull(idx) ?: return
        host.vibrate()
        engineDispatch(EngineAction.PickWord(c.syls, c.text))
    }

    /** 清空组合（重输/确认拼音/空格无候选）：重置撤销栈 + 引擎清空。 */
    fun clearAll() {
        undoStack.clear()
        val r = es.clear()
        if (r.cands.isEmpty()) candExpanded = false
        es = r
        maybeRerank(r)
    }

    /** 退格上划：清空当前输入框全部文本（九键退格键手势；直接走 host，不碰组合/撤销栈）。 */
    fun clearInputField() {
        host.vibrate()
        host.clearInput()
    }

    fun space() {
        if (buffer.isNotEmpty()) {
            // 重排生效时首候选真实索引是 rerankedOrder[0]（显示首位），不能只 commit(0) 原序首位。
            if (es.cands.isNotEmpty()) {
                commitAt(rerankedOrder?.get(0) ?: 0) // commitAt 内 vibrate——不预先 vibrate，避免双击候选时双振动
            } else {
                host.vibrate()
                clearAll()
            }
        } else {
            host.vibrate()
            commit(" ")
        }
    }

    fun confirmPinyin() {
        host.vibrate()
        if (buffer.isNotEmpty()) {
            val py = pinyinRaw(es, scheme, rerankedOrder)
            clearAll()
            commit(py)
        } else {
            // 无组合 → 回车键：搜索/发送/前往…（随输入框），无动作时换行。
            host.performImeAction()
            suggestions = emptyList()
        }
    }

    fun backspace() {
        host.vibrate()
        // 撤销组合内最后动作（key/pick/pickWord/pinInit）：弹外部撤销栈恢复；空栈 → 删上屏已提交字符。
        val prev = undoStack.removeLastOrNull()
        if (prev != null) {
            val r = es.restore(prev)
            if (r.cands.isEmpty()) candExpanded = false
            es = r
            maybeRerank(r) // 候选集变化 → 触发重排
        } else {
            host.backspaceChar()
            suggestions = emptyList()
            editorCache = host.contextText() // 退格删字：上文变 → 刷新缓存供下次 key
        }
    }

    fun onKey(d: String) {
        host.vibrate()
        if ((d == "0" || d == "1") && es.elts.isEmpty()) { commit(d); return }
        engineDispatch(EngineAction.Key(d))
    }

    fun pick(syl: String) { host.vibrate(); engineDispatch(EngineAction.Pick(syl)) }

    fun pin(initial: String) { host.vibrate(); engineDispatch(EngineAction.PinInit(initial)) }

    fun symbol(ch: String) {
        host.vibrate()
        if (buffer.isNotEmpty()) space()
        commit(ch)
    }

    /** 上划直接上屏数字（有拼音缓冲先上屏首候选再追加数字，同 symbol 语义）。 */
    fun digit(d: String) {
        host.vibrate()
        if (buffer.isNotEmpty()) space()
        commit(d)
    }

    /** 上屏后联想（点词直接上屏并链式联想）；联想上屏也计入用户词频。 */
    fun commitAssoc(word: String) {
        host.vibrate()
        commit(word)
        es = es.withCounts(bumpCounts(es.userCounts, word))
        userStore.saveCounts(es.userCounts)
    }

    fun closeSuggestions() { suggestions = emptyList() }
    fun expandCandidates(v: Boolean) { candExpanded = v }

    /** 纯 UI 动作（面板切换/候选展开等）的按键反馈：统一在这里震动。 */
    fun tap() { host.vibrate() }

    // ---- 光标控制面板（工具栏 `‹I›` toggle：方向盘 + 选择 + 剪贴板；仅 IME 编辑态，不碰候选/联想） ----

    /** 光标控制面板是否打开（工具栏 `‹I›` toggle；打开时键区被面板替换）。 */
    var cursorPanelOpen by mutableStateOf(false)
        private set
    /** 选择模式：「开始选择」toggle；开启后方向键扩展选区（再次点击取消）。 */
    var cursorSelecting by mutableStateOf(false)
        private set
    /** 剪贴板历史（本会话复制内容，去重置顶、上限 MAX_CLIP_HISTORY；「剪贴板」按钮弹出）。 */
    var clipHistory by mutableStateOf<List<String>>(emptyList())
        private set
    /** 剪贴板历史行是否展开（「剪贴板」按钮 toggle）。 */
    var clipHistoryOpen by mutableStateOf(false)
        private set

    /** 工具栏 `‹I›` toggle：进入/退出光标控制面板。进入时清拼音组合并复位选择/历史态。 */
    fun toggleCursorPanel() {
        tap()
        cursorPanelOpen = !cursorPanelOpen
        if (cursorPanelOpen) {
            clearAll()
            cursorSelecting = false
            clipHistoryOpen = false
        }
    }

    /** 「开始选择」toggle：进入/退出选择模式（后续方向键扩展选区）；同步 IME 层选区锚点。 */
    fun toggleCursorSelect() {
        tap()
        cursorSelecting = !cursorSelecting
        host.cursorSelectingChanged(cursorSelecting)
    }

    /** 方向盘移动光标：选择模式下扩展选区（extend 由 host 侧实现）。 */
    fun cursorMove(dir: CursorDir) { tap(); host.cursorMove(dir, cursorSelecting) }

    /** 跳到光标所在行行首。 */
    fun cursorHome() { tap(); host.cursorHome() }

    /** 跳到光标所在行行尾。 */
    fun cursorEnd() { tap(); host.cursorEnd() }

    /** 全选当前输入框文本。 */
    fun cursorSelectAll() { tap(); host.cursorSelectAll() }

    /** 粘贴系统剪贴板（替换当前选区）。 */
    fun cursorPaste() { tap(); host.cursorPaste() }

    /** 面板退格：删光标前一字符（编辑态，不经拼音组合撤销栈）。 */
    fun cursorBackspace() { tap(); host.backspaceChar() }

    /** 面板回车：编辑器动作（无动作换行），同键盘回车键。 */
    fun cursorEnter() { tap(); host.performImeAction() }

    /** 复制（host 写系统剪贴板）；复制结果入本会话剪贴板历史（去重置顶）。 */
    fun cursorCopy() {
        tap()
        val t = host.cursorCopy() ?: return
        if (t.isNotEmpty()) clipHistory = (listOf(t) + clipHistory.filter { it != t }).take(MAX_CLIP_HISTORY)
    }

    /** 粘贴剪贴板历史条目（直接上屏该文本）。 */
    fun cursorPasteHistory(text: String) { tap(); host.cursorPasteText(text) }

    /** 「剪贴板」按钮 toggle：展开/收起剪贴板历史行。 */
    fun toggleClipHistory() { tap(); clipHistoryOpen = !clipHistoryOpen }

    fun closeClipHistory() { clipHistoryOpen = false }

    companion object {
        /** 剪贴板历史上限（本会话；去重置顶）。 */
        const val MAX_CLIP_HISTORY = 20
    }
}
