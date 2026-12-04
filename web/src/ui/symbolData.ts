// symbolData.ts — 符号/emoji 面板数据：运行时从 data/*.rules.json 生成（与 android Symbols.kt 语义一致）。
//   规则真源 data/symbols.rules.json（Unicode 范围 + 属性过滤 + 排除/精选 + 成对 + 颜文字）、
//   data/emoji.rules.json（范围表 + exclude + 常用精选）。web 取数 = fetch（dev 由 vite 服务根 data/，
//   build 后复制到 dist/data/）。web 不做字形过滤：浏览器字体齐全、tofu 极少，与 android hasGlyph
//   的差异可接受（两端字体/Unicode 版本本就不完全一致）。

export type SymItem = { text: string; cursorBack: number };
export type SymbolCat = { label: string; cols: number; items: SymItem[] };

type CatRules = {
  label: string;
  cols?: number;
  ranges?: Array<{ from: string; to: string }>;
  props?: string[];
  exclude?: string[];
  include?: string[];
  pairs?: Array<[string, string]>;
  priority?: string[];
  kaomoji?: string[];
};
type Rules = { categories: CatRules[]; exclude?: string[] };
export type { Rules };

const PROP_RE = new Map<string, RegExp>(
  ["Po", "Pd", "Pc", "Ps", "Pe", "Pi", "Pf", "Sm", "Sk", "Sc", "So"].map(
    (p) => [p, new RegExp(`^\\p{${p}}$`, "u")],
  ),
);

const intOf = (s: string): number => (s.startsWith("0x") ? Number.parseInt(s, 16) : Number.parseInt(s, 10));

/** 构建符号分类（与 android buildSymbolCats 同构：范围 + 属性过滤 + include/exclude + priority 前插 + pairs 成对 + kaomoji）。 */
export function buildSymbolCats(rules: Rules): SymbolCat[] {
  return rules.categories.map((c) => {
    const cols = c.cols ?? 4;
    const ranges = c.ranges?.map((r) => [intOf(r.from), intOf(r.to)] as const) ?? [];
    const props = c.props ?? [];
    const exclude = new Set(c.exclude ?? []);
    const include = c.include ?? [];
    const pairs = c.pairs ?? [];
    const priority = c.priority ?? [];
    const kaomoji = c.kaomoji ?? [];

    const set = new Set<string>();
    for (const [from, to] of ranges) {
      for (let cp = from; cp <= to; cp++) {
        const ch = String.fromCodePoint(cp);
        if (props.length > 0 && !props.some((p) => PROP_RE.get(p)?.test(ch))) continue;
        set.add(ch);
      }
    }
    include.forEach((ch) => set.add(ch));
    exclude.forEach((ch) => set.delete(ch));

    const pairLeft = new Set(pairs.map((p) => p[0]));
    const pairRight = new Set(pairs.map((p) => p[1]));
    const rest = [...set]
      .filter((ch) => !pairLeft.has(ch) && !pairRight.has(ch))
      .sort((a, b) => a.codePointAt(0)! - b.codePointAt(0)!);

    const items: SymItem[] = [];
    const push = (ch: string) => {
      if (!items.some((it) => it.text === ch)) items.push({ text: ch, cursorBack: 0 });
    };
    for (const ch of priority) {
      if (pairRight.has(ch)) continue;
      push(ch);
    }
    rest.forEach(push);
    for (const [l, r] of pairs) {
      const pair: SymItem = { text: l + r, cursorBack: r.length };
      const idx = items.findIndex((it) => it.text === l);
      if (idx >= 0) items[idx] = pair;
      else items.push(pair);
    }
    kaomoji.forEach((ch) => items.push({ text: ch, cursorBack: 0 }));
    return { label: c.label, cols, items };
  });
}

/** 构建 emoji 分类（与 android buildEmojiCats 同构：范围表 + 顶层 exclude + 常用 priority 前插，无字形过滤）。 */
export function buildEmojiCats(rules: Rules): SymbolCat[] {
  const exclude = new Set((rules.exclude ?? []).map(intOf));
  return rules.categories.map((c) => {
    const cols = c.cols ?? 8;
    const ranges = c.ranges?.map((r) => [intOf(r.from), intOf(r.to)] as const) ?? [];
    const priority = c.priority ?? [];
    const items: SymItem[] = [];
    const seen = new Set<string>();
    priority.forEach((ch) => {
      if (!seen.has(ch)) {
        seen.add(ch);
        items.push({ text: ch, cursorBack: 0 });
      }
    });
    for (const [from, to] of ranges) {
      for (let cp = from; cp <= to; cp++) {
        if (exclude.has(cp)) continue;
        const ch = String.fromCodePoint(cp);
        if (!seen.has(ch)) {
          seen.add(ch);
          items.push({ text: ch, cursorBack: 0 });
        }
      }
    }
    return { label: c.label, cols, items };
  });
}

// ---- 规则加载（模块级缓存） ----

let symbolRulesP: Promise<Rules> | null = null;
/** 加载符号规则（一次；失败由调用方渲染错误态）。 */
export function loadSymbolRules(): Promise<Rules> {
  return (symbolRulesP ??= fetch("data/symbols.rules.json").then((r) => {
    if (!r.ok) throw new Error(String(r.status));
    return r.json() as Promise<Rules>;
  }));
}

let emojiRulesP: Promise<Rules> | null = null;
/** 加载 emoji 规则（一次）。 */
export function loadEmojiRules(): Promise<Rules> {
  return (emojiRulesP ??= fetch("data/emoji.rules.json").then((r) => {
    if (!r.ok) throw new Error(String(r.status));
    return r.json() as Promise<Rules>;
  }));
}

// ---- 「最近」localStorage（LRU 上限 24；与 android SharedPreferences 同机制） ----

export const SYMBOL_RECENT_KEY = "lattice.symbolRecent";
export const EMOJI_RECENT_KEY = "lattice.emojiRecent";
const RECENT_MAX = 24;

/** 符号最近默认（空时展示；与 android DEFAULT_RECENT 一致，成对存整对文本）。 */
export const DEFAULT_RECENT: readonly string[] = [
  "，", "。", "、", "？", "！", "：", "；", "…", "—", "～", "《》", "（）",
];

export function loadRecent(key: string): string[] {
  try {
    const v = JSON.parse(localStorage.getItem(key) ?? "[]");
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : [];
  } catch {
    return [];
  }
}

export function saveRecent(key: string, list: readonly string[]) {
  try {
    localStorage.setItem(key, JSON.stringify(list.slice(0, RECENT_MAX)));
  } catch {
    /* 存储满/禁用：忽略 */
  }
}

/** LRU 置顶：点击符号 → [item, ...旧去掉 item].take(RECENT_MAX)。 */
export function lruPush(recent: readonly string[], item: string): string[] {
  return [item, ...recent.filter((x) => x !== item)].slice(0, RECENT_MAX);
}

/** 最近列表 → SymItem（空回退默认常用）。web 编辑器为纯字符串、无光标定位，cursorBack 恒 0（不回中）；
 *  android 侧 recentDefault 会从分类项补回 cursorBack（成对符号回中）——两端此处有意不同。 */
export function recentDefault(recent: readonly string[]): SymItem[] {
  const list = recent.length > 0 ? recent : DEFAULT_RECENT;
  return list.map((text) => ({ text, cursorBack: 0 }));
}
