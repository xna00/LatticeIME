// NineKeys.tsx — 中文九键键盘：候选区/展开面板（ReactNode）+ 拼音列/字母网格/功能列 + 底行。
//   es（EngineState）为九键内部状态：组合/候选/上屏/持久化/AI 重排/状态栏 都在此组件闭环。

import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { assocKeyOf, assocOf } from "../assoc.js";
import { bufferText, commitText, createEngine, type Engine, type EngineAction } from "../engine.js";
import { createDecoder } from "../decoder.js";
import { createLexicon, mergeLexicon, wordsOf } from "../lexicon.js";
import type { El } from "../composer.js";
import { keyHint, type Scheme } from "../scheme.js";
import { getReranker, getRerankerState, rerankerPromise, score } from "../reranker.js";
import { USER_WORD_W, bumpCounts, count, loadCounts, loadUserLexicon, persistCounts, persistUserLexicon } from "../user.js";
import { useDeps } from "../deps.js";
import { candKey, pinyinRaw, slotCount, statusText, vibrate } from "./helpers.js";
import { BACKSPACE_ICON, ENTER_ICON, GRID_LABELS, MIC_ICON, CAND_BAR_H, type RerankerState } from "./const.js";
import { CandArea, SuggestionRow } from "./CandArea.js";
import { PinyinCol } from "./PinyinCol.js";

/** 九键字母面板：数字 + 字母（可选声韵提示）。 */
function Grid({ keyHints, scheme, onKey }: { keyHints: boolean; scheme: Scheme; onKey: (d: string) => void }) {
  return (
    <div className="flex-1 min-w-0 grid grid-cols-3 grid-rows-3 gap-x-[var(--gap-x)] gap-y-[var(--gap-y)]">
      {Array.from({ length: 9 }, (_, i) => String(i + 1)).map((d) => (
        <button key={d} type="button" className="border-none rounded-key bg-key text-text cursor-pointer min-w-0 min-h-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.96] flex flex-col items-stretch overflow-hidden" onClick={() => onKey(d)}>
          <span className="pt-[7.5px] text-center text-[9.75px] text-sub">{d}</span>
          {hintEl(d, scheme, keyHints)}
        </button>
      ))}
    </div>
  );
}

function showHint(d: string, scheme: Scheme, keyHints: boolean): boolean {
  return keyHints && keyHint(scheme, d) !== undefined;
}

function hintEl(d: string, scheme: Scheme, keyHints: boolean, small = false): React.ReactNode {
  const h = keyHint(scheme, d);
  if (!keyHints || h === undefined) {
    const label = GRID_LABELS[d];
    return label !== undefined ? <span className="flex-1 min-h-0 flex items-center justify-center text-[18px] text-text">{label}</span> : null;
  }
  const [ini = "", fin = ""] = h.split("|");
  return (
    // 声韵 hint 加深：声母 text-candblue（蓝）、韵母 text-sub（中灰），比原 sub/mutefin 更清晰。
    <span className={small
      ? "text-[7.5px] leading-[1.2] text-sub whitespace-nowrap"
      : "flex-1 min-h-0 flex flex-col items-center justify-center gap-0.5 px-0.5 text-[10.125px] leading-[1.3] whitespace-nowrap overflow-hidden"}>
      {ini !== "" ? <span className="text-candblue">{ini}</span> : null}
      {fin !== "" ? <span className="text-sub">{fin}</span> : null}
    </span>
  );
}

function FuncCol({ keyHints, scheme, onKey, onBackspace, onClear }: {
  keyHints: boolean;
  scheme: Scheme;
  onKey: (d: string) => void;
  onBackspace: () => void;
  onClear: () => void;
}) {
  const funcKeyBase = "border-none rounded-key cursor-pointer min-w-0 min-h-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.96] flex-1 h-auto text-[16.125px] bg-gray text-candtext";
  return (
    <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
      <button type="button" className={funcKeyBase + " flex items-center justify-center"} onClick={onBackspace} dangerouslySetInnerHTML={{ __html: BACKSPACE_ICON }} />
      <button type="button" className={funcKeyBase + " flex items-center justify-center"} onClick={onClear}>重输</button>
      <button type="button" className={funcKeyBase + (showHint("0", scheme, keyHints) ? " flex-col gap-px" : " flex items-center justify-center")} onClick={() => onKey("0")}>
        <span>0</span>
        {hintEl("0", scheme, keyHints, true)}
      </button>
    </div>
  );
}

/** 九键底行：符 | 123 | 空格(麦) | 中/英 | 确认(蓝)。 */
function Bottom({ onNum, onToggleKb, onSpace, onConfirm, onSymbols, hasPinyin }: {
  onNum: () => void;
  onToggleKb: () => void;
  onSpace: () => void;
  onConfirm: () => void;
  onSymbols: () => void;
  hasPinyin: boolean;
}) {
  // 底行键：背景色唯一（bg-gray/bg-key/bg-blue 各键显式给一个；Tailwind v4 类按字母序排，
  //   同屏多个 bg- 时后定义的赢，靠「基底 bg-gray + 覆盖 bg-blue」不可靠——确认键曾因此失效）。
  const bkBase = "border-none rounded-key text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none hover:brightness-[0.99]";
  return (
    <div className="flex gap-x-[var(--gap-x)] shrink-0 h-keyh">
      <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={onSymbols}>符</button>
      <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={onNum}>123</button>
      <button type="button" className={bkBase + " flex-[349_1_0] bg-key"} onClick={onSpace} dangerouslySetInnerHTML={{ __html: MIC_ICON }} />
      {/* 中/英：激活语言字大/黑、未激活字小/灰（对齐百度：激活≈14.7px、未激活≈5.2px、灰#666768）。九键=中文态。 */}
      <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={onToggleKb}>
        <span className="flex items-end leading-none">
          <span className="text-[14.7px] text-candtext">中</span>
          <span className="text-[5.2px] text-[#666768]">/</span>
          <span className="text-[5.2px] text-[#666768]">英</span>
        </span>
      </button>
      {/* 右下键随态切换（百度）：无输入=回车箭头、有拼音=确认。 */}
      <button type="button" className={bkBase + " flex-[161_1_0] bg-blue text-white font-semibold hover:brightness-[1.02]"} onClick={onConfirm}
        dangerouslySetInnerHTML={hasPinyin ? undefined : { __html: ENTER_ICON }}>{hasPinyin ? "确认" : null}</button>
    </div>
  );
}

/** 中文九键键盘：候选区 + 展开面板 + 拼音列/字母网格/功能列 + 底行。es 为内部状态。 */
export function NineKeys({ toolButtons, editor, keyHints, aiRerank,
  onCommitText, onBackspaceChar, onNum, onToggleKb, onSymbols, onStatusChange
}: {
  toolButtons: React.ReactNode;
  editor: string;
  keyHints: boolean;
  aiRerank: boolean;
  onCommitText: (text: string) => void;
  onBackspaceChar: () => void;
  onNum: () => void;
  onToggleKb: () => void;
  onSymbols: () => void;
  onStatusChange: (status: string) => void;
}) {
  // scheme/lexicon/assoc 来自 useDeps()（Suspense 挂起加载）；引擎本地派生（一次）。
  const { scheme, lexicon, assoc } = useDeps();
  // 用户词库（学过的词组）：TSV 持久化；并入静态词典后才参与解码（decoder 只查合并词典）。
  const [userLexiconTsv, setUserLexiconTsv] = useState(() => loadUserLexicon());
  const userLexicon = useMemo(() => createLexicon(userLexiconTsv), [userLexiconTsv]);
  const effLexicon = useMemo(() => mergeLexicon(lexicon, userLexicon), [lexicon, userLexicon]);
  const engine = useMemo(() => createEngine(scheme, createDecoder(effLexicon, scheme)), [scheme, effLexicon]);
  const [es, setEs] = useState<Engine>(() => engine.empty(loadCounts()));
  // 撤销栈（外部管理）：elts 快照，backspace 弹栈恢复；上屏/清空时清空。组合级撤销（非文档级）。
  const undoStack = useRef<(readonly El[])[]>([]);
  const [candExpanded, setCandExpanded] = useState(false)
  // 上屏后联想词（空数组=不显示）；纯汉字上屏时由 assoc 表推导，×/非汉字/退格清空。
  // 局部状态：切走键盘即卸载丢弃，联想只在九键本次会话内有效。
  const [suggestions, setSuggestions] = useState<readonly string[]>([]);
  // AI 重排缓存：{ key: 候选集, order: 重排后的索引（null=已评分无重排）}。
  //   order 是否生效由派生值 rerankedOrder 判定（见下）；候选集/开关变化时自动失效，无需重置。
  const [rerank, setRerank] = useState<{ key: string; order: number[] | null } | null>(null);
  // reranker 加载状态（loading/ready/failed）：初值取模块当前态（键盘重挂无闪烁），promise 就绪后刷新。
  const [rerankerState, setRerankerState] = useState<RerankerState>(() => getRerankerState());

  // ---- 上屏（editor 层转发 + 更新联想词；纯汉字才有联想，其余为空） ----
  const commit = (text: string) => {
    onCommitText(text);
    setSuggestions(assocOf(assoc, assocKeyOf(text)));
  };

  // ---- 逐键 AI 重排（候选集变化时在事件处理器内触发，无 effect） ----
  const curKey = candKey(es, editor);
  const curKeyRef = useRef(curKey);
  curKeyRef.current = curKey; // 异步回调判过期用（渲染期更新；候选集变后丢弃旧结果）
  // 当前生效的重排顺序：仅当 AI 重排开启、且缓存对应当前候选集时才有值（否则原序）。
  //   curKey 变 → key 不匹配 → 自动失效；aiRerank 关 → 直接原序。无需重置 effect/状态。
  const rerankedOrder = aiRerank && rerank !== null && rerank.key === curKey ? rerank.order : null;
  // 候选集变化时（engineDispatch/backspace 内调用）触发一次重排。
  const maybeRerank = (next: Engine) => {
    const key = candKey(next, editor);
    // 非响应式：模型未就绪 → null → 不重排；就绪后下一次按键自动生效（无需通知/重渲染）。
    const reranker = getReranker();
    if (!aiRerank || reranker === null) return;
    if (rerank !== null && rerank.key === key) return; // 本候选集已评分（有/无重排）
    // 门控③空/弱上下文不重排：LM 的 BOS 先验没校准常用字频率，无上文时会顶生僻/繁体字。
    if (editor.length === 0) return;
    const cands = next.cands;
    if (cands.length < 2) return;
    // 门控①只比较「覆盖整个输入」的候选（音节数 = 总槽位 n），不碰部分词。
    const n = slotCount(next, scheme);
    const full = cands.filter((c) => c.syls.length === n);
    if (full.length < 2) return;
    // 门控②不碰可信词典命中：首位是用户词 → 尊重既有选择，不动顺序。
    if (count(next.userCounts, cands[0]?.text ?? "") > 0) return;
    const myKey = key;
    const limit = Math.min(full.length, 50);
    let best = 0;
    score(reranker, editor, full.slice(0, limit).map((c) => c.text))
      .then((scores) => {
        if (curKeyRef.current !== myKey) return; // await 期间候选集已变 → 丢弃过期结果
        for (let i = 1; i < scores.length; i++) {
          const s = scores[i];
          const bs = scores[best];
          if (s !== undefined && (bs === undefined || s > bs)) best = i;
        }
        if (best > 0) {
          const target = full[best];
          if (target !== undefined) {
            const at = cands.indexOf(target);
            if (at > 0) {
              const rest: number[] = [];
              for (let i = 0; i < cands.length; i++) if (i !== at) rest.push(i);
              setRerank({ key: myKey, order: [at, ...rest] });
              return;
            }
          }
        }
        // 无重排也记「已评分」，避免同一候选集反复重算。
        setRerank({ key: myKey, order: null });
      });
  };

  // ---- 引擎动作（可撤销；上屏/清空由这里统一处理） ----
  // 学词组：整段上屏 ≥2 字、且静态/用户词库均无此码词 → 生成用户词库 TSV 行（含 code/音节/词/权重）。
  //   返回新 TSV（未变返回原值）；学过的词组再次上屏不重复记录（词频 bumpCounts 已覆盖）。
  const learnPhrase = (elts: readonly El[], text: string): string => {
    if (text.length < 2) return userLexiconTsv;
    const key = elts.map((el) => (el.kind === "confirmChar" ? el.code : "")).join("");
    const syls = elts.map((el) => (el.kind === "confirmChar" ? el.syl : "")).join(" ");
    if (wordsOf(lexicon, key).some((w) => w.text === text)) return userLexiconTsv;
    if (wordsOf(userLexicon, key).some((w) => w.text === text)) return userLexiconTsv;
    const line = `${key}\t${syls}\t${text}\t${USER_WORD_W}`;
    return userLexiconTsv.length === 0 ? line : `${userLexiconTsv}\n${line}`;
  };
  const engineDispatch = (a: EngineAction) => {
    const r = es.reduce(a);
    // 候选集变化（el 变了）→ 压撤销栈（外部管理，组合级）。
    if (r.elts !== es.elts) undoStack.current.push(es.elts);
    // 候选清空（提交完/清空/撤回到空）→ 收起展开面板，露出键盘。
    if (r.cands.length === 0) setCandExpanded(false);
    // 全确认（pickWord 把 derive 段全变 confirmChar）→ 上屏并清组合；否则直接落状态。
    const auto = commitText(r);
    let next: Engine;
    if (auto !== null) {
      undoStack.current = []; // 上屏即重置组合级撤销历史
      commit(auto);
      const counts = bumpCounts(r.userCounts, auto);
      const newTsv = learnPhrase(r.elts, auto);
      if (newTsv !== userLexiconTsv) {
        // 学到的词组并入用户词库 → 重建合并词典/引擎（上屏后 elts 已空，重建安全廉价）。
        setUserLexiconTsv(newTsv);
        persistUserLexicon(newTsv);
        const newEngine = createEngine(scheme, createDecoder(mergeLexicon(lexicon, createLexicon(newTsv)), scheme));
        next = newEngine.empty(counts);
      } else {
        next = r.clear().withCounts(counts);
      }
    } else {
      next = r;
    }
    setEs(next);
    // 候选集变化 → 触发重排（无 effect；AI 重排在事件里闭环）。
    maybeRerank(next);
  };
  const commitAt = (idx: number) => {
    const c = es.cands[idx];
    if (c === undefined) return;
    vibrate();
    engineDispatch({ type: "pickWord", syls: c.syls, hanzi: c.text });
  };
  // 清空组合（重输/确认拼音/空格无候选）：重置撤销栈 + 引擎清空。
  const clearAll = () => {
    undoStack.current = [];
    const r = es.clear();
    if (r.cands.length === 0) setCandExpanded(false);
    setEs(r);
    maybeRerank(r);
  };
  const space = () => {
    if (bufferText(es).length > 0) {
      // 重排生效时首候选真实索引是 rerankedOrder[0]（显示首位），不能只 commit(0) 原序首位。
      if (es.cands.length > 0) {
        const idx = rerankedOrder !== null ? (rerankedOrder[0] ?? 0) : 0;
        commitAt(idx); // commitAt 内 vibrate——不预先 vibrate，避免双击候选时双振动
      } else if (bufferText(es).length > 0) {
        vibrate();
        clearAll();
      } else {
        vibrate();
        commit("\n");
      }
    } else {
      vibrate();
      commit(" ");
    }
  };
  const confirmPinyin = () => {
    vibrate();
    if (bufferText(es).length > 0) {
      const py = pinyinRaw(es, scheme, rerankedOrder);
      clearAll();
      commit(py);
    } else {
      commit("\n");
    }
  };
  const backspace = () => {
    vibrate();
    // 撤销组合内最后动作（key/pick/pickWord/pinInit）：弹外部撤销栈恢复；空栈 → 删上屏已提交字符。
    const prev = undoStack.current.pop();
    if (prev !== undefined) {
      const r = es.restore(prev);
      if (r.cands.length === 0) setCandExpanded(false);
      setEs(r);
      maybeRerank(r); // 候选集变化 → 触发重排
    } else {
      onBackspaceChar(); setSuggestions([]);
    }
  };
  const onKey9 = (d: string) => {
    vibrate();
    if ((d === "0" || d === "1") && es.elts.length === 0) { commit(d); return; }
    engineDispatch({ type: "key", d });
  };
  const onPick = (syl: string) => { vibrate(); engineDispatch({ type: "pick", syl }); };
  const onPin = (init: string) => { vibrate(); engineDispatch({ type: "pinInit", init }); };
  const onSymbol = (ch: string) => { vibrate(); if (bufferText(es).length > 0) space(); commit(ch); };

  // ---- 上屏后联想（点词直接上屏并链式联想） ----
  const commitAssoc = (word: string) => {
    vibrate();
    commit(word);
    // 联想上屏也计入用户词频（与候选词上屏一致）。
    setEs((prev) => prev.withCounts(bumpCounts(prev.userCounts, word)));
  };

  // 副作用：userCounts 变化 → localStorage 持久化（IO 边界）。
  useEffect(() => { persistCounts(es.userCounts); }, [es.userCounts]);

  // reranker 加载状态由模块级 promise 派生（就绪/失败）；已 resolve 时立即刷新。
  useEffect(() => {
    let alive = true;
    void rerankerPromise.then(() => { if (alive) setRerankerState(getRerankerState()); });
    return () => { alive = false; };
  }, []);

  // ---- 状态栏（portal 回 AppRoot 原位；只在九键显示） ----
  const status = useMemo(
    () => statusText(es, editor, rerankedOrder, lexicon, rerankerState),
    [es, editor, rerankedOrder, lexicon, rerankerState],
  );
  useEffect(() => { onStatusChange(status); }, [status, onStatusChange]);
  // 首帧后 status-slot 挂载，再 portal 渲染（跨组件容器不能 render 阶段直接读）。
  const [slotReady, setSlotReady] = useState(false);
  useEffect(() => { setSlotReady(true); }, []);
  const statusSlot = slotReady ? document.getElementById("status-slot") : null;

  const hasPinyin = es.elts.length
  return (
    <>
      {statusSlot !== null ? createPortal(
        <div className="font-mono text-[12px] text-[#666] px-1 whitespace-normal break-all leading-[1.5] shrink-0">{status}</div>,
        statusSlot,
      ) : null}
      {hasPinyin ?
        <div className="flex flex-col justify-center" style={{
          // 收起态高度 = 候选区顶栏（ToolButtons）高度，正好露出顶栏那排；展开态撑满键盘区。
          height: candExpanded ? '100%' : CAND_BAR_H
        }}>
          <CandArea es={es} rerankedOrder={rerankedOrder}
            candExpanded={candExpanded}
            scheme={scheme}
            onCommit={commitAt}
            setCandExpand={setCandExpanded}
            onPick={onPick} onPin={onPin} onSymbol={onSymbol}
          />
        </div>
        : suggestions.length > 0
          ? <SuggestionRow words={suggestions} onPick={commitAssoc} onClose={() => setSuggestions([])} />
          : toolButtons}
      {!candExpanded && <>
        <div className="key-area">
          <PinyinCol es={es} scheme={scheme} onPick={onPick} onPin={onPin} onSymbol={onSymbol} />
          <Grid keyHints={keyHints} scheme={scheme} onKey={onKey9} />
          <FuncCol keyHints={keyHints} scheme={scheme} onKey={onKey9} onBackspace={backspace} onClear={clearAll} />
        </div>
        <Bottom onNum={onNum} onToggleKb={onToggleKb} onSpace={space} onConfirm={confirmPinyin} onSymbols={onSymbols} hasPinyin={hasPinyin > 0} />
      </>}
    </>
  );
}
