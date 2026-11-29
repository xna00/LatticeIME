// decoder.ts — 纯解码逻辑：状态(El[]) → 候选（候选词从状态推导）。
//   词推导段 derive = 「最后一个 confirmChar 之后」的所有元素（confirmChar 封口）。
//   derive 开头可含连续 confirmSyl（已选定音节，作词音节前缀）。
//   候选按「音节数 k = n, n-1, …, 1」逐级分组（用户规则）：
//     第 k 组 = 词码 = derive 码前 k 个音节槽拼接的词（槽 k 完整）——可确认（pickWord）；
//     derive 尾槽不完整（如 644 的 4）→ 第 n 组 = 词码 = rest+后缀、恰好 n 音节（直接上屏兜底）。
//   有已定槽（confirmSyl 定音节 / confirmDigit·semiSyl 定声母）：候选按 slotsMatch 逐槽过滤
//   （6447 选 ni → 你好/你管… + 你/尼…；64+n → 只出 ni/nie 声母词）。
//   候选统一带 syls（词读音数据）；可确认性由 pickWord 运行时判定——完整组确认成功，
//   partial 组（尾槽半音节）确认失败 → 直接上屏兜底。
//
// 函数式：Decoder 是**不可变依赖容器**（scheme/lexicon/user），candidates 为模块级纯函数。
import { El, elCode } from "./composer.js";
import { Lexicon, Word, wordsOf, wordSylsOf } from "./lexicon.js";
import { initialOf, splitCodes, type Scheme } from "./scheme.js";
import { count, type UserCounts, USER_W } from "./user.js";

/**
 * 候选。syls = 词逐音节读音（数据）。
 * 可确认性由 engine.commit 调 composer.pickWord 运行时判定：
 * 完整组（槽完整）确认成功；partial 组（尾槽 digit/confirmDigit 半音节，拿不出完整码）确认
 * 结构性失败 → 直接上屏兜底。故无需预存可确认性标志。
 */
export type Cand = {
  readonly text: string;
  readonly weight: number;
  readonly score: number;
  readonly syls: readonly string[];
}

/** 解码依赖（不可变）：scheme 拆码、lexicon 查词。userCounts 是可变数据，调用方显式传入。 */
export type Decoder = {
  readonly lexicon: Lexicon;
  readonly scheme: Scheme;
}

export function createDecoder(lexicon: Lexicon, scheme: Scheme): Decoder {
  return { lexicon, scheme };
}

/** 排序中间态（无 syls；rank 只算分排序，读音由调用方过滤时补）。 */
type Scored = {
  readonly text: string;
  readonly weight: number;
  readonly score: number;
};

/**
 * 状态 → 候选。score = ln(1+词频) + USER_W·ln(1+用户词频)，与 app 一致。
 * derive 码为空（状态全 confirmChar）→ 引擎负责自动上屏，这里返回空。
 */
export function candidates(state: readonly El[], d: Decoder, userCounts: UserCounts, limit = 200): Cand[] {
  // 词推导段 derive = 「最后一个 confirmChar 之后」的元素（反向找第一个，无则 -1 → 全段）
  let lastChar = -1;
  for (let i = state.length - 1; i >= 0; i--) {
    if (state[i]?.kind === "confirmChar") {
      lastChar = i;
      break;
    }
  }
  const derive = state.slice(lastChar + 1);
  // derive 段元素 = 音节槽（confirmSyl 定音节、confirmDigit/semiSyl 定声母，见 slotsMatch）
  const rest = derive.map(elCode).join("");
  if (rest.length === 0) return [];

  const sylCodes = splitCodes(d.scheme, rest);
  // splitCodes 纯 2 位块 → 已消费长 = 2×块数；余下为不完整尾（如 644 的 4），"" 表示无
  const tail = rest.slice(2 * sylCodes.length);
  const n = sylCodes.length + (tail.length > 0 ? 1 : 0);
  // 每组上限 = limit 均分（保证短音节组也有词，不被长组挤掉），总 ≤ limit
  const perGroup = Math.max(1, Math.floor(limit / n));

  const out: Cand[] = [];
  for (let k = n; k >= 1 && out.length < limit; k--) {
    // 尾槽不完整（rest 尾 1 位 digit）→ 第 n 组 = 词码 = rest+尾位补全（2n 位）、恰好 n 音节，
    // 带 syls 但尾槽半音节 pickWord 确认必失败 → 直接上屏兜底。候选长度 ≤ n（用户规则）。
    // 部分音节组限量小，不挤占后面的单字/短词组。
    const isPartial = k === n && tail.length === 1;
    const pool: Word[] = [];
    if (isPartial) {
      for (let v = 0; v <= 9; v++) pool.push(...wordsOf(d.lexicon, rest + v));
    } else if (k <= sylCodes.length) {
      // 槽 k 完整 → 词码 = 前 k 个音节槽拼接（精确；wordsOf 对缺失码返回 []）。
      // k > sylCodes.length（无效尾如 2 位坏码）→ 无组可出，pool 空。
      pool.push(...wordsOf(d.lexicon, sylCodes.slice(0, k).join("")));
    }
    const cap = isPartial ? Math.min(perGroup, 30) : perGroup;
    let count = 0;
    // rank 不截断：先 slotsMatch 过滤再计数截断（pin 声母时排名靠前的异声母词不挤占额度）。
    for (const c of rank(pool, userCounts)) {
      if (count >= cap || out.length >= limit) break;
      const syls = wordSylsOf(d.lexicon, c.text);
      if (syls === undefined) continue;
      const seq = syls.split(" ");
      // 音节数须 = k（partial 时 k===n，恒为 k）——儿化等逐字不匹配 → 跳过
      if (seq.length !== k) continue;
      if (!slotsMatch(seq, derive, k, d.scheme)) continue;
      out.push({ ...c, syls: seq });
      count++;
    }
  }
  return out;
}

function rank(words: readonly Word[], userCounts: UserCounts): Scored[] {
  // 去重：同一词文本在多码下重复（如 多音字 两读音仅末位不同 → partial 池并集出现两次），
  // 保留权重最高的一条（最高频读音）。单码组本来无重复，此步无副作用。
  const best: Record<string, Word> = {};
  for (const w of words) {
    const cur = best[w.text];
    if (cur === undefined || w.weight > cur.weight) best[w.text] = w;
  }
  return Object.values(best)
    .map((w) => ({
      text: w.text,
      weight: w.weight,
      score: Math.log(1 + w.weight) + USER_W * Math.log(1 + count(userCounts, w.text)),
    }))
    .sort((a, b) => b.score - a.score || b.weight - a.weight);
}

/**
 * derive 前 [upTo] 个音节槽对候选词音节序列的约束：
 *   confirmSyl  → seq[i] === syl（已定音节前缀）
 *   confirmDigit/semiSyl → 声母(seq[i]) === init（已定声母，含 "" 零声母）
 *   syl/digit → 仅码前缀（wordsOf 已保证），无额外约束。
 * 不变式：derive 元素索引 = 音节槽索引，仅对 k ≤ sylCodes.length 的组（upTo ≤ sylCodes.length）
 * 成立——此时只查前 k 个元素，全是 2 位完整元素（syl/semiSyl/confirmSyl）。
 * partial 组（tail=1）恰 1 个尾 digit/confirmDigit 对应末槽；tail ≥ 2（rest 尾无效块，如
 * 6401 的 "01"）时 k=n 组 pool 空、无候选，tail 多 digit 不参与（upTo 不触及）。
 */
function slotsMatch(seq: readonly string[], derive: readonly El[], upTo: number, scheme: Scheme): boolean {
  for (let i = 0; i < upTo; i++) {
    const e = derive[i];
    const s = seq[i];
    if (e === undefined || s === undefined) return false;
    if (e.kind === "confirmSyl") {
      if (s !== e.syl) return false;
    } else if (e.kind === "confirmDigit" || e.kind === "semiSyl") {
      if (initialOf(scheme, s) !== e.init) return false;
    }
  }
  return true;
}
