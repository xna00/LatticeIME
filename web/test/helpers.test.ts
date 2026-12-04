// test/helpers.test.ts — UI helpers 单测（restDisplay：顶栏读音随首候选词）
import { beforeAll, describe, expect, it } from "vitest";
import { createDecoder } from "../src/decoder.js";
import { createEngine, type Engine } from "../src/engine.js";
import { restDisplay } from "../src/ui/helpers.js";
import { loadCounts } from "../src/user.js";
import { getLexicon, getScheme } from "./load.js";

let scheme: ReturnType<typeof getScheme>;
let lexicon: ReturnType<typeof getLexicon>;

beforeAll(() => {
  scheme = getScheme();
  lexicon = getLexicon();
});

function typed(digits: string): Engine {
  const eng = createEngine(scheme, createDecoder(lexicon, scheme));
  let es: Engine = eng.empty(loadCounts());
  for (const d of digits) es = es.key(d);
  return es;
}

describe("restDisplay", () => {
  it("候选词为输入严格前缀：顶栏读音 = 候选读音 + 尾码默认读音（64555564 → ni kan kan mi）", () => {
    const es = typed("64555564");
    // 前置：首候选「你看看」(ni kan kan) 是输入 64555564 的前缀（未覆盖尾码 64）
    expect(es.cands[0]?.text).toBe("你看看");
    // 修复前回退 partialDisplay 得 mi kan kan mi（mi≠ni）；修复后随候选读音 + 尾码默认
    expect(restDisplay(es, scheme)).toBe("ni kan kan mi");
  });

  it("候选词恰覆盖输入：顶栏读音 = 候选读音（6447 → ni hao）", () => {
    const es = typed("6447");
    expect(restDisplay(es, scheme)).toBe("ni hao");
  });
});
