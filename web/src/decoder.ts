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
//   读音以「行」为单位（Word.syls），不用全局 word→syls：多音词同词不同码有不同读音
//   （如 长@35=chang / 长@85=zhang）。lexicon.tsv 每行 syls 与 code 一致（fix_lexicon_syls.py 已修），
//   解码按行严格匹配：行读音与码段不符（数据脏行）直接跳过，不猜读音、不做通配。
//
// 函数式：Decoder 是**不可变依赖容器**（scheme/lexicon/user），candidates 为模块级纯函数。
import { El, elCode } from "./composer.js";
import { Lexicon, Word, wordsOf } from "./lexicon.js";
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

/** 池元素：词 + 所在词码（partial 组并 10 个码，需逐词记忆自己的码）。 */
type PoolEntry = {
  readonly word: Word;
  readonly code: string;
}

/** 排序中间态（带行读音/词码，供过滤与读音解析；score 只算分排序）。 */
type Scored = {
  readonly text: string;
  readonly weight: number;
  readonly score: number;
  readonly code: string;
  readonly syls: string;
}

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
    const pool: PoolEntry[] = [];
    if (isPartial) {
      for (let v = 0; v <= 9; v++) {
        const code = rest + v;
        for (const w of wordsOf(d.lexicon, code)) pool.push({ word: w, code });
      }
    } else if (k <= sylCodes.length) {
      // 槽 k 完整 → 词码 = 前 k 个音节槽拼接（精确；wordsOf 对缺失码返回 []）。
      // k > sylCodes.length（无效尾如 2 位坏码）→ 无组可出，pool 空。
      const code = sylCodes.slice(0, k).join("");
      for (const w of wordsOf(d.lexicon, code)) pool.push({ word: w, code });
    }
    const cap = isPartial ? Math.min(perGroup, 30) : perGroup;
    let count = 0;
    // rank 不截断：先 slotsMatch 过滤再计数截断（pin 声母时排名靠前的异声母词不挤占额度）。
    for (const c of rank(pool, userCounts)) {
      if (count >= cap || out.length >= limit) break;
      // 行级读音（Word.syls）；空（词库异常行）→ 跳过。
      if (c.syls.length === 0) continue;
      const seq = matchAndResolve(d.scheme, c.syls, c.code, derive, k);
      if (seq === null) continue;
      out.push({ text: c.text, weight: c.weight, score: c.score, syls: seq });
      count++;
    }
  }
  return out;
}

function rank(words: readonly PoolEntry[], userCounts: UserCounts): Scored[] {
  // 去重：同一词文本在多码下重复（如 多音字 两读音仅末位不同 → partial 池并集出现两次），
  // 保留权重最高的一条（连同该行的码与读音）。单码组本来无重复，此步无副作用。
  const best = new Map<string, PoolEntry>();
  for (const pw of words) {
    const cur = best.get(pw.word.text);
    if (cur === undefined || pw.word.weight > cur.word.weight) best.set(pw.word.text, pw);
  }
  return [...best.values()]
    .map((pw) => ({
      text: pw.word.text,
      weight: pw.word.weight,
      score: Math.log(1 + pw.word.weight) + USER_W * Math.log(1 + count(userCounts, pw.word.text)),
      code: pw.code,
      syls: pw.word.syls,
    }))
    .sort((a, b) => b.score - a.score || b.weight - a.weight);
}

/**
 * 逐槽严格匹配（数据已修复：每行 syls 与 code 段一致）。返回候选实际音节序列；不通过返回 null。
 *
 * - 行 syls 的音节码 != 槽码段（词典脏数据）→ 跳过该行，不猜读音（一致性兜底）。
 * - 按已定槽严格过滤：confirmSyl → 音节相等；confirmDigit/semiSyl → 声母相等；syl/digit → 无约束。
 */
function matchAndResolve(
  scheme: Scheme,
  syls: string,
  code: string,
  derive: readonly El[],
  k: number,
): string[] | null {
  if (code.length !== 2 * k) return null;
  const seq = syls.split(" ");
  if (seq.length !== k) return null;
  const eff: string[] = [];
  for (let i = 0; i < k; i++) {
    const el = derive[i];
    if (el === undefined) return null;
    const stored = seq[i];
    if (stored === undefined) return null;
    const seg = code.slice(2 * i, 2 * i + 2);
    if (scheme.sylToCode[stored] !== seg) return null;
    if (el.kind === "confirmSyl") {
      if (stored !== el.syl) return null;
    } else if (el.kind === "confirmDigit" || el.kind === "semiSyl") {
      if (initialOf(scheme, stored) !== el.init) return null;
    }
    eff.push(stored);
  }
  return eff;
}
