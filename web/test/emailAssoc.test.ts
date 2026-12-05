// emailAssoc.test.ts — 上屏 `@` 后的邮箱域名候选触发（纯逻辑，与 android NineKeyController.commitChar 对齐）。
import { describe, expect, it } from "vitest";
import { EMAIL_SUFFIXES, emailSuggestionsFor } from "../src/emailAssoc.js";

describe("emailSuggestionsFor", () => {
  it("上屏 @ 显示域名候选", () => {
    expect(emailSuggestionsFor("@")).toBe(EMAIL_SUFFIXES);
    expect(emailSuggestionsFor("abc@")).toBe(EMAIL_SUFFIXES);
  });

  it("其它上屏（含点选域名本身）清空", () => {
    expect(emailSuggestionsFor("a")).toEqual([]);
    expect(emailSuggestionsFor("abc")).toEqual([]);
    expect(emailSuggestionsFor("gmail.com")).toEqual([]);
    expect(emailSuggestionsFor("")).toEqual([]);
  });
});
