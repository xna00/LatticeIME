// NineKeyController.kt — 九键内部状态闭环（移植自 web/src/ui/NineKeys.tsx 逻辑段）。
//   持有 es（不可变 Engine）+ 组合级撤销栈（外部快照）+ 上屏联想 + 声韵hint开关。
//   AI 重排：maybeRerank 在 engineDispatch/backspace 尾部闭环（异步打分，过期 key 丢弃）。
//   宿主回调（上屏/退格/振动）与用户词频持久化经接口注入，JVM 可测。
//   光标控制面板（选择模式/分发）拆到 CursorController.kt（独立关注点）；本类只做引擎编排 + 重排。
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
import com.xna.lattice.core.Lexicon
import com.xna.lattice.core.RerankerHolder
import com.xna.lattice.core.RerankerStatus
import com.xna.lattice.core.Scheme
import com.xna.lattice.core.USER_WORD_W
import com.xna.lattice.core.UserCounts
import com.xna.lattice.core.assocKeyOf
import com.xna.lattice.core.assocOf
import com.xna.lattice.core.bufferText
import com.xna.lattice.core.bumpCounts
import com.xna.lattice.core.commitText
import com.xna.lattice.core.computeRerankOrder
import com.xna.lattice.core.count
import com.xna.lattice.core.createDecoder
import com.xna.lattice.core.createEngine
import com.xna.lattice.core.createLexicon
import com.xna.lattice.core.mergeLexicon
import com.xna.lattice.core.withWord
import com.xna.lattice.core.wordsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
// 注意：pinyinRaw 在本包 Helpers.kt（ui 层展示函数），非 core

/** IME 宿主：上屏/退格/振动 + 上文读取（LatticeImeService 实现；测试用 fake）。光标面板见 CursorHost。 */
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
}

/** 用户词频持久化（IME 层用 SharedPreferences；测试用 in-memory）。 */
interface UserStore {
    fun loadCounts(): UserCounts
    fun saveCounts(counts: UserCounts)
    /** 用户词库（学过的词组）：lexicon 同格式 TSV 行（code\tsyls\tword\tweight）；无则空串。 */
    fun loadUserLexicon(): String
    fun saveUserLexicon(tsv: String)
}

class NineKeyController(
    val scheme: Scheme,
    val decoder: Decoder,
    private val assoc: Assoc,
    private val host: CursorHost,
    private val userStore: UserStore,
    private val scope: CoroutineScope? = null,
) {
    // 静态词库（用户词库合并基）+ 用户词库（学过的词组）：合并词典才是解码查询用的词典。
    private val staticLexicon: Lexicon = decoder.lexicon
    private var userLexiconTsv: String = userStore.loadUserLexicon()
    private var userLexicon: Lexicon = createLexicon(userLexiconTsv)
    private var effDecoder: Decoder = createDecoder(mergeLexicon(staticLexicon, userLexicon), scheme)
    private var engine = createEngine(scheme, effDecoder)

    /** 光标控制面板（状态 + 分发）——独立关注点，从本类拆出（CursorController.kt）。 */
    val cursor = CursorController(host)

    var es by mutableStateOf(engine.empty(userStore.loadCounts()))
        private set
    var candExpanded by mutableStateOf(false)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    /** 邮箱域名候选（上屏 `@` 后显示；空=不显示）。与中文联想分开，避免互相覆盖。 */
    var emailSuggestions by mutableStateOf<List<String>>(emptyList())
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

    /** 清用户词（app「清用户词」按钮触发）：清组合 + 词频归零持久化 + 清用户词库 + 清重排缓存。 */
    fun resetUserCounts() {
        undoStack.clear()
        val empty = emptyMap<String, Int>()
        userStore.saveCounts(empty)
        userStore.saveUserLexicon("")
        userLexiconTsv = ""
        userLexicon = createLexicon("")
        effDecoder = createDecoder(mergeLexicon(staticLexicon, userLexicon), scheme)
        engine = createEngine(scheme, effDecoder)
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
            val counts = bumpCounts(r.userCounts, auto)
            userStore.saveCounts(counts)
            // 学词组（多字新词 → 用户词库并重建引擎）；上屏后 es 由当前引擎重建（elts 空）。
            learnPhrase(r.elts, auto)
            next = engine.empty(counts)
        } else {
            next = r
        }
        es = next
        // 候选集变化 → 触发重排（AI 重排在事件里闭环；未开启/模型未就绪为 no-op）
        maybeRerank(next)
    }

    /**
     * 学词组：整段上屏 ≥2 字、且静态/用户词库均无此码词 → 记入用户词库（lexicon TSV）并重建引擎。
     * 学过的词组再次上屏不重复记录（词频 bumpCounts 已覆盖）。
     */
    private fun learnPhrase(elts: List<El>, text: String) {
        if (text.length < 2) return
        val key = elts.joinToString("") { it.code }
        val syls = elts.joinToString(" ") { (it as El.ConfirmChar).syl }
        if (wordsOf(staticLexicon, key).any { it.text == text }) return
        if (wordsOf(userLexicon, key).any { it.text == text }) return
        val line = "$key\t$syls\t$text\t$USER_WORD_W"
        userLexiconTsv = if (userLexiconTsv.isEmpty()) line else "$userLexiconTsv\n$line"
        userStore.saveUserLexicon(userLexiconTsv)
        userLexicon = createLexicon(userLexiconTsv)
        // 增量并入合并词典（O(1)，替代全库复制 mergeLexicon）：学习新词立即生效，上屏不卡。
        val merged = effDecoder.lexicon.withWord(key, syls, text, USER_WORD_W)
        effDecoder = createDecoder(merged, scheme)
        engine = createEngine(scheme, effDecoder)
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

    /** 剪贴板候选上屏（=粘贴）：直接 commitText，不触发联想/学词组；调用方负责消费（重置 latestClip）。 */
    fun pasteClipText(text: String) {
        host.vibrate()
        host.commitText(text)
    }

    fun closeSuggestions() { suggestions = emptyList() }

    /** 文本上屏后调用：`@` → 显示邮箱域名候选；其它字符 → 清空（域名候选只在刚上屏 @ 后有效）。 */
    fun onTextCommitted(text: String) {
        emailSuggestions = if (text.endsWith("@")) EMAIL_SUFFIXES else emptyList()
    }

    /** 点邮箱域名：补全到光标处（纯 editor，不触发中文联想/词频）。 */
    fun pickEmailDomain(domain: String) {
        host.vibrate()
        host.commitText(domain)
        emailSuggestions = emptyList()
    }

    fun clearEmailSuggestions() { emailSuggestions = emptyList() }

    /** 清空顶栏候选（普通联想 + 邮箱；剪贴板候选由 UI 侧清）。 */
    fun clearTopBarSuggestions() {
        suggestions = emptyList()
        emailSuggestions = emptyList()
    }
    fun expandCandidates(v: Boolean) { candExpanded = v }

    /** 纯 UI 动作（面板切换/候选展开等）的按键反馈：统一在这里震动。 */
    fun tap() { host.vibrate() }

    /** 进入/离开光标控制面板统一复位：清拼音组合 + 复位选择模式（面板自管状态）。 */
    fun resetCursorPanel() {
        clearAll()
        cursor.reset()
    }
}
