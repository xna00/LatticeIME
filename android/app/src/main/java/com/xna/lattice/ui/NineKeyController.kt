// NineKeyController.kt — 九键引擎编排：不持有会话状态（es/撤销栈/重排/上文由九键面板 remember(session) 持有并显式传入）。
//   宿主回调与用户词频持久化经接口注入（JVM 可测）；光标控制面板拆到 CursorController.kt。
package com.xna.lattice.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import com.xna.lattice.ImeStatusBus
import com.xna.lattice.core.Assoc
import com.xna.lattice.core.Decoder
import com.xna.lattice.core.El
import com.xna.lattice.core.Engine
import com.xna.lattice.core.EngineAction
import com.xna.lattice.core.Lexicon
import com.xna.lattice.core.RerankerHolder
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
// 注意：pinyinRaw / candKey / slotCount 在本包 Helpers.kt（ui 层展示函数），非 core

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
    // 合并词典（静态基 + 用户词库）才是解码查询用的词典。
    private val staticLexicon: Lexicon = decoder.lexicon
    private var userLexiconTsv: String = userStore.loadUserLexicon()
    private var userLexicon: Lexicon = createLexicon(userLexiconTsv)
    private var effDecoder: Decoder = createDecoder(mergeLexicon(staticLexicon, userLexicon), scheme)
    private var engine = createEngine(scheme, effDecoder)

    /** 光标控制面板（状态 + 分发）——独立关注点，从本类拆出（CursorController.kt）。 */
    val cursor = CursorController(host)

    /** 声韵提示开关：总线共享（MainActivity 设置 ↔ 键盘渲染；持久化见 ImeSettings）。 */
    val keyHints get() = ImeStatusBus.keyHints.value
    /** AI 重排开关：总线共享（MainActivity 设置 ↔ 键盘渲染；持久化见 ImeSettings）。 */
    val aiRerank get() = ImeStatusBus.aiRerank.value

    data class RerankCache(val key: String, val order: List<Int>?)

    /** 会话状态句柄：只为减少内部转发；生命周期由面板 remember(session) 决定。 */
    private data class Ctx(
        val es: MutableState<Engine>,
        val undo: MutableList<List<El>>,
        val rerank: MutableState<RerankCache?>,
        val editor: MutableState<String>,
    )

    /** 会话初值：面板 remember(session) 调用；词频来自 UserStore。 */
    fun initialEs(): Engine = engine.empty(userStore.loadCounts())

    /** 当前生效的重排顺序：仅当开启、且缓存对应当前候选集时才有值（否则原序）。 */
    fun rerankedOrder(es: Engine, editorCache: String, rerank: RerankCache?): List<Int>? =
        if (aiRerank && rerank != null && rerank.key == candKey(es, editorCache)) rerank.order else null

    /** 按给定词典重建解码器 + 引擎（用户词库变化后调用；合并词典 = 静态基 + 用户词库）。 */
    private fun rebuildEngine(lexicon: Lexicon) {
        effDecoder = createDecoder(lexicon, scheme)
        engine = createEngine(scheme, effDecoder)
    }

    /** 清用户词（app「清用户词」按钮触发）：清组合 + 词频归零持久化 + 清用户词库 + 清重排缓存。 */
    fun resetUserCounts(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>,
    ) = resetUserCounts(Ctx(es, undo, rerank, editor))

    private fun resetUserCounts(c: Ctx) {
        c.undo.clear()
        val empty = emptyMap<String, Int>()
        userStore.saveCounts(empty)
        userStore.saveUserLexicon("")
        userLexiconTsv = ""
        userLexicon = createLexicon("")
        rebuildEngine(mergeLexicon(staticLexicon, userLexicon))
        c.es.value = engine.empty(empty)
        c.rerank.value = null
        c.editor.value = host.contextText()
    }

    /** 候选集变化时（engineDispatch/backspace/clearAll 尾部）触发一次重排。 */
    private fun maybeRerank(c: Ctx, next: Engine) {
        val editorText = host.contextText()
        c.editor.value = editorText
        val key = candKey(next, editorText)
        // 非响应式：模型未就绪 → null → 不重排；就绪后下一次按键自动生效（无需通知/重渲染）。
        val reranker = RerankerHolder.instance
        if (!aiRerank || reranker == null) return
        val prev = c.rerank.value
        if (prev != null && prev.key == key) return // 本候选集已评分（有/无重排）
        // 门控③空/弱上下文不重排：LM 的 BOS 先验没校准常用字频率，无上文时会顶生僻/繁体字。
        if (editorText.isEmpty()) return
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
            val scores = try { reranker.score(editorText, fullText) } catch (_: Exception) { null }
            if (scores == null) return@launch
            val order = computeRerankOrder(cands.map { it.text }, fullText, scores)
            withContext(Dispatchers.Main) {
                // await 期间候选集已变 → 丢弃过期结果（写的是会话句柄，旧会话不污染新会话）。
                if (candKey(c.es.value, c.editor.value) != myKey) return@withContext
                c.rerank.value = RerankCache(myKey, order)
            }
        }
    }

    // ---- 上屏 ----
    private fun commit(text: String): CandSource.Assoc? {
        host.commitText(text)
        val cands = assocOf(assoc, assocKeyOf(text))
        return cands.takeIf { it.isNotEmpty() }?.let { CandSource.Assoc(it) }
    }

    // ---- 引擎动作 ----
    private fun engineDispatch(c: Ctx, a: EngineAction): CandSource.Assoc? {
        val r = c.es.value.reduce(a)
        // 候选集变化（el 变了）→ 压撤销栈（外部管理，组合级）。
        if (r.elts !== c.es.value.elts) c.undo.add(c.es.value.elts)
        // 全确认（pickWord 把 derive 段全变 confirmChar）→ 上屏并清组合；否则直接落状态。
        val auto = commitText(r)
        val next: Engine
        var assocSource: CandSource.Assoc? = null
        if (auto != null) {
            c.undo.clear() // 上屏即重置组合级撤销历史
            assocSource = commit(auto)
            val counts = bumpCounts(r.userCounts, auto)
            userStore.saveCounts(counts)
            // 学词组（多字新词 → 用户词库并重建引擎）；上屏后 es 由当前引擎重建（elts 空）。
            learnPhrase(r.elts, auto)
            next = engine.empty(counts)
        } else {
            next = r
        }
        c.es.value = next
        // 候选集变化 → 触发重排（AI 重排在事件里闭环；未开启/模型未就绪为 no-op）
        maybeRerank(c, next)
        return assocSource
    }

    /** 学词组：整段上屏 ≥2 字且静态/用户词库均无此码词 → 记入用户词库并重建引擎。 */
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
        rebuildEngine(effDecoder.lexicon.withWord(key, syls, text, USER_WORD_W))
    }

    fun commitAt(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, idx: Int,
    ): CandSource.Assoc? = commitAt(Ctx(es, undo, rerank, editor), idx)

    private fun commitAt(c: Ctx, idx: Int): CandSource.Assoc? {
        val cand = c.es.value.cands.getOrNull(idx) ?: return null
        host.vibrate()
        return engineDispatch(c, EngineAction.PickWord(cand.syls, cand.text))
    }

    /** 清空组合（重输/确认拼音/空格无候选）：重置撤销栈 + 引擎清空。 */
    fun clearAll(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>,
    ) = clearAll(Ctx(es, undo, rerank, editor))

    private fun clearAll(c: Ctx) {
        c.undo.clear()
        val r = c.es.value.clear()
        c.es.value = r
        maybeRerank(c, r)
    }

    /** 退格上划：清空当前输入框全部文本（九键退格键手势；直接走 host，不碰组合/撤销栈）。 */
    fun clearInputField() {
        host.vibrate()
        host.clearInput()
    }

    fun space(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>,
    ): CandSource.Assoc? = space(Ctx(es, undo, rerank, editor))

    private fun space(c: Ctx): CandSource.Assoc? {
        if (bufferText(c.es.value).isNotEmpty()) {
            // 重排生效时首候选真实索引是 rerankedOrder[0]（显示首位），不能只 commit(0) 原序首位。
            if (c.es.value.cands.isNotEmpty()) {
                val order = rerankedOrder(c.es.value, c.editor.value, c.rerank.value)
                return commitAt(c, order?.get(0) ?: 0) // commitAt 内 vibrate——不预先 vibrate，避免双击候选时双振动
            }
            host.vibrate()
            clearAll(c)
            return null
        }
        host.vibrate()
        return commit(" ")
    }

    /** 语音面板用：无九键组合上下文，直接上屏空格。 */
    fun commitSpace() {
        host.vibrate()
        commit(" ")
    }

    fun confirmPinyin(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>,
    ): CandSource.Assoc? = confirmPinyin(Ctx(es, undo, rerank, editor))

    private fun confirmPinyin(c: Ctx): CandSource.Assoc? {
        host.vibrate()
        if (bufferText(c.es.value).isNotEmpty()) {
            val order = rerankedOrder(c.es.value, c.editor.value, c.rerank.value)
            val py = pinyinRaw(c.es.value, scheme, order)
            clearAll(c)
            return commit(py)
        }
        // 无组合 → 回车键：搜索/发送/前往…（随输入框），无动作时换行。
        host.performImeAction()
        return null
    }

    /** @return true=删了上屏字符（Panel 应清候选）；false=撤销组合内动作（候选不动）。 */
    fun backspace(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>,
    ): Boolean = backspace(Ctx(es, undo, rerank, editor))

    private fun backspace(c: Ctx): Boolean {
        host.vibrate()
        // 撤销组合内最后动作（key/pick/pickWord/pinInit）：弹外部撤销栈恢复；空栈 → 删上屏已提交字符。
        val prev = c.undo.removeLastOrNull()
        if (prev != null) {
            val r = c.es.value.restore(prev)
            c.es.value = r
            maybeRerank(c, r) // 候选集变化 → 触发重排
            return false
        }
        host.backspaceChar()
        c.editor.value = host.contextText() // 退格删字：上文变 → 刷新缓存供下次 key
        return true
    }

    fun onKey(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, d: String,
    ): CandSource.Assoc? = onKey(Ctx(es, undo, rerank, editor), d)

    private fun onKey(c: Ctx, d: String): CandSource.Assoc? {
        host.vibrate()
        if ((d == "0" || d == "1") && c.es.value.elts.isEmpty()) return commit(d)
        return engineDispatch(c, EngineAction.Key(d))
    }

    fun pick(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, syl: String,
    ): CandSource.Assoc? = pick(Ctx(es, undo, rerank, editor), syl)

    private fun pick(c: Ctx, syl: String): CandSource.Assoc? {
        host.vibrate()
        return engineDispatch(c, EngineAction.Pick(syl))
    }

    fun pin(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, initial: String,
    ): CandSource.Assoc? = pin(Ctx(es, undo, rerank, editor), initial)

    private fun pin(c: Ctx, initial: String): CandSource.Assoc? {
        host.vibrate()
        return engineDispatch(c, EngineAction.PinInit(initial))
    }

    fun symbol(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, ch: String,
    ): CandSource.Assoc? = symbol(Ctx(es, undo, rerank, editor), ch)

    private fun symbol(c: Ctx, ch: String): CandSource.Assoc? {
        host.vibrate()
        if (bufferText(c.es.value).isNotEmpty()) space(c)
        return commit(ch)
    }

    /** 上划直接上屏数字（有拼音缓冲先上屏首候选再追加数字，同 symbol 语义）。 */
    fun digit(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, d: String,
    ): CandSource.Assoc? = digit(Ctx(es, undo, rerank, editor), d)

    private fun digit(c: Ctx, d: String): CandSource.Assoc? {
        host.vibrate()
        if (bufferText(c.es.value).isNotEmpty()) space(c)
        return commit(d)
    }

    /** 上屏后联想（点词直接上屏并链式联想）；联想上屏也计入用户词频。 */
    fun commitAssoc(
        es: MutableState<Engine>, undo: MutableList<List<El>>,
        rerank: MutableState<RerankCache?>, editor: MutableState<String>, word: String,
    ): CandSource.Assoc? = commitAssoc(Ctx(es, undo, rerank, editor), word)

    private fun commitAssoc(c: Ctx, word: String): CandSource.Assoc? {
        host.vibrate()
        val src = commit(word)
        val counts = bumpCounts(c.es.value.userCounts, word)
        c.es.value = c.es.value.withCounts(counts)
        userStore.saveCounts(counts)
        return src
    }

    /** 原样上屏文本（英文/数字面板字符、邮箱域名、剪贴板粘贴共用）：振动 + 上屏，不触发联想/学词组。 */
    fun commitAscii(text: String) {
        host.vibrate()
        host.commitText(text)
    }

    /** 纯 UI 动作（面板切换/候选展开等）的按键反馈：统一在这里震动。 */
    fun tap() { host.vibrate() }

    /** 离开光标控制面板：只复位选择态（九键组合随面板卸载/会话切换自然清空）。 */
    fun resetCursorPanel() { cursor.reset() }
}
