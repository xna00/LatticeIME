// test/lexicon.test.ts — 词库纯函数单测（mergeLexicon：用户词库并入静态词典）。
import { describe, expect, it } from "vitest";
import { createLexicon, mergeLexicon, wordsOf } from "../src/lexicon.js";

describe("mergeLexicon", () => {
  it("空 extra 返回 base 同一引用", () => {
    const base = createLexicon("64\tni\t你\t10");
    expect(mergeLexicon(base, createLexicon(""))).toBe(base);
  });

  it("新码追加组、同码词追加到组尾", () => {
    const base = createLexicon("64\tni\t你\t10\n6455\tni kan\t你看\t5");
    const extra = createLexicon("64\tni\t拟\t1\n64555564\tni kan kan ni\t你看看你\t1");
    const m = mergeLexicon(base, extra);
    expect(wordsOf(m, "64").map((w) => w.text)).toEqual(["你", "拟"]);
    expect(wordsOf(m, "6455").map((w) => w.text)).toEqual(["你看"]);
    expect(wordsOf(m, "64555564").map((w) => w.text)).toEqual(["你看看你"]);
    // 每行自带读音（行级）：拟 = ni，你看看你 = ni kan kan ni
    expect(wordsOf(m, "64").find((w) => w.text === "拟")?.syls).toBe("ni");
    expect(wordsOf(m, "64555564")[0]?.syls).toBe("ni kan kan ni");
    // base 原数据不被改动
    expect(wordsOf(base, "64").map((w) => w.text)).toEqual(["你"]);
    expect(wordsOf(base, "64")[0]?.syls).toBe("ni");
  });
});
