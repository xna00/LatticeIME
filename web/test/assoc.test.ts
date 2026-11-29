// assoc.test.ts — 上屏联想表：TSV 解析 / 查表 / 上屏键边界
import { describe, expect, it } from "vitest";
import { assocKeyOf, assocOf, createAssoc } from "../src/assoc.js";

describe("assoc 上屏联想表", () => {
  it("解析 TSV：上词 → 下一词列表；跳过空行/注释/无下一词", () => {
    const a = createAssoc("# 注释\n你\t好\t们\t的\n我们\t一起\t公司\n\n坏行\n");
    expect(assocOf(a, "你")).toEqual(["好", "们", "的"]);
    expect(assocOf(a, "我们")).toEqual(["一起", "公司"]);
    expect(assocOf(a, "坏行")).toEqual([]);
    expect(assocOf(a, "无")).toEqual([]);
  });

  it("同名上词取首行", () => {
    const a = createAssoc("你\t好\n你\t们\n");
    expect(assocOf(a, "你")).toEqual(["好"]);
  });

  it("assocKeyOf 只认纯汉字", () => {
    expect(assocKeyOf("你好")).toBe("你好");
    expect(assocKeyOf("你")).toBe("你");
    expect(assocKeyOf("你好，")).toBe("");
    expect(assocKeyOf(" ")).toBe("");
    expect(assocKeyOf("abc")).toBe("");
    expect(assocKeyOf("")).toBe("");
  });
});
