// reranker.ts — msime pinyin-ime-keystroke-reranker-8M 的浏览器移植。
// 逐键词级候选重排：给定「已上屏上文」+ 候选词列表，用字级语言模型按上文条件化的
// 对数概率挑最顺的那个。模型 = lm_step.ort（有状态 KV-cache 增量图，lm_step）。
// 移植自 metasequoiaime/chinese-ime-lm neural/choice/model.py 的
// lm_step / context_inputs / step_inputs（Apache-2.0，NOTICE 随权重走）。
//
// 函数式：Reranker 是**不可变句柄**（session/cfg/charId），score 为模块级纯函数。
// 「先简单试试」：每次 score 从空缓存重算（不做跨按键增量缓存），慢但正确。
// 用 onnxruntime-web 的 wasm 子路径导出（引用最小的 ort-wasm-simd-threaded.wasm，14.8MB）；
// numThreads=1 单线程跑，避免 SharedArrayBuffer 需 COOP/COEP 跨源隔离（原型免改服务器头）。
import * as ort from "onnxruntime-web/wasm";

/** data/rerank/model.json 的形状（只取用到的字段）。 */
type ModelJson = {
  layers: number;
  heads: number;
  head_dim: number;
  width: number;
  max_positions: number;
  context_chars: number;
  bos: number;
  unk: number;
  self_normalized: boolean;
}

/** lm_step 的一组输入（数据 + 显式列数，N=0 时也能给出正确形状）。 */
type StepInputs = {
  nodes: number[];
  positions: number[];
  visible: number[][];
  visibleCols: number;
  candidates: number[][];
  width: number;
  steps: number[][];
  lengths: number[];
}

/** 不可变重排器句柄（onnx session + 配置 + 字符词表）。 */
export type Reranker = {
  readonly session: ort.InferenceSession;
  readonly cfg: ModelJson;
  readonly charId: ReadonlyMap<string, number>;
}

/** context_inputs：把已上屏上文（BOS 开头）编码成 lm_step 的输入（空缓存）。 */
function contextInputs(context: readonly number[]): StepInputs {
  const n = context.length;
  return {
    nodes: [...context],
    positions: context.map((_, i) => i),
    visible: Array.from({ length: n }, (_, i) => Array.from({ length: n }, (_, j) => (j <= i ? 1 : 0))),
    visibleCols: n,
    candidates: [[context[0] ?? 0]],
    width: 1,
    steps: [[0]],
    lengths: [1],
  };
}

/** step_inputs：给定候选词（字符 id 列表）构造 lm_step 的逐键输入（无已缓存前缀）。 */
function stepInputs(nContext: number, bodies: readonly (readonly number[])[]): StepInputs {
  // cached = []（简单版：不跨按键缓存前缀），故 index 只有新前缀，every = fresh。
  const index = new Map<string, number>();
  const fresh: number[][] = [];
  for (const body of bodies) {
    for (let t = 1; t < body.length; t++) {
      const prefix = body.slice(0, t);
      const key = prefix.join(",");
      if (!index.has(key)) {
        index.set(key, nContext + fresh.length);
        fresh.push(prefix);
      }
    }
  }
  const nodes = fresh.map((p) => p[p.length - 1] ?? 0);
  const positions = fresh.map((p) => nContext + p.length - 1);
  // visible: [N, M+N]（M=0）→ 前 nContext 列恒 True（上下文缓存），后 N 列为前缀关系。
  const visible = fresh.map((p) => [
    ...Array.from({ length: nContext }, () => 1),
    ...fresh.map((q) => (q.length <= p.length && p.slice(0, q.length).join(",") === q.join(",") ? 1 : 0)),
  ]);
  const width = bodies.reduce((m, b) => Math.max(m, b.length), 0);
  const steps = bodies.map((body) =>
    Array.from({ length: width }, (_, t) => {
      if (t >= body.length) return 0;
      return t === 0 ? nContext - 1 : index.get(body.slice(0, t).join(",")) ?? 0;
    }),
  );
  const candidates = bodies.map((body) => [...body, ...Array.from({ length: width - body.length }, () => 0)]);
  const lengths = bodies.map((b) => b.length);
  return { nodes, positions, visible, visibleCols: nContext + fresh.length, candidates, width, steps, lengths };
}

/** 加载模型 + 配置 + 词表。wasmPaths 指向 onnxruntime-web 的 wasm 目录（浏览器/CDN 或本地）。 */
export async function loadReranker(opts: {
  modelUrl: string | Uint8Array;
  cfgUrl: string;
  vocabUrl: string;
  wasmPaths?: string | { wasm?: string; mjs?: string };
  fetch?: typeof fetch;
}): Promise<Reranker> {
  ort.env.wasm.numThreads = 1; // 单线程（原型免跨源隔离；多线程提速留作优化）
  if (opts.wasmPaths !== undefined) ort.env.wasm.wasmPaths = opts.wasmPaths;
  const f = opts.fetch ?? fetch;
  const cfg = (await (await f(opts.cfgUrl)).json()) as ModelJson;
  const vocab = (await (await f(opts.vocabUrl)).json()) as { tokens: string[] };
  const charId = new Map<string, number>();
  vocab.tokens.forEach((t, i) => charId.set(t, i));
  const session = typeof opts.modelUrl === "string"
    ? await ort.InferenceSession.create(opts.modelUrl)
    : await ort.InferenceSession.create(opts.modelUrl);
  return { session, cfg, charId };
}

function ids(r: Reranker, text: string): number[] {
  return [...text].map((c) => r.charId.get(c) ?? r.cfg.unk);
}

/** 空缓存张量（M=0）。 */
function emptyCache(cfg: ModelJson) {
  const { layers, heads, head_dim, width } = cfg;
  return {
    k: new ort.Tensor("float32", new Float32Array(0), [layers, heads, 0, head_dim]),
    v: new ort.Tensor("float32", new Float32Array(0), [layers, heads, 0, head_dim]),
    h: new ort.Tensor("float32", new Float32Array(0), [0, width]),
    z: new ort.Tensor("float32", new Float32Array(0), [0]),
  };
}

async function run(
  session: ort.InferenceSession,
  cache: { k: ort.Tensor; v: ort.Tensor; h: ort.Tensor; z: ort.Tensor },
  inputs: StepInputs,
) {
  const i64 = (a: readonly number[]) => new ort.Tensor("int64", BigInt64Array.from(a, BigInt), [a.length]);
  const i64m = (a: readonly number[][], cols: number) =>
    new ort.Tensor("int64", BigInt64Array.from(a.flat(), BigInt), [a.length, cols]);
  const boolm = (a: readonly number[][], cols: number) =>
    new ort.Tensor("bool", new Uint8Array(a.flat()), [a.length, cols]);
  const feeds = {
    cache_k: cache.k,
    cache_v: cache.v,
    cache_h: cache.h,
    cache_z: cache.z,
    nodes: i64(inputs.nodes),
    positions: i64(inputs.positions),
    visible: boolm(inputs.visible, inputs.visibleCols),
    candidates: i64m(inputs.candidates, inputs.width),
    steps: i64m(inputs.steps, inputs.width),
    lengths: i64(inputs.lengths),
  };
  return session.run(feeds);
}

/** 重排：context = 已上屏上文，bodies = 候选词。返回分数（越高越顺）。 */
export async function score(r: Reranker, context: string, bodies: readonly string[]): Promise<number[]> {
  const ctx = [r.cfg.bos, ...ids(r, context.slice(-r.cfg.context_chars))];
  const bodyIds = bodies.map((b) => ids(r, b));
  // ① 上下文进空缓存（占位候选，分数忽略）。
  const c0 = emptyCache(r.cfg);
  const cIn = contextInputs(ctx);
  const cOut = await run(r.session, c0, cIn);
  // ② 候选逐键打分（从上下文缓存续）。
  const cache = {
    k: cOut["next_k"] as ort.Tensor,
    v: cOut["next_v"] as ort.Tensor,
    h: cOut["next_h"] as ort.Tensor,
    z: cOut["next_z"] as ort.Tensor,
  };
  const sIn = stepInputs(ctx.length, bodyIds);
  const sOut = await run(r.session, cache, sIn);
  return Array.from((sOut["scores"] as ort.Tensor).data as Float32Array);
}

// ---- 模块级加载（非响应式） ----
// 浏览器里 import 时即启动加载（与 depsPromise 并行）；结果写 current 单例，消费方
// （NineKeys.maybeRerank）每次 getReranker() 读当前值：未就绪 null → 不重排，就绪后下一次
// 按键自动生效（无需通知/重渲染）。加载状态经 getRerankerState() 供 NineKeys 派生状态。
//   Node（vitest 无 window）不启动加载——reranker.test.ts 自建实例走本地 fetch。
export type RerankerStatus = "loading" | "ready" | "failed";
let current: Reranker | null = null;
let status: RerankerStatus = "loading";
export function getReranker(): Reranker | null { return current; }
export function getRerankerState(): RerankerStatus { return status; }

/** 加载 promise（resolve 后永不 reject）；NineKeys useEffect 据此刷新 rerankerState。 */
export const rerankerPromise: Promise<void> = typeof window === "undefined"
  ? Promise.resolve()
  : loadReranker({
      modelUrl: "data/rerank/lm_step.ort",
      cfgUrl: "data/rerank/model.json",
      vocabUrl: "data/rerank/vocab.json",
    })
      .then((r) => { current = r; status = "ready"; })
      .catch((e) => { status = "failed"; console.warn("[reranker] 模型加载失败，已降级（原顺序不动）", e); });
