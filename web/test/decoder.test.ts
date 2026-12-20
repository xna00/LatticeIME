// decoder.test.ts — 从状态推导候选 + 前缀兜底 + 词频学习 + 词边界封口（新状态数组模型）
import { beforeAll, describe, expect, it } from "vitest";
import { keyElts, pickElts, pickWordElts, pinInitElts, type El, type Pick } from "../src/composer.js";
import { createDecoder, candidates, type Decoder } from "../src/decoder.js";
import { bumpCounts, loadCounts, type UserCounts } from "../src/user.js";
import { getLexicon, getScheme } from "./load.js";

let decoder: Decoder;
let userCounts: UserCounts;

beforeAll(() => {
  userCounts = loadCounts();
  decoder = createDecoder(getLexicon(), getScheme());
});

/** 用纯 el 转移构建状态（digits 逐键 + 可选的 picks），返回 El[]（供 decoder 推导候选）。 */
function typed(digits: string, picks?: readonly Pick[]): El[] {
  const scheme = getScheme();
  let elts: readonly El[] = [];
  for (const d of digits) elts = keyElts(scheme, elts, d);
  if (picks !== undefined) {
    for (const p of picks) {
      if (p.hanzi === undefined) elts = pickElts(scheme, elts, p.syl); // confirmSyl
      else elts = pickWordElts(scheme, elts, [p.syl], p.hanzi); // confirmChar
    }
  }
  return elts;
}

describe("decoder 状态 → 候选", () => {
  it("644 → 你好居首（码前缀兜底，longer 直接上屏）", () => {
    const cands = candidates(typed("644"), decoder, userCounts);
    expect(cands.length).toBeGreaterThan(0);
    expect(cands[0]?.text).toBe("你好");
  });

  it("644 → 你好居首（部分音节组带 syls，pickWord 确认失败→直接上屏兜底），1 音节组（你/米）也在候选", () => {
    const cands = candidates(typed("644"), decoder, userCounts);
    expect(cands[0]?.text).toBe("你好");
    expect(cands[0]?.syls).toBeDefined(); // 部分音节组：词读音数据在，但尾槽半音节确认必失败
    const texts = cands.map((c) => c.text);
    expect(texts).toContain("你"); // k=1 组（码 64 单字）未被长组挤掉
    expect(texts).toContain("米");
    expect(texts).not.toContain("迷糊睡"); // 3 音节 > n=2 → 按「候选长度 ≤ n」滤掉
  });

  it("按 6（n=1 不完整尾）→ 只出 1 音节词，不漏出 牡丹江市(4音节)/木渎古镇", () => {
    const cands = candidates(typed("6"), decoder, userCounts);
    expect(cands.length).toBeGreaterThan(0);
    const texts = cands.map((c) => c.text);
    expect(texts).toContain("没"); // 码 60（mei/mu…）单字
    expect(texts).not.toContain("牡丹江市"); // 4 音节 > n=1
    expect(texts).not.toContain("木渎古镇"); // 4 音节 > n=1
  });

  it("35 → 精确命中 放 但 产 常 当 单 方 长 反 房 场 返（B 行为不掺前缀）", () => {
    const cands = candidates(typed("35"), decoder, userCounts);
    expect(cands.slice(0, 12).map((c) => c.text)).toEqual([
      "放", "但", "产", "常", "当", "单", "方", "长", "反", "房", "场", "返",
    ]);
  });

  it("35 左列选 chang → 长 保留且读音为 chang（数据修复后行 syls=chang）", () => {
    const elts = typed("35", [{ code: "35", syl: "chang" }]);
    const cands = candidates(elts, decoder, userCounts);
    const chang = cands.find((c) => c.text === "长");
    expect(chang).toBeDefined();
    expect(chang?.syls).toEqual(["chang"]);
    // 点选长 → 可确认上屏（confirmSyl chang 校验通过）
    const picked = pickWordElts(getScheme(), elts, chang?.syls ?? [], "长");
    expect(picked[picked.length - 1]).toMatchObject({ kind: "confirmChar", hanzi: "长", syl: "chang" });
    // 85（zhang）组仍按 zhang 命中长
    const zhang = candidates(typed("85", [{ code: "85", syl: "zhang" }]), decoder, userCounts);
    expect(zhang.find((c) => c.text === "长")?.syls).toEqual(["zhang"]);
  });

  it("3535 精确命中：常常 房产 防范 …", () => {
    const cands = candidates(typed("3535"), decoder, userCounts);
    expect(cands[0]?.text).toBe("常常");
    const texts = cands.slice(0, 12).map((c) => c.text);
    expect(texts).toContain("房产");
    expect(texts).toContain("防范");
  });

  it("词频学习：上屏房产后重输 3535 → 房产置顶", () => {
    userCounts = bumpCounts(userCounts, "房产");
    const cands = candidates(typed("3535"), decoder, userCounts);
    expect(cands[0]?.text).toBe("房产");
  });

  it("左列选 ni（confirmSyl）→ 候选按音节数分组：2音节组(你好/你管…)+1音节组(你/尼/拟…)，不含 米糕/好", () => {
    const cands = candidates(typed("6447", [{ code: "64", syl: "ni" }]), decoder, userCounts);
    const texts = cands.map((c) => c.text);
    expect(cands[0]?.text).toBe("你好");
    expect(cands[0]?.syls).toEqual(["ni", "hao"]);
    expect(texts).toContain("你管"); // 2 音节组：ni.guan（词码 6447）
    expect(texts).toContain("你"); // 1 音节组：词码 64
    expect(texts).toContain("拟");
    expect(texts).not.toContain("米糕"); // mi 前缀 → 被 ni 过滤
    expect(texts).not.toContain("迷幻");
    expect(texts).not.toContain("好"); // confirmSyl 参与推导，rest 47 不独立成词
    expect(texts).not.toContain("搞");
    // 分组序：2 音节组全在 1 音节组前
    const two = cands.findIndex((c) => c.syls?.length === 2);
    const one = cands.findIndex((c) => c.syls?.length === 1);
    expect(one).toBeGreaterThan(two);
  });

  it("左列选 ha（confirmSyl）→ 候选以 ha 开头：哈哈/蛤蛤/哈/蛤", () => {
    const cands = candidates(typed("424299", [{ code: "42", syl: "ha" }]), decoder, userCounts);
    const texts = cands.slice(0, 200).map((c) => c.text);
    expect(texts).toContain("哈哈"); // prefix：词码 4242（ha ha）
    expect(texts).toContain("蛤");
    expect(texts).toContain("哈");
    expect(cands.every((c) => (c.syls?.[0] ?? "") === "ha")).toBe(true); // 全部 ha 开头
  });

  it("定字（你，confirmChar）后 → rest=47 独立成词：含好 不含你好/米糕（词边界封口）", () => {
    const cands = candidates(typed("6447", [{ code: "64", syl: "ni", hanzi: "你" }]), decoder, userCounts);
    const texts = cands.slice(0, 200).map((c) => c.text);
    expect(texts).toContain("好");
    expect(texts).not.toContain("米糕"); // mi gao 是 64 词，非 rest 47
    expect(texts).not.toContain("你好"); // 你好是整词 6447，rest=47 起新词后不再出现
    expect(cands[0]?.syls).toBeDefined(); // rest 独立成词，可确认
  });

  it("无 picks → 不过滤（6447 含迷幻）", () => {
    const cands = candidates(typed("6447"), decoder, userCounts);
    const texts = cands.slice(0, 200).map((c) => c.text);
    expect(texts).toContain("迷幻");
  });

  it("空码 → 空候选", () => {
    expect(candidates([], decoder, userCounts)).toEqual([]);
  });

  it("0 码候选：20 → bei/bu 词（北/不/杯…）", () => {
    const cands = candidates(typed("20"), decoder, userCounts);
    expect(cands.length).toBeGreaterThan(0);
    expect(cands[0]?.text).toBe("不");
  });

  it("6447 含 1 音节组候选「你」（可确认 syls=[ni]），2 音节组居首", () => {
    const cands = candidates(typed("6447"), decoder, userCounts);
    const ni = cands.find((c) => c.text === "你");
    expect(ni).toBeDefined();
    expect(ni?.syls).toEqual(["ni"]);
    // 完整 2 音节组在前（首候选你好）
    expect(cands[0]?.text).toBe("你好");
    expect(cands[0]?.syls).toEqual(["ni", "hao"]);
  });

  it("643361948 无完整匹配 → 音节数降序分组：你的名字/你的命/你的/你", () => {
    const cands = candidates(typed("643361948"), decoder, userCounts);
    // 音节数降序分组：你的名字(4) → 你的命(3) → 你的(2) → 你(1)
    const idx = (w: string) => cands.findIndex((c) => c.text === w);
    expect(idx("你的名字")).toBeGreaterThanOrEqual(0);
    expect(idx("你的命")).toBeGreaterThan(idx("你的名字"));
    expect(idx("你的")).toBeGreaterThan(idx("你的命"));
    expect(idx("你")).toBeGreaterThan(idx("你的"));
    // 全部候选带 syls（部分音节组也带，pickWord 确认失败 → 直接上屏兜底）
    expect(cands.every((c) => c.syls !== undefined)).toBe(true);
  });

  it("rest 独立成词兜底：6468 + 选 nie(捏) → rest=68 的词", () => {
    const cands = candidates(typed("6468", [{ code: "64", syl: "nie", hanzi: "捏" }]), decoder, userCounts);
    expect(cands.length).toBeGreaterThan(0);
    expect(cands[0]?.text).toBe("能"); // 68 码词频最高
    expect(cands[0]?.syls?.length).toBe(1);
  });

  it("词边界封口：6447 确认「迷」后候选只从 rest=47 出，不再有 米糕（mi gao）", () => {
    const cands = candidates(typed("6447", [{ code: "64", syl: "mi", hanzi: "迷" }]), decoder, userCounts);
    expect(cands.find((c) => c.text === "米糕")).toBeUndefined();
    expect(cands.find((c) => c.text === "好")).toBeDefined();
    expect(cands.find((c) => c.text === "欢")).toBeDefined();
  });
});

describe("decoder 声母 pin（confirmDigit/semiSyl 槽过滤）", () => {
  it("6 无 pin 对照：米(mi)、你(ni) 都在；6+n → 只出 n 声母（有你无米）", () => {
    const d = typed("6");
    const off = candidates(d, decoder, userCounts).map((x) => x.text);
    expect(off).toContain("你");
    expect(off).toContain("米");
    // pinInit(n)：digit → confirmDigit
    const scheme = getScheme();
    let elts: readonly El[] = [];
    elts = keyElts(scheme, elts, "6");
    elts = pinInitElts(scheme, elts, "n");
    const texts = candidates(elts, decoder, userCounts).map((x) => x.text);
    expect(texts).toContain("你"); // ni 声母 n
    expect(texts).not.toContain("米"); // mi 声母 m 被 pin 过滤
  });

  it("6+n → 按 4 成 semiSyl(64,n)：64 候选只出 n 声母词（有你无米）", () => {
    // 先 pinInit(n)（confirmDigit）再 key(4)（合成 semiSyl(64,n)）
    const scheme = getScheme();
    let elts: readonly El[] = [];
    elts = keyElts(scheme, elts, "6");
    elts = pinInitElts(scheme, elts, "n");
    elts = keyElts(scheme, elts, "4");
    const texts = candidates(elts, decoder, userCounts).map((x) => x.text);
    expect(texts).toContain("你"); // ni 声母 n
    expect(texts).not.toContain("米"); // mi 声母 m 被过滤
  });
});
