// composer.ts — 音节选择状态机（纯 el 转移；撤销栈/上屏由 UI 层管理）
//
// 状态 = readonly El[]（按输入顺序，确认度递增）：
//   digit        单个数字（待配对 / 无效尾 / 不完整尾）
//   confirmDigit 半个音节（尾部唯一 digit），声母已确认（左列点声母，如 6→n）
//   syl          未确认的完整 2 位音节（已按 2 位优先分组）
//   semiSyl      完整 2 位码，声母已确认、音节未定（待左列选音节，如 64+n→ni/nie）
//   confirmSyl   已选定音节（左列点音节：消歧选定该码的音节，拼音已定、字/词未定）
//   confirmChar  已确认汉字（点候选字/词：音节+字都定）
//
// 不变式：confirmed(confirmSyl|confirmChar) 码拼接 = 输入前缀；未确认段 = [syl|semiSyl…, digit|confirmDigit…]。
// 词推导从「最后一个 confirmChar 之后」开始（confirmChar 封口；confirmSyl 是已定音节前缀，
// 参与推导——候选词以选定音节开头，如 6447 选 ni → 你好/你管/你告…/你/拟…）。
// confirmDigit/semiSyl 的 init 约束对应音节槽首字母（seq[i][0]===init，零声母如 a 亦可）。
//
// 函数式：状态是**不可变 readonly El[]**；转移函数为纯函数（动作 → 新数组；失败/无操作返回
// 原引用）。查询（digits/picks/rest/…）是模块级纯函数。无撤销栈（UI 管理快照）、无上屏 effect
// （UI 判全确认后提交）——引擎只做「el 转移 + 候选派生」。
import { codeOf, initialOf, splitCodes, type Scheme } from "./scheme.js";

export type El =
  | { readonly kind: "digit"; readonly d: string }
  | { readonly kind: "confirmDigit"; readonly d: string; readonly init: string }
  | { readonly kind: "syl"; readonly code: string }
  | { readonly kind: "semiSyl"; readonly code: string; readonly init: string }
  | { readonly kind: "confirmSyl"; readonly code: string; readonly syl: string }
  | { readonly kind: "confirmChar"; readonly code: string; readonly syl: string; readonly hanzi: string };

/** 元素的码贡献：digit/confirmDigit → 单个数字；其余 → 完整码。 */
export function elCode(e: El): string {
  return e.kind === "digit" || e.kind === "confirmDigit" ? e.d : e.code;
}

export type Pick = {
  readonly code: string;
  readonly syl: string;
  /** 已确认汉字（点候选字/词时带）；左列点音节（confirmSyl）无 → 顶栏显示拼音。 */
  readonly hanzi?: string;
}

// ---- 转移（纯，不可变；失败/无操作返回原引用） ----

export function keyElts(scheme: Scheme, elts: readonly El[], d: string): readonly El[] {
  if (!/^[0-9]$/.test(d)) return elts;
  if (digits(elts).length >= 15) return elts;
  return withKey(scheme, elts, d);
}

export function pinInitElts(scheme: Scheme, elts: readonly El[], init: string): readonly El[] {
  const i = firstUnconfirmed(elts);
  const el = elts[i];
  if (el === undefined) return elts;
  if (el.kind === "digit") {
    const next = [...elts];
    next[i] = { kind: "confirmDigit", d: el.d, init };
    return next;
  }
  if (el.kind === "confirmDigit") {
    const next = [...elts];
    // 同 init 再点取消；换 init 改声母
    next[i] = el.init === init ? { kind: "digit", d: el.d } : { kind: "confirmDigit", d: el.d, init };
    return next;
  }
  return elts; // syl/semiSyl/confirmSyl/confirmChar → 非裸数字，不能 pin 声母
}

export function pickElts(scheme: Scheme, elts: readonly El[], syl: string): readonly El[] {
  const chunk = currentChunk(elts);
  if (chunk === null) return elts;
  if (codeOf(scheme, [syl]) !== chunk) return elts;
  const i = firstUnconfirmed(elts);
  const el = elts[i];
  if (el === undefined) return elts;
  if (el.kind === "syl") {
    if (el.code !== chunk) return elts;
  } else if (el.kind === "semiSyl") {
    // 半确认音节：所选音节必须匹配已确认声母（如 64+n → ni/nie，不能 mi/mie）
    if (el.code !== chunk || initialOf(scheme, syl) !== el.init) return elts;
  } else {
    return elts;
  }
  const next = [...elts];
  next[i] = { kind: "confirmSyl", code: chunk, syl };
  return next;
}

export function pickWordElts(scheme: Scheme, elts: readonly El[], syls: readonly string[], hanzi: string): readonly El[] {
  const chars = [...hanzi];
  if (chars.length !== syls.length) return elts;
  const start = deriveStart(elts);
  const next = [...elts];
  for (let k = 0; k < syls.length; k++) {
    const sk = syls[k];
    const ch = chars[k];
    const el = elts[start + k];
    if (sk === undefined || ch === undefined) return elts;
    if (el === undefined) return elts;
    let ck: string;
    if (el.kind === "confirmSyl") {
      if (el.syl !== sk) return elts;
      ck = el.code;
    } else if (el.kind === "syl" || el.kind === "semiSyl") {
      ck = el.code;
    } else if (start + k === elts.length - 1) {
      // partial 尾（derive 末槽 digit/confirmDigit 半音节）：词最后音节补全该槽 → 转 confirmChar。
      //   如 648 点「你太」→ 末槽 digit(8) 补 tai → confirmChar(code="84")；全确认后由 UI 判提交。
      //   code 取该音节完整码（与 confirmChar 常态一致）；原始输入只打了半码，瞬时 digits 略长，
      //   但随即全确认→上屏→清空，无实际影响。仅末槽可转化（decoder 仅末槽半音节，其余为 bug）。
      const full = codeOf(scheme, [sk]);
      if (full === null) return elts;
      ck = full;
    } else {
      return elts; // digit/confirmDigit 非末槽 → 结构 bug（decoder 仅末槽半音节）
    }
    next[start + k] = { kind: "confirmChar", code: ck, syl: sk, hanzi: ch };
  }
  return next;
}

// ---- 查询（纯，从状态推导） ----

export function digits(elts: readonly El[]): string {
  return elts.map(elCode).join("");
}

export function picks(elts: readonly El[]): readonly Pick[] {
  const out: Pick[] = [];
  for (const e of elts) {
    if (e.kind === "confirmSyl") out.push({ code: e.code, syl: e.syl });
    else if (e.kind === "confirmChar") out.push({ code: e.code, syl: e.syl, hanzi: e.hanzi });
  }
  return out;
}

/** 未确认部分 = 未确认段的码拼接。 */
export function rest(elts: readonly El[]): string {
  return elts.slice(firstUnconfirmed(elts)).map(elCode).join("");
}

/** 当前音节块码：未确认段首个完整音节码（数组已按 2 位优先分组）；无完整码返回 null。 */
export function currentChunk(elts: readonly El[]): string | null {
  const el = elts[firstUnconfirmed(elts)];
  return el !== undefined && (el.kind === "syl" || el.kind === "semiSyl") ? el.code : null;
}

/** 当前未确认首元素的声母 pin（semiSyl/confirmDigit 的 init；syl/digit 无 → undefined）。 */
export function currentInit(elts: readonly El[]): string | undefined {
  const el = elts[firstUnconfirmed(elts)];
  return el !== undefined && (el.kind === "semiSyl" || el.kind === "confirmDigit")
    ? el.init
    : undefined;
}

/** 词边界封口：最后一个已确认元素是 confirmChar（字定）→ true（跳过尾部 digit/syl）。 */
export function sealed(elts: readonly El[]): boolean {
  for (let i = elts.length - 1; i >= 0; i--) {
    const e = elts[i];
    if (e !== undefined && (e.kind === "confirmSyl" || e.kind === "confirmChar")) {
      return e.kind === "confirmChar";
    }
  }
  return false;
}

// ---- 私有辅助（纯） ----

/** derive 段起始 = 最后一个 confirmChar 之后（confirmChar 封口；confirmSyl 参与推导）。 */
function deriveStart(state: readonly El[]): number {
  for (let i = state.length - 1; i >= 0; i--) {
    if (state[i]?.kind === "confirmChar") return i + 1;
  }
  return 0;
}

function firstUnconfirmed(state: readonly El[]): number {
  for (let i = 0; i < state.length; i++) {
    const k = state[i]?.kind;
    if (k !== "confirmSyl" && k !== "confirmChar") return i;
  }
  return state.length;
}

/**
 * key 的状态推进：尾部数字串追加 d 后按 2 位优先重新分组。
 * 未确认段 = [syl…, digit…]（不变式），digit 运行从第一个 digit 起；重分组只作用于
 * 该运行（前面的 syl 不动）。splitCodes 停在不完整处，故 remainder 保持为 digit。
 */
function withKey(scheme: Scheme, state: readonly El[], d: string): readonly El[] {
  // 未确认段 = [syl…, digit…]（不变式），confirmed 段无 digit → 首个 digit 即尾部运行起点。
  const digitStart = state.findIndex((e) => e.kind === "digit" || e.kind === "confirmDigit");
  if (digitStart < 0) return [...state, { kind: "digit", d }];
  const run = state.slice(digitStart).map(elCode).join("") + d;
  // run 首元素（尾部 digit）的声母 pin：合成完整码后传给首元素（syl→semiSyl，digit→confirmDigit）
  const startEl = state[digitStart];
  const pin0 = startEl?.kind === "confirmDigit" ? startEl.init : undefined;
  const sylCodes = splitCodes(scheme, run);
  // splitCodes 恒切 2 位块（scheme 全音节 2 位码），故已消费 = 块数 * 2，剩余为 digit 尾。
  const tail: El[] = [
    ...sylCodes.map((code) => ({ kind: "syl" as const, code })),
    ...[...run.slice(sylCodes.length * 2)].map((ch) => ({ kind: "digit" as const, d: ch })),
  ];
  const first = tail[0];
  if (pin0 !== undefined && first !== undefined) {
    if (first.kind === "syl") tail[0] = { kind: "semiSyl", code: first.code, init: pin0 };
    else if (first.kind === "digit") tail[0] = { kind: "confirmDigit", d: first.d, init: pin0 };
  }
  return [...state.slice(0, digitStart), ...tail];
}
