// SymbolKeyboard.tsx — 独立符号键盘（左多分类按钮可滚 + 返回 / 右列符号网格滚动）。
//   数据运行时从 data/symbols.rules.json 生成（Unicode 范围 + 属性过滤 + 成对 + 颜文字），不再枚举。
//   分类为键盘自身 UI 状态（每次打开重置为「最近」）；「最近」LRU 持久化（localStorage），显示用快照
//   （点击只更新持久化、不即时重排；切回「最近」tab 才刷新快照）——与 android SymbolKeyboard 同机制。

import { useEffect, useMemo, useState } from "react";
import {
  buildSymbolCats, loadSymbolRules, loadRecent, saveRecent, lruPush, recentDefault,
  SYMBOL_RECENT_KEY, type Rules, type SymItem, type SymbolCat,
} from "./symbolData.js";
import { vibrate } from "./helpers.js";

export function SymbolKeyboard({ onSymbol, onClose }: {
  onSymbol: (ch: string) => void;
  onClose: () => void;
}) {
  const [rules, setRules] = useState<Rules | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [category, setCategory] = useState(0);
  const [recent, setRecent] = useState<string[]>(() => loadRecent(SYMBOL_RECENT_KEY));
  const [recentShown, setRecentShown] = useState<SymItem[]>(() => recentDefault(loadRecent(SYMBOL_RECENT_KEY)));

  useEffect(() => {
    loadSymbolRules().then(setRules).catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, []);
  const baseCats = useMemo(() => (rules ? buildSymbolCats(rules) : []), [rules]);
  const cats: SymbolCat[] = useMemo(
    () => [{ label: "最近", cols: 4, items: recentShown }, ...baseCats],
    [recentShown, baseCats],
  );
  const cat = cats[category];

  // 点击上屏 + 记录最近（去重置顶、持久化）。显示由 recentShown 快照决定，界面不乱跳。
  const tap = (item: SymItem) => {
    vibrate();
    onSymbol(item.text);
    const next = lruPush(recent, item.text);
    if (next !== recent) {
      setRecent(next);
      saveRecent(SYMBOL_RECENT_KEY, next);
    }
  };

  const tabBase = "flex-none border-none rounded-key bg-gray text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none";
  return (
    <div className="flex-1 min-w-0 min-h-0 flex gap-x-[var(--gap-x)]">
      <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
        {/* 左列：分类 1/4 视高、超出可滚（对齐百度；android fillParentMaxHeight(0.25f)）。 */}
        <div className="flex-1 min-h-0 overflow-y-auto thin-scroll flex flex-col gap-y-[var(--gap-y)]">
          {cats.map((c, i) => (
            <button key={i} type="button" style={{ height: "25%" }}
              className={tabBase + (i === category ? " bg-key text-blue font-semibold" : "")}
              onClick={() => {
                vibrate();
                setCategory(i);
                if (i === 0) setRecentShown(recentDefault(recent)); // 切回最近：刷新快照
              }}
              title={c.label}>
              {c.label}
            </button>
          ))}
        </div>
        <button type="button" className="flex-none h-[calc(var(--key-h)*0.95)] border-none rounded-key bg-gray text-candtext cursor-pointer text-[15px] flex items-center justify-center p-0 touch-manipulation select-none" onClick={onClose} title="返回">返回</button>
      </div>
      {/* 右列：cols 列白底格 + 1px 细灰分隔线（gap-px 露灰底成线）+ 整格可点 + 圆角卡片；表情 2 列字号小。 */}
      <div className="flex-1 min-w-0 min-h-0 overflow-y-auto thin-scroll p-0.5">
        {err ? (
          <div className="h-full flex items-center justify-center text-sub">加载失败：{err}</div>
        ) : !rules ? (
          <div className="h-full flex items-center justify-center text-sub">加载中…</div>
        ) : cat ? (
          <SymbolGrid cat={cat} onTap={tap} />
        ) : null}
      </div>
    </div>
  );
}

/** 符号网格：圆角卡片 + 1px 灰线（gap-px）+ 整格可点；空格补齐不挂可点。 */
function SymbolGrid({ cat, onTap }: { cat: SymbolCat; onTap: (it: SymItem) => void }) {
  const cols = cat.cols || 4;
  const font = cols === 2 ? 18 : 21;
  const cell = cat.items.map((it) => ({ it, key: it.text }));
  // 补齐到 cols 倍数（末行空格）
  const pad = (cols - (cell.length % cols)) % cols;
  const cells = pad > 0 ? [...cell, ...Array.from({ length: pad }, () => null)] : cell;
  return (
    <div className="rounded-[11px] overflow-hidden bg-[#E4E4E4] grid gap-px"
      style={{ gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))` }}>
      {cells.map((c, i) => (
        <button key={c ? c.key + i : `empty-${i}`} type="button" disabled={!c}
          className="min-h-0 bg-white border-none text-candtext cursor-pointer flex items-center justify-center p-0 touch-manipulation select-none"
          style={{ fontSize: font, minHeight: "calc(var(--key-h) * 0.9)" }}
          onClick={c ? () => onTap(c.it) : undefined}>
          {c ? c.it.text : ""}
        </button>
      ))}
    </div>
  );
}
