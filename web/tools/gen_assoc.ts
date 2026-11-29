// gen_assoc.ts — 用现有字级 LM 离线生成「上屏联想表」共享 data/assoc.tsv。
//   对每个常用上词（词频 top N）给候选池（top M 词）打分，取 top 6 下一词。
//   用法：npm run gen:assoc。
//   输出：共享 ../data/assoc.tsv（真源；web/data 为其 symlink，web 直读）。
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import * as ort from "onnxruntime-web/wasm";
import { score, type Reranker } from "../src/reranker.js";

const WEB = process.cwd();
const DATA = join(WEB, "..", "data");   // 共享真源（读 lexicon/syllables/rerank + 写 assoc.tsv）
const RERANK = join(DATA, "rerank");

/** 上词数 / 候选池大小 / 每词联想数 / 最长词长（字）。 */
const CONTEXT_N = 1000;
const POOL_N = 1000;
const SUGGEST_N = 6;
const MAX_WORD_LEN = 4;

const HAN = /^[\u4e00-\u9fff]+$/;

/** 读 lexicon.tsv：词 → 最高词频（同名多码取最大）。 */
function readWords(path: string): Map<string, number> {
  const byWord = new Map<string, number>();
  for (const line of readFileSync(path, "utf8").split("\n")) {
    if (line.length === 0) continue;
    const parts = line.split("\t");
    const word = parts[2];
    const weight = Number(parts[3]);
    if (word === undefined || word.length === 0 || !Number.isFinite(weight)) continue;
    const prev = byWord.get(word);
    if (prev === undefined || weight > prev) byWord.set(word, weight);
  }
  return byWord;
}

async function main(): Promise<void> {
  const lexiconPath = join(DATA, "lexicon.tsv");
  if (!existsSync(lexiconPath)) {
    throw new Error(`缺少 ${lexiconPath}：请先运行 npm run gen`);
  }
  const modelPath = join(RERANK, "lm_step.ort");
  const cfgPath = join(RERANK, "model.json");
  const vocabPath = join(RERANK, "vocab.json");
  // rerank 模型是可选数据（AI 重排/联想共用）；缺失时跳过，不影响词库/音节生成。
  if (!existsSync(modelPath) || !existsSync(cfgPath) || !existsSync(vocabPath)) {
    console.warn(`跳过联想表：缺少 ${RERANK} 下的 lm_step.ort / model.json / vocab.json`);
    return;
  }
  const cfg = JSON.parse(readFileSync(cfgPath, "utf8")) as Reranker["cfg"];
  const vocab = JSON.parse(readFileSync(vocabPath, "utf8")) as { tokens: string[] };
  const charId = new Map<string, number>();
  vocab.tokens.forEach((t, i) => charId.set(t, i));

  // 候选池/上词：纯汉字、1-4 字、LM 词表全覆盖（避免 unk 噪声），按词频降序。
  const byWord = readWords(lexiconPath);
  const words = [...byWord.entries()]
    .filter(([w]) => HAN.test(w) && [...w].length <= MAX_WORD_LEN && [...w].every((c) => charId.has(c)))
    .sort((a, b) => b[1] - a[1])
    .map(([w]) => w);
  if (words.length === 0) throw new Error("词库中没有可用汉字词");

  const contexts = words.slice(0, CONTEXT_N);
  const pool = words.slice(0, POOL_N);
  console.log(`assoc: ${contexts.length} 上词 × ${pool.length} 候选池 → top ${SUGGEST_N}`);

  ort.env.wasm.numThreads = 1;
  const session = await ort.InferenceSession.create(new Uint8Array(readFileSync(modelPath)));
  const reranker: Reranker = { session, cfg, charId };

  const assoc = new Map<string, string[]>();
  const t0 = Date.now();
  for (let i = 0; i < contexts.length; i++) {
    const ctx = contexts[i];
    if (ctx === undefined) continue;
    const bodies = pool.filter((w) => w !== ctx);
    const scores = await score(reranker, ctx, bodies);
    const top = scores
      .map((s, j) => ({ s, w: bodies[j] ?? "" }))
      .filter((x) => x.w.length > 0)
      .sort((a, b) => b.s - a.s)
      .slice(0, SUGGEST_N)
      .map((x) => x.w);
    if (top.length > 0) assoc.set(ctx, top);
    if ((i + 1) % 50 === 0 || i + 1 === contexts.length) {
      console.log(`  ${i + 1}/${contexts.length}  ${((Date.now() - t0) / 1000).toFixed(0)}s`);
    }
  }

  const lines: string[] = [];
  for (const [ctx, next] of assoc) lines.push([ctx, ...next].join("\t"));
  const tsv = lines.join("\n") + "\n";
  writeFileSync(join(DATA, "assoc.tsv"), tsv, "utf8");        // 共享真源（web/data 为其 symlink，无需副本）
  console.log(`assoc: ${assoc.size} 行 → ../data/assoc.tsv（真源）`);
  for (const w of ["你", "我们", "北京", "可以"]) {
    const a = assoc.get(w);
    if (a !== undefined) console.log(`  ${w} → ${a.join(" ")}`);
  }
}

void main().catch((e: unknown) => {
  console.error(e);
  process.exit(1);
});
