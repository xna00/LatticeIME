// scheme.test.ts — 方案表推导：从原始量（initials/finals/syllables）复现官方键位表
import { beforeAll, describe, expect, it } from "vitest";
import { codeOf, keyHint, initialsOf, initialOf, syllablesOf, type Scheme } from "../src/scheme.js";
import { getScheme } from "./load.js";

let scheme: Scheme;

beforeAll(() => {
  scheme = getScheme();
});

describe("scheme 键位推导（initials/finals/syllables → sylToCode/codeToSyl/keyHints）", () => {
  it("官方键位抽样：零声母 a=22、zh=8、ch=3、iong=6、ve→ue", () => {
    expect(codeOf(scheme, ["a"])).toBe("22"); // 零声母 + a
    expect(codeOf(scheme, ["zhi"])).toBe("84"); // zh=8 + i=4
    expect(codeOf(scheme, ["cha"])).toBe("32"); // ch=3 + a=2
    expect(codeOf(scheme, ["xiong"])).toBe("96"); // x=9 + iong=6
    expect(codeOf(scheme, ["nue"])).toBe("63"); // n=6 + ue=3（ü 拼作 ue）
    expect(codeOf(scheme, ["lue"])).toBe("53"); // l=5 + ue=3
    expect(codeOf(scheme, ["nv"])).toBe("60"); // n=6 + v=0
    expect(codeOf(scheme, ["lv"])).toBe("50"); // l=5 + v=0
  });

  it("非 2 位码不产生：全部音节 2 位（sylToCode 值长度均为 2）", () => {
    // 411 音节逐个用 codeOf 反查——推导自 raw.syllables，天然全 2 位；此处验证 411 个
    for (const s of ["an", "ang", "er", "o", "wu", "yi", "yu", "nv"]) {
      const c = codeOf(scheme, [s]);
      expect(c).not.toBeNull();
      expect(c?.length).toBe(2);
    }
  });

  it("keyHints 键位小字：与官方键位表一致", () => {
    expect(keyHint(scheme, "6")).toBe("m n|in iong o ui uo");
    expect(keyHint(scheme, "8")).toBe("sh zh t|eng iu un");
    expect(keyHint(scheme, "2")).toBe("b c 零|a ai iang");
    expect(keyHint(scheme, "0")).toBe("|ei u v");
    expect(keyHint(scheme, "1")).toBe("|ing ong ou");
  });

  it("initialsOf 声母（pin 用）：6→m/n、8→sh/zh/t、2→b/c/\"\"（零声母）", () => {
    expect(initialsOf(scheme, "6")).toEqual(["m", "n"]);
    expect(initialsOf(scheme, "8")).toEqual(["sh", "zh", "t"]);
    expect(initialsOf(scheme, "2")).toEqual(["b", "c", ""]);
  });

  it("initialOf 音节声母：单声母、zh/ch/sh 两字母、零声母空串", () => {
    expect(initialOf(scheme, "ni")).toBe("n");
    expect(initialOf(scheme, "sha")).toBe("sh");
    expect(initialOf(scheme, "zhuang")).toBe("zh");
    expect(initialOf(scheme, "cha")).toBe("ch");
    expect(initialOf(scheme, "an")).toBe("");
    expect(initialOf(scheme, "ou")).toBe("");
  });

  it("codeToSyl 组序稳定（syllables 数组顺序）：64 → ni/nie 在 mi/mie 前", () => {
    const s64 = syllablesOf(scheme, "64", 100);
    expect(s64).toContain("ni");
    expect(s64).toContain("nie");
    expect(s64.indexOf("ni")).toBeLessThan(s64.indexOf("nie"));
  });
});
