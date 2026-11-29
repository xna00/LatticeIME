// main.ts — 入口：React 挂载 AppRoot（依赖加载由 deps.ts/reranker.ts 模块级 Promise 承载，
//   NineKeys 内 useDeps()/useEffect 派生；AppRoot 不再经 Boot 中转）。
//   原命令式 DOM 渲染（buildGrid/buildCands/…）已由 React 组件树替代（见 AppRoot.tsx）。
import "./input.css";
import { createElement } from "react";
import { createRoot } from "react-dom/client";
import { AppRoot } from "./AppRoot.js";

const root = document.getElementById("app");
if (root === null) throw new Error("missing element #app");
createRoot(root).render(createElement(AppRoot));
