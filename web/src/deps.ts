// deps.ts — 启动依赖（scheme/lexicon/assoc）：模块级稳定 Promise + use() 读取。
//   只在 NineKeys 消费（九键是唯一需要输入方案/词库/联想表的组件；其余键盘纯 editor 上屏）。
//   React 19 use() 渲染期挂起直到数据就绪；Promise 是模块级单例（import 时建一次，
//   StrictMode 双渲染安全）；加载失败由 use() 抛错 → 上层 ErrorBoundary 兜底显示。
import { use } from "react";
import { loadAssoc, type Assoc } from "./assoc.js";
import { loadLexicon, type Lexicon } from "./lexicon.js";
import { loadScheme, type Scheme } from "./scheme.js";

async function fetchJson<T>(url: string): Promise<T> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`load failed: ${res.status}`);
  return res.json();
}

/** 九键运行所需静态依赖（不可变；加载后永不变）。 */
export type ImeDeps = { scheme: Scheme; lexicon: Lexicon; assoc: Assoc };

// 直接 fetch 固定 URL（data/ 是运行时静态文件；缓存靠服务端 ETag，词库变更 revalidate 自动拉新）。
export const depsPromise: Promise<ImeDeps> = (async () => {
  const [scheme, lexicon, assoc] = await Promise.all([
    loadScheme("data/syllables.json"),
    loadLexicon("data/lexicon.tsv"),
    // 联想表可选：未生成/加载失败 → 空表，功能静默关闭（不影响输入）。
    loadAssoc("data/assoc.tsv").catch((e): Assoc => {
      console.warn("[assoc] 联想数据加载失败，已关闭", e);
      return new Map();
    }),
  ]);
  return { scheme, lexicon, assoc };
})();

/** 渲染期挂起直到依赖就绪（React 19 use）。仅在 NineKeys 调用。 */
export function useDeps(): ImeDeps {
  return use(depsPromise);
}
