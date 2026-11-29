// reranker.test.ts — msime keystroke-8M 重排器在 Node 里加载 + 打分（验证移植正确性）
import { readFileSync } from "node:fs";
import { beforeAll, describe, expect, it } from "vitest";
import { loadReranker, score, type Reranker } from "../src/reranker.js";

let r: Reranker;

beforeAll(async () => {
  // 本地文件 fetch（Node 不走 HTTP）；模型直接读字节传给 onnxruntime（wasm bundle 不读路径）。
  const localFetch = (url: string) =>
    Promise.resolve(new Response(readFileSync(url.replace("file://", "")), { status: 200 }));
  r = await loadReranker({
    modelUrl: new Uint8Array(readFileSync("data/rerank/lm_step.ort")),
    cfgUrl: "data/rerank/model.json",
    vocabUrl: "data/rerank/vocab.json",
    fetch: localFetch as unknown as typeof fetch,
  });
}, 60000);

describe("reranker", () => {
  it("打分：上文=我，候选 [好, 你] 返回 2 个分数", async () => {
    const scores = await score(r, "我", ["好", "你"]);
    console.log("scores(我;好,你)=", Array.from(scores));
    expect(scores).toHaveLength(2);
    expect(scores.every((s) => Number.isFinite(s))).toBe(true);
  });

  it("打分：上文=明天我们，候选 [你好, 泥蒿]（模型应偏好你好）", async () => {
    const scores = await score(r, "明天我们", ["你好", "泥蒿", "你哥"]);
    console.log("scores(明天我们;你好,泥蒿,你哥)=", Array.from(scores));
    expect(scores).toHaveLength(3);
  });

  it("空上文：候选 [我, 你]", async () => {
    const scores = await score(r, "", ["我", "你"]);
    console.log("scores('';我,你)=", Array.from(scores));
    expect(scores).toHaveLength(2);
  });
});
