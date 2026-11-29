// composer.test.ts — 音节选择状态机（纯 el 转移；digits + picks + 候选派生输入）
import { beforeAll, describe, expect, it } from "vitest";
import {
  keyElts, pickElts, pinInitElts, pickWordElts,
  currentChunk, currentInit, digits, picks, rest, sealed, type El,
} from "../src/composer.js";
import { type Scheme } from "../src/scheme.js";
import { getScheme } from "./load.js";

let scheme: Scheme;

beforeAll(() => {
  scheme = getScheme();
});

/** 纯 el 转移壳：elts + 动作（失败返回 false 且状态不变）。撤销/清空是 UI 层职责，不在此测。 */
function typed(input: string) {
  let elts: readonly El[] = [];
  const act = (f: () => readonly El[]): boolean => {
    const next = f();
    const ok = next !== elts;
    elts = next;
    return ok;
  };
  for (const d of input) act(() => keyElts(scheme, elts, d));
  return {
    state: () => elts,
    act,
    key: (d: string) => act(() => keyElts(scheme, elts, d)),
    pick: (syl: string) => act(() => pickElts(scheme, elts, syl)),
    pinInit: (init: string) => act(() => pinInitElts(scheme, elts, init)),
    pickWord: (syls: readonly string[], hanzi: string) => act(() => pickWordElts(scheme, elts, syls, hanzi)),
    digits: () => digits(elts),
    picks: () => picks(elts),
    rest: () => rest(elts),
    chunk: () => currentChunk(elts),
    init: () => currentInit(elts),
    elts: () => elts,
    sealed: () => sealed(elts),
  };
}

describe("composer 音节选择状态机", () => {
  it("输入 6447 → digits/rest/currentChunk", () => {
    const c = typed("6447");
    expect(c.digits()).toBe("6447");
    expect(c.picks()).toEqual([]);
    expect(c.rest()).toBe("6447");
    expect(c.chunk()).toBe("64");
  });

  it("选 ni → picks 推进，rest 变 47，currentChunk=47", () => {
    const c = typed("6447");
    expect(c.pick("ni")).toBe(true);
    expect(c.picks()).toEqual([{ code: "64", syl: "ni" }]);
    expect(c.rest()).toBe("47");
    expect(c.chunk()).toBe("47");
  });

  it("选 ni+hao → 全部确认，rest 空", () => {
    const c = typed("6447");
    c.pick("ni");
    c.pick("hao");
    expect(c.picks()).toEqual([
      { code: "64", syl: "ni" },
      { code: "47", syl: "hao" },
    ]);
    expect(c.rest()).toBe("");
  });

  it("用户例：64 选 ni 打 4（撤销是 UI 层职责，不再由 composer 测）", () => {
    const c = typed("64");
    c.pick("ni");
    c.key("4");
    expect(c.digits()).toBe("644");
    expect(c.picks()).toEqual([{ code: "64", syl: "ni" }]);
    expect(c.rest()).toBe("4"); // 尾 digit 未确认
  });

  it("选非法音节（码不符）→ false", () => {
    const c = typed("64");
    expect(c.pick("hao")).toBe(false); // hao 码=47 ≠ 64
  });

  it("选不存在的音节 → false", () => {
    const c = typed("64");
    expect(c.pick("zzz")).toBe(false);
  });

  it("部分码：644 选 ni 后 rest=4 无完整音节 → currentChunk null", () => {
    const c = typed("644");
    expect(c.chunk()).toBe("64");
    c.pick("ni");
    expect(c.chunk()).toBe(null);
  });

  it("单键码 6 无音节（m/n 已移除，全部音节 2 位）", () => {
    const c = typed("6");
    expect(c.chunk()).toBe(null);
    expect(c.pick("m")).toBe(false);
    expect(c.picks()).toEqual([]);
  });

  it("非法键被忽略（非 0-9）", () => {
    const c = typed("");
    c.key("a");
    c.key(" ");
    c.key(".");
    expect(c.digits()).toBe("");
  });

  it("0 是合法码：20/60 为完整音节码（bei/bu/ei… / mei/mu/nei…）", () => {
    const c = typed("20");
    expect(c.digits()).toBe("20");
    expect(c.chunk()).toBe("20");
    expect(c.pick("bei")).toBe(true);
    expect(c.picks()).toEqual([{ code: "20", syl: "bei" }]);
    const d = typed("60");
    expect(d.chunk()).toBe("60");
    expect(d.pick("nei")).toBe(true);
  });

  it("pickWord 确认词全部音节，剩余码保留（643361948 → 你的名字，余 8）", () => {
    const c = typed("643361948");
    expect(c.pickWord(["ni", "de", "ming", "zi"], "你的名字")).toBe(true);
    expect(c.picks()).toEqual([
      { code: "64", syl: "ni", hanzi: "你" },
      { code: "33", syl: "de", hanzi: "的" },
      { code: "61", syl: "ming", hanzi: "名" },
      { code: "94", syl: "zi", hanzi: "字" },
    ]);
    expect(c.rest()).toBe("8"); // 剩余不完整尾
    expect(c.digits()).toBe("643361948"); // digits 不变
  });

  it("pickWord 词码等于 rest（完整候选）→ 确认全部音节（引擎据此自动上屏）", () => {
    const c = typed("6447");
    expect(c.pickWord(["ni", "hao"], "你好")).toBe(true);
    expect(c.picks()).toEqual([
      { code: "64", syl: "ni", hanzi: "你" },
      { code: "47", syl: "hao", hanzi: "好" },
    ]);
    expect(c.rest()).toBe("");
  });

  it("pickWord partial 尾：648 点「你这」→ 末槽 digit(8) 补全为 confirmChar（原「失败兜底」改为完成）", () => {
    const c = typed("648");
    expect(c.pickWord(["ni", "zhei"], "你这")).toBe(true);
    expect(c.elts()).toEqual([
      { kind: "confirmChar", code: "64", syl: "ni", hanzi: "你" },
      { kind: "confirmChar", code: "80", syl: "zhei", hanzi: "这" },
    ]);
    expect(c.rest()).toBe("");
  });

  it("数组不变式：6447→[syl64,syl47]；13 无效→[d1,d3]；6→[d6]；pickWord 后 confirmChar 序列；pick→confirmSyl→pickWord→confirmChar", () => {
    expect(typed("6447").elts()).toEqual([
      { kind: "syl", code: "64" },
      { kind: "syl", code: "47" },
    ]);
    expect(typed("13").elts()).toEqual([
      { kind: "digit", d: "1" },
      { kind: "digit", d: "3" },
    ]);
    expect(typed("6").elts()).toEqual([{ kind: "digit", d: "6" }]);
    const c = typed("643361948");
    c.pickWord(["ni", "de", "ming", "zi"], "你的名字");
    expect(c.elts()).toEqual([
      { kind: "confirmChar", code: "64", syl: "ni", hanzi: "你" },
      { kind: "confirmChar", code: "33", syl: "de", hanzi: "的" },
      { kind: "confirmChar", code: "61", syl: "ming", hanzi: "名" },
      { kind: "confirmChar", code: "94", syl: "zi", hanzi: "字" },
      { kind: "digit", d: "8" },
    ]);
    expect(c.sealed()).toBe(true);
    // 左列点音节 → confirmSyl（选定音节，参与推导）；点「你好」→ pickWord 补字 + 确认
    const d = typed("6447");
    expect(d.pick("ni")).toBe(true);
    expect(d.elts()).toEqual([
      { kind: "confirmSyl", code: "64", syl: "ni" },
      { kind: "syl", code: "47" },
    ]);
    expect(d.pickWord(["ni", "hao"], "你好")).toBe(true);
    expect(d.elts()).toEqual([
      { kind: "confirmChar", code: "64", syl: "ni", hanzi: "你" },
      { kind: "confirmChar", code: "47", syl: "hao", hanzi: "好" },
    ]);
    expect(d.sealed()).toBe(true);
  });

  it("多音字：得 归档码 33（de）——word_syls 取高频词条读音（de，非旧 dei）", () => {
    const c = typed("336194");
    expect(c.pickWord(["de"], "得")).toBe(true);
    expect(c.picks()).toEqual([{ code: "33", syl: "de", hanzi: "得" }]);
    expect(c.rest()).toBe("6194");
  });

  it("键长度上限 15", () => {
    const c = typed("");
    for (let i = 0; i < 16; i++) c.key("6");
    expect(c.digits().length).toBe(15);
  });
});

describe("composer 声母 pin（confirmDigit/semiSyl）", () => {
  it("6 → pinInit(n) → confirmDigit；同 n 再点取消；换 m 改声母", () => {
    const c = typed("6");
    expect(c.pinInit("n")).toBe(true);
    expect(c.elts()).toEqual([{ kind: "confirmDigit", d: "6", init: "n" }]);
    expect(c.init()).toBe("n");
    expect(c.chunk()).toBe(null);
    expect(c.digits()).toBe("6");
    expect(c.rest()).toBe("6");
    // 同 init 再点取消
    expect(c.pinInit("n")).toBe(true);
    expect(c.elts()).toEqual([{ kind: "digit", d: "6" }]);
    expect(c.init()).toBe(undefined);
    // 再 pin n 后换 m
    expect(c.pinInit("n")).toBe(true);
    expect(c.pinInit("m")).toBe(true);
    expect(c.elts()).toEqual([{ kind: "confirmDigit", d: "6", init: "m" }]);
  });

  it("6+n → 按 4 → semiSyl(64,n)（pin 随 key 合并），digits 不变", () => {
    const c = typed("6");
    c.pinInit("n");
    c.key("4");
    expect(c.elts()).toEqual([{ kind: "semiSyl", code: "64", init: "n" }]);
    expect(c.chunk()).toBe("64");
    expect(c.init()).toBe("n");
    expect(c.digits()).toBe("64");
    expect(c.rest()).toBe("64");
  });

  it("semiSyl(64,n)：pick(ni) 成功、pick(nie) 成功、pick(mi) 失败（声母不符）", () => {
    const c = typed("6");
    c.pinInit("n");
    c.key("4");
    expect(c.pick("ni")).toBe(true);
    expect(c.elts()).toEqual([{ kind: "confirmSyl", code: "64", syl: "ni" }]);
    const d = typed("6");
    d.pinInit("n");
    d.key("4");
    expect(d.pick("mi")).toBe(false); // mi 声母 m ≠ n
    expect(d.pick("nie")).toBe(true); // nie 声母 n ✓
  });

  it("非裸数字不能 pin：syl(64) 完整码 → false", () => {
    const c = typed("64");
    expect(c.pinInit("n")).toBe(false);
    expect(c.elts()).toEqual([{ kind: "syl", code: "64" }]);
  });
});
