// SymbolKeyboard.tsx — 独立符号键盘（左多分类按钮可滚 + 返回 / 右列符号网格滚动）。
//   当前分类是键盘自身 UI 状态（每次打开重置为首类「中文」），不外泄到 AppRoot。

import { useState } from "react";
import { SYMBOL_CATEGORIES } from "./const.js";
import { vibrate } from "./helpers.js";

export function SymbolKeyboard({ onSymbol, onClose }: {
  onSymbol: (ch: string) => void;
  onClose: () => void;
}) {
  const [category, setCategory] = useState(0);
  const symbols = SYMBOL_CATEGORIES[category]?.symbols ?? [];
  const tabBase = "flex-1 min-h-[calc(var(--key-h)*0.55)] border-none rounded-key bg-gray text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none";
  return (
    <div className="flex-1 min-w-0 min-h-0 flex gap-x-[var(--gap-x)]">
      <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
        <div className="flex-1 min-h-0 overflow-y-auto thin-scroll flex flex-col gap-y-[var(--gap-y)]">
          {SYMBOL_CATEGORIES.map((cat, i) => (
            <button key={i} type="button" className={tabBase + (i === category ? " bg-key text-blue font-semibold" : "")} onClick={() => setCategory(i % SYMBOL_CATEGORIES.length)} title={cat.label}>
              {cat.label}
            </button>
          ))}
        </div>
        <button type="button" className="flex-none h-[calc(25%-var(--gap-y)/2)] border-none rounded-key bg-blue text-white font-semibold cursor-pointer text-[14.625px] flex items-center justify-center p-0 touch-manipulation select-none" onClick={onClose} title="返回">返回</button>
      </div>
      <div className="flex-1 min-w-0 min-h-0 overflow-y-auto thin-scroll">
        <div className="grid grid-cols-4 gap-x-[var(--gap-x)] gap-y-[var(--gap-y)] p-0.5">
          {symbols.map((ch) => (
            <button key={ch} type="button" className="min-h-0 aspect-[2/1] border-none rounded-key bg-key text-candtext cursor-pointer text-[18.75px] flex items-center justify-center p-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.95]" onClick={() => { vibrate(); onSymbol(ch); }}>{ch}</button>
          ))}
        </div>
      </div>
    </div>
  );
}
