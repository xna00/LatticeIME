// engine.ts — 输入引擎（纯组合状态机：el 转移 + 候选派生；撤销栈/上屏/清理由 UI 层管理）。
//
// Engine 是不可变值：持有 elts（组合元素）+ 派生 cands + userCounts。动作方法（key/pick/pinInit/
// pickWord/clear）返回**新 Engine**（失败/无操作返回 this，引用相等可判突变）。无撤销栈、无上屏
// effect——何时撤销/上屏/清理由 UI 决定（UI 用 commitText 判「全确认→提交」、外部快照栈做撤销）。
//
// 纯函数式：转移委托 composer.ts 的 *Elts 纯函数；候选由 decoder.candidates 派生。
import {
  keyElts, pinInitElts, pickElts, pickWordElts,
  currentChunk, currentInit, digits, picks, rest, type El,
} from "./composer.js";
import { Cand, Decoder, candidates } from "./decoder.js";
import { Scheme } from "./scheme.js";
import { UserCounts } from "./user.js";

/** 引擎动作（= 可撤销的组合动作；backspace/clear 是 UI 层职责）。 */
export type EngineAction =
  | { type: "key"; d: string }
  | { type: "pinInit"; init: string }
  | { type: "pick"; syl: string }
  | { type: "pickWord"; syls: readonly string[]; hanzi: string };

/** 不可变引擎值：el 状态 + 派生候选 + 用户词频。 */
export class Engine {
  readonly elts: readonly El[];
  readonly cands: readonly Cand[];
  readonly userCounts: UserCounts;
  private readonly scheme: Scheme;
  private readonly decoder: Decoder;

  constructor(scheme: Scheme, decoder: Decoder, elts: readonly El[], userCounts: UserCounts) {
    this.scheme = scheme;
    this.decoder = decoder;
    this.elts = elts;
    this.userCounts = userCounts;
    this.cands = candidates(elts, decoder, userCounts);
  }

  // ---- 转移（返回新 Engine；失败/无操作返回 this） ----

  key(d: string): Engine { return this.forward(keyElts(this.scheme, this.elts, d)); }
  pinInit(init: string): Engine { return this.forward(pinInitElts(this.scheme, this.elts, init)); }
  pick(syl: string): Engine { return this.forward(pickElts(this.scheme, this.elts, syl)); }
  pickWord(syls: readonly string[], hanzi: string): Engine {
    return this.forward(pickWordElts(this.scheme, this.elts, syls, hanzi));
  }
  /** 清空组合（保留 userCounts）。UI 在「重输/上屏后」调用。 */
  clear(): Engine { return this.elts.length === 0 ? this : this.forward([]); }
  /** 撤销恢复：从外部快照 elts 重建（cands 重新派生）。 */
  restore(elts: readonly El[]): Engine { return new Engine(this.scheme, this.decoder, elts, this.userCounts); }
  /** 换 userCounts（上屏计用户词频后）。 */
  withCounts(userCounts: UserCounts): Engine { return new Engine(this.scheme, this.decoder, this.elts, userCounts); }
  /** 按动作分发（UI 漏斗用）。 */
  reduce(a: EngineAction): Engine {
    switch (a.type) {
      case "key": return this.key(a.d);
      case "pinInit": return this.pinInit(a.init);
      case "pick": return this.pick(a.syl);
      case "pickWord": return this.pickWord(a.syls, a.hanzi);
    }
  }

  private forward(nextElts: readonly El[]): Engine {
    return nextElts === this.elts ? this : new Engine(this.scheme, this.decoder, nextElts, this.userCounts);
  }
}

/** 引擎工厂：绑定 scheme + decoder，产出初始/恢复的 Engine。 */
export type EngineFactory = {
  empty: (userCounts: UserCounts) => Engine;
}

export function createEngine(scheme: Scheme, decoder: Decoder): EngineFactory {
  const empty = (userCounts: UserCounts): Engine => new Engine(scheme, decoder, [], userCounts);
  return { empty };
}

// ---- 查询（纯，从 Engine 派生） ----

export function bufferText(e: Engine): string {
  return digits(e.elts);
}

export function enginePicks(e: Engine) {
  return picks(e.elts);
}

export function engineRest(e: Engine): string {
  return rest(e.elts);
}

export function engineCurrentChunk(e: Engine): string | null {
  return currentChunk(e.elts);
}

export function engineCurrentInit(e: Engine): string | undefined {
  return currentInit(e.elts);
}

/** 全确认（所有 elt 为 confirmChar，且非空）→ 拼接上屏文本；否则 null（UI 据此决定提交）。 */
export function commitText(e: Engine): string | null {
  const els = e.elts;
  if (els.length === 0) return null;
  let text = "";
  for (const el of els) {
    if (el.kind !== "confirmChar") return null;
    text += el.hanzi;
  }
  return text;
}
