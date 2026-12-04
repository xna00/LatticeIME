// helpers.ts — 状态/候选展示的纯函数与 DOM 工具（AppRoot 与子组件共用）。

import { bufferText, enginePicks, engineRest, engineCurrentChunk, engineCurrentInit, type Engine } from "../engine.js";
import { codeOf, initialOf, partialDisplay, splitCodes, type Scheme } from "../scheme.js";
import { codeCount, wordCount, type Lexicon } from "../lexicon.js";
import { count } from "../user.js";
import { elCode, type El } from "../composer.js";
import type { Cand } from "../decoder.js";
import type { RerankerState } from "./const.js";

/** 候选集 key：变 → 允许对新候选集重排（清 rerankedOrder）。 */
export function candKey(es: Engine, editor: string): string {
  return bufferText(es) + "\u0000" + editor + "\u0000" + es.cands.map((c) => c.text).join(",");
}

/** 实际渲染顺序的候选：重排生效时按 rerankedOrder，否则原序。候选行/状态栏共用，保证一致。 */
export function displayCands(es: Engine, rerankedOrder: readonly number[] | null): readonly Cand[] {
  const cands = es.cands;
  if (rerankedOrder === null) return cands;
  return rerankedOrder.map((i) => cands[i]).filter((c): c is Cand => c !== undefined);
}

/** 状态数组元素 → 紧凑显示（状态栏调试用）。 */
export function fmtEl(e: El): string {
  const initLabel = (init: string): string => (init === "" ? "零" : init);
  switch (e.kind) {
    case "digit": return `d${e.d}`;
    case "confirmDigit": return `D${e.d}:${initLabel(e.init)}`;
    case "syl": return `s${e.code}`;
    case "semiSyl": return `Y${e.code}:${initLabel(e.init)}`;
    case "confirmSyl": return `S${e.code}:${e.syl}`;
    case "confirmChar": return `C${e.code}:${e.syl}:${e.hanzi}`;
  }
}

/** 状态栏文本（复制按钮复用）。 */
export function statusText(es: Engine, editor: string, rerankedOrder: readonly number[] | null, lex: Lexicon, rerankerState: RerankerState): string {
  const warn = window.devicePixelRatio > 5 || window.innerWidth < 300
    ? ` ⚠️页面被放大${Math.round(window.devicePixelRatio)}x(视口${window.innerWidth}px)，请点地址栏缩放图标→重置100%，或清除该站点数据`
    : "";
  const cands = es.cands;
  const shown = displayCands(es, rerankedOrder);
  return (
    `输入=${editor || "(空)"}` +
    ` 候选词=${shown.slice(0, 5).map((c) => c.text).join(" ")}` +
    `  arr=[${es.elts.map(fmtEl).join(" ")}]` +
    `  buffer=${bufferText(es) || "(空)"} 候选=${cands.length}` +
    `  码=${codeCount(lex)} 词=${wordCount(lex)} 用户词=${count(es.userCounts, "你好")}` +
    `  重排=${rerankerState}${warn}`
  );
}

/** rest 默认读音：与首候选词音节一致（候选词以已选音节为前缀且码匹配时），
 *  否则回退 partialDisplay 第一个组合。保证顶栏读音 = 显示首位候选词（6447 → ni'hao，非 mi'gao）；
 *  候选词为输入前缀（覆盖部分码块）时 = 候选读音 + 尾码默认读音（64555564 → ni'kan'kan'mi，非 mi'kan'kan'mi）；
 *  重排生效时按 rerankedOrder 的显示首位取读音，避免顶栏与首位不一致（如 天/tian 顶到前而栏仍 tiao）。 */
export function restDisplay(es: Engine, scheme: Scheme, rerankedOrder: readonly number[] | null = null): string {
  const rest = engineRest(es);
  if (rest.length === 0) return "";
  // 裸尾数字已确认声母（confirmDigit）：直接显示该声母（如 6→n）
  const init = engineCurrentInit(es);
  if (engineCurrentChunk(es) === null && init !== undefined) return init;
  const first = es.cands[rerankedOrder !== null ? (rerankedOrder[0] ?? 0) : 0];
  if (first !== undefined) {
    const parts = first.syls;
    const picked = enginePicks(es);
    let sub: readonly string[] | null;
    if (picked.some((p) => p.hanzi !== undefined)) {
      sub = parts;
    } else {
      let match = picked.length < parts.length;
      for (let i = 0; match && i < picked.length; i++) {
        if (picked[i]?.syl !== parts[i]) match = false;
      }
      sub = match ? parts.slice(picked.length) : null;
    }
    if (sub !== null) {
      const subCode = codeOf(scheme, sub);
      if (subCode === rest) return sub.join(" ");
      if (subCode !== null && subCode.startsWith(rest)) {
        const last = sub[sub.length - 1];
        if (last !== undefined) return [...sub.slice(0, -1), initialOf(scheme, last)].join(" ");
      }
      // 候选词为输入严格前缀（覆盖部分码块）：候选读音 + 剩余尾码默认读音。
      if (subCode !== null && subCode.length > 0 && rest.startsWith(subCode)) {
        const tail = rest.slice(subCode.length);
        return [...sub, ...(partialDisplay(scheme, tail) ?? [])].join(" ");
      }
    }
  }
  return partialDisplay(scheme, rest)?.join(" ") ?? rest;
}

/** 拼音串（无分隔符）：已确认音节（汉字优先）+ 未确认 rest 的读音。 */
export function pinyinRaw(es: Engine, scheme: Scheme, rerankedOrder: readonly number[] | null = null): string {
  const parts: string[] = [];
  for (const p of enginePicks(es)) parts.push(p.hanzi ?? p.syl);
  const rest = engineRest(es);
  if (rest.length > 0) parts.push(restDisplay(es, scheme, rerankedOrder).replace(/ /g, ""));
  return parts.join("");
}

/** 当前组合的总音节槽位数 n（= derive 完整 2 位块数 + 尾块），decoder.candidates 同款算法。 */
export function slotCount(es: Engine, scheme: Scheme): number {
  const els = es.elts;
  let lastChar = -1;
  for (let i = els.length - 1; i >= 0; i--) {
    if (els[i]?.kind === "confirmChar") { lastChar = i; break; }
  }
  const derive = els.slice(lastChar + 1).map(elCode).join("");
  const blocks = splitCodes(scheme, derive);
  return blocks.length + (derive.length > 2 * blocks.length ? 1 : 0);
}

/** 按键触觉反馈：Vibration API。Android 真机振动；iOS/桌面无马达静默忽略。
 *  须在用户手势内调用（按键点击即手势）；时长 15ms 短脉冲。 */
export function vibrate(ms = 15): void {
  navigator.vibrate?.(ms);
}

/** 复制状态栏文本到剪贴板（旧版 execCommand 路径），成功则短暂把按钮文字改为「已复制」。 */
export function copyStatus(text: string): void {
  if (text.length === 0) return;
  const ta = document.createElement("textarea");
  ta.value = text;
  ta.setAttribute("readonly", "");
  ta.style.position = "absolute";
  ta.style.left = "-9999px";
  document.body.appendChild(ta);
  ta.select();
  let ok = false;
  try { ok = document.execCommand("copy"); } catch { ok = false; }
  document.body.removeChild(ta);
  if (ok) {
    const b = document.getElementById("copy-status");
    if (b !== null) {
      b.textContent = "已复制";
      setTimeout(() => { b.textContent = "复制"; }, 1000);
    }
  }
}
