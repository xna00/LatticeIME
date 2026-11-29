// engine.test.ts — Engine 集成（key/pick/退格/上屏/清空；全确认自动上屏）
import { beforeAll, describe, expect, it } from "vitest";
import { createDecoder } from "../src/decoder.js";
import {
  createEngine, bufferText, commitText, engineCurrentChunk, engineCurrentInit, enginePicks, engineRest,
  type Engine, type EngineAction,
} from "../src/engine.js";
import { bumpCounts, loadCounts } from "../src/user.js";
import type { El } from "../src/composer.js";
import { getLexicon, getScheme } from "./load.js";

let scheme: ReturnType<typeof getScheme>;
let lexicon: ReturnType<typeof getLexicon>;

beforeAll(() => {
  scheme = getScheme();
  lexicon = getLexicon();
});

/** Engine 壳：状态 + dispatch + 外部撤销栈（模拟 NineKeys 的 UI 撤销）+ 上屏收集。 */
function freshEngine() {
  const eng = createEngine(scheme, createDecoder(lexicon, scheme));
  let es: Engine = eng.empty(loadCounts());
  let undoStack: (readonly El[])[] = [];
  const committed: string[] = [];
  const dispatch = (a: EngineAction): boolean => {
    const before = es;
    const r = es.reduce(a);
    if (r.elts !== es.elts) undoStack.push(es.elts); // 候选集变 → 压撤销栈
    const auto = commitText(r);
    if (auto !== null) {
      committed.push(auto);
      undoStack = []; // 上屏 → 清组合级撤销
      es = r.clear().withCounts(bumpCounts(r.userCounts, auto));
    } else {
      es = r;
    }
    return es !== before;
  };
  const backspace = (): boolean => {
    const prev = undoStack.pop();
    if (prev !== undefined) { es = es.restore(prev); return true; }
    return false;
  };
  const commit = (i: number): void => {
    const c = es.cands[i];
    if (c !== undefined) dispatch({ type: "pickWord", syls: c.syls, hanzi: c.text });
  };
  return {
    state: () => es,
    dispatch,
    committed,
    onKey: (d: string) => dispatch({ type: "key", d }),
    pick: (syl: string) => dispatch({ type: "pick", syl }),
    pinInit: (init: string) => dispatch({ type: "pinInit", init }),
    backspace,
    commit,
    buffer: () => bufferText(es),
    chunk: () => engineCurrentChunk(es),
    init: () => engineCurrentInit(es),
    picks: () => enginePicks(es),
    rest: () => engineRest(es),
    cands: () => es.cands,
  };
}

describe("engine 集成", () => {
  it("onKey 6447 → buffer，pick ni 推进（confirmSyl 选定音节，参与推导）", () => {
    const e = freshEngine();
    for (const d of ["6", "4", "4", "7"]) e.onKey(d);
    expect(e.buffer()).toBe("6447");
    expect(e.chunk()).toBe("64");
    expect(e.pick("ni")).toBe(true);
    expect(e.picks()).toEqual([{ code: "64", syl: "ni" }]); // 无汉字
    expect(e.rest()).toBe("47");
    expect(e.cands()[0]?.text).toBe("你好"); // 候选以 ni 开头
  });

  it("commit 上屏候选词并清组合（longer 候选直接上屏）", () => {
    const e = freshEngine();
    for (const d of ["6", "4", "4"]) e.onKey(d);
    const cands = e.cands();
    expect(cands.length).toBeGreaterThan(0);
    e.commit(0); // 644 无精确 → 你好(longer) 直接上屏（effect）
    expect(e.committed).toEqual([cands[0]?.text]);
    expect(e.buffer()).toBe("");
    expect(e.picks()).toEqual([]);
  });

  it("backspace 撤销组合动作，空则 false（删上屏字符）", () => {
    const e = freshEngine();
    e.onKey("6");
    expect(e.backspace()).toBe(true);
    expect(e.backspace()).toBe(false);
  });

  it("pick 非法 → false 且状态不变", () => {
    const e = freshEngine();
    for (const d of ["6", "4"]) e.onKey(d);
    expect(e.pick("hao")).toBe(false);
    expect(e.picks()).toEqual([]);
    expect(e.buffer()).toBe("64");
  });

  it("commit 前缀候选 → 确认词音节（不上屏），剩余码保留、不清空", () => {
    const e = freshEngine();
    for (const d of "643361948") e.onKey(d);
    const cands = e.cands();
    const ni = cands.find((c) => c.text === "你的名字");
    expect(ni).toBeDefined();
    e.commit(cands.indexOf(ni!));
    expect(e.committed).toEqual([]); // 未上屏
    expect(e.buffer()).toBe("643361948"); // 组合未清
    expect(e.rest()).toBe("8"); // 剩余保留
    expect(e.picks()).toEqual([
      { code: "64", syl: "ni", hanzi: "你" },
      { code: "33", syl: "de", hanzi: "的" },
      { code: "61", syl: "ming", hanzi: "名" },
      { code: "94", syl: "zi", hanzi: "字" },
    ]);
  });

  it("exact-full 候选点击 → 全部确认 → 自动上屏（effect）", () => {
    const e = freshEngine();
    for (const d of "6447") e.onKey(d);
    const cands = e.cands();
    expect(cands[0]?.text).toBe("你好"); // 完整 2 音节组
    expect(cands[0]?.syls).toEqual(["ni", "hao"]);
    e.commit(0); // pickWord + 自动上屏（effect）
    expect(e.committed).toEqual(["你好"]);
    expect(e.buffer()).toBe("");
    expect(e.picks()).toEqual([]);
  });

  it("左列点 ni → 候选按音节数分组（2音节组/1音节组）→ 点你（1音节组）→ 点好 → 自动上屏「你好」", () => {
    const e = freshEngine();
    for (const d of "6447") e.onKey(d);
    expect(e.pick("ni")).toBe(true); // confirmSyl 选定 ni，参与推导
    const cands = e.cands();
    expect(cands[0]?.text).toBe("你好");
    expect(cands[0]?.syls).toEqual(["ni", "hao"]);
    const ni = cands.find((c) => c.text === "你");
    expect(ni).toBeDefined();
    e.commit(cands.indexOf(ni!)); // 点你 → pickWord 确认 ni=你
    expect(e.picks()).toEqual([{ code: "64", syl: "ni", hanzi: "你" }]);
    const after = e.cands();
    expect(after[0]?.text).toBe("好"); // confirmChar 封口 → rest=47 独立成词
    expect(after[0]?.syls).toBeDefined();
    e.commit(0); // 点好 → pickWord → 自动上屏
    expect(e.committed).toEqual(["你好"]);
  });

  it("rest 独立成词兜底：6468 选 nie（confirmSyl）→ 候选=nie 单字 → 点捏（定字）→ rest=68 → 点能 → 自动上屏「捏能」", () => {
    const e = freshEngine();
    for (const d of "6468") e.onKey(d);
    expect(e.pick("nie")).toBe(true); // 左列选 nie，选定音节
    const chars = e.cands();
    expect(chars[0]?.text).toBe("捏"); // nie 单字（1 音节组）
    expect(chars[0]?.syls).toEqual(["nie"]);
    e.commit(0); // 点捏 → pickWord([nie],捏) → confirmChar
    expect(e.picks()).toEqual([{ code: "64", syl: "nie", hanzi: "捏" }]);
    const cands = e.cands();
    expect(cands[0]?.text).toBe("能"); // 68 码词频最高
    expect(cands[0]?.syls).toBeDefined();
    e.commit(0); // 能 完整组 → 确认 → 自动上屏
    expect(e.committed).toEqual(["捏能"]);
    expect(e.buffer()).toBe("");
  });

  it("partial 尾候选点击：648 点「你这」→ 末槽 digit 补全 → 自动上屏「你这」（原失败兜底路径不再触发）", () => {
    const e = freshEngine();
    for (const d of "648") e.onKey(d);
    const idx = e.cands().findIndex((c) => c.text === "你这");
    expect(idx).toBeGreaterThanOrEqual(0);
    e.commit(idx);
    expect(e.committed).toEqual(["你这"]);
    expect(e.buffer()).toBe("");
  });

  it("用户场景：你的名字 + 84（是）→ 自动上屏「你的名字是」", () => {
    const e = freshEngine();
    for (const d of "643361948") e.onKey(d);
    const zi = e.cands().findIndex((c) => c.text === "你的名字");
    expect(zi).toBeGreaterThanOrEqual(0);
    e.commit(zi); // prefix 确认音节
    for (const d of "4") e.onKey(d); // rest 8→84 = shi
    const cands = e.cands();
    expect(cands[0]?.text).toBe("是");
    expect(cands[0]?.syls).toBeDefined();
    e.commit(0); // 是 exact-full → 确认 → 自动上屏
    expect(e.committed).toEqual(["你的名字是"]);
  });

  it("词边界封口 engine：6447 点「迷」→ 候选无 米糕 有 好/欢 → 点欢自动上屏「迷欢」", () => {
    const e = freshEngine();
    for (const d of "6447") e.onKey(d);
    const idx = e.cands().findIndex((c) => c.text === "迷");
    expect(idx).toBeGreaterThanOrEqual(0);
    e.commit(idx); // 确认 迷，词边界封口
    const cands = e.cands();
    expect(cands.find((c) => c.text === "米糕")).toBeUndefined(); // 不再续 mi gao
    const huan = cands.findIndex((c) => c.text === "欢");
    expect(huan).toBeGreaterThanOrEqual(0);
    e.commit(huan); // 欢 exact-full → 确认 → 自动上屏
    expect(e.committed).toEqual(["迷欢"]); // 迷 + 欢
  });

  it("多音字前缀候选：336194 点「得」（word_syls 高频词条=de，与归档码 33 一致）可选中", () => {
    const e = freshEngine();
    for (const d of "336194") e.onKey(d);
    const idx = e.cands().findIndex((c) => c.text === "得");
    expect(idx).toBeGreaterThanOrEqual(0);
    e.commit(idx); // prefix 确认音节，不上屏
    expect(e.picks()).toEqual([{ code: "33", syl: "de", hanzi: "得" }]);
    expect(e.rest()).toBe("6194");
    expect(e.cands().length).toBeGreaterThan(0); // 剩余码出候选（名字…）
    expect(e.committed).toEqual([]);
  });

  it("声母 pin：6 → pinInit(n) 收窄候选（有你无米）→ 按 4 成 semiSyl 仍收窄", () => {
    const e = freshEngine();
    e.onKey("6");
    expect(e.cands().map((c) => c.text)).toContain("米"); // 未 pin 有米
    expect(e.pinInit("n")).toBe(true);
    let texts = e.cands().map((c) => c.text);
    expect(texts).toContain("你");
    expect(texts).not.toContain("米"); // pin n 过滤米
    expect(e.chunk()).toBe(null); // 仍半音节
    e.onKey("4");
    expect(e.chunk()).toBe("64"); // 合并成 semiSyl(64,n)
    expect(e.init()).toBe("n");
    texts = e.cands().map((c) => c.text);
    expect(texts).toContain("你");
    expect(texts).not.toContain("米");
  });
});
