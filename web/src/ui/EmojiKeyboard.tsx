// EmojiKeyboard.tsx — 独立 emoji 面板（左分类 tab 可滚 + 返回 / 右 8 列网格）。
//   数据运行时从 data/emoji.rules.json 生成（Unicode 范围表 + exclude + 常用精选），不做字形过滤
//   （彩色 emoji 靠系统字体，浏览器直接渲染）。「最近」LRU 持久化 + 显示快照（同 SymbolKeyboard）。

import { useEffect, useMemo, useState } from "react";
import {
  buildEmojiCats, loadEmojiRules, loadRecent, saveRecent, lruPush,
  EMOJI_RECENT_KEY, type Rules, type SymItem, type SymbolCat,
} from "./symbolData.js";
import { vibrate } from "./helpers.js";

export function EmojiKeyboard({ onSymbol, onClose }: {
  onSymbol: (ch: string) => void;
  onClose: () => void;
}) {
  const [rules, setRules] = useState<Rules | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [category, setCategory] = useState(0);
  const [recent, setRecent] = useState<string[]>(() => loadRecent(EMOJI_RECENT_KEY));

  useEffect(() => {
    loadEmojiRules().then(setRules).catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, []);
  const baseCats = useMemo(() => (rules ? buildEmojiCats(rules) : []), [rules]);
  // 最近空回退「常用」（baseCats[0] priority 前插）；快照初始取该默认。
  const [recentShown, setRecentShown] = useState<SymItem[]>(() =>
    emojiRecentDefault(loadRecent(EMOJI_RECENT_KEY), baseCats),
  );
  // rules 异步加载后刷新一次快照（初始 baseCats 为空，最近空态需回退常用）。
  useEffect(() => {
    if (rules) setRecentShown(emojiRecentDefault(loadRecent(EMOJI_RECENT_KEY), baseCats));
  }, [rules, baseCats]);
  const cats: SymbolCat[] = useMemo(
    () => [{ label: "最近", cols: 8, items: recentShown }, ...baseCats],
    [recentShown, baseCats],
  );
  const cat = cats[category];

  const tap = (item: SymItem) => {
    vibrate();
    onSymbol(item.text);
    const next = lruPush(recent, item.text);
    if (next !== recent) {
      setRecent(next);
      saveRecent(EMOJI_RECENT_KEY, next);
    }
  };

  const tabBase = "flex-none border-none rounded-key bg-gray text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none";
  return (
    <div className="flex-1 min-w-0 min-h-0 flex gap-x-[var(--gap-x)]">
      <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
        <div className="flex-1 min-h-0 overflow-y-auto thin-scroll flex flex-col gap-y-[var(--gap-y)]">
          {cats.map((c, i) => (
            <button key={i} type="button" style={{ height: "25%" }}
              className={tabBase + (i === category ? " bg-key text-blue font-semibold" : "")}
              onClick={() => {
                vibrate();
                setCategory(i);
                if (i === 0) setRecentShown(emojiRecentDefault(recent, baseCats)); // 切回最近：刷新快照
              }}
              title={c.label}>
              {c.label}
            </button>
          ))}
        </div>
        <button type="button" className="flex-none h-[calc(var(--key-h)*0.95)] border-none rounded-key bg-gray text-candtext cursor-pointer text-[15px] flex items-center justify-center p-0 touch-manipulation select-none" onClick={onClose} title="返回">返回</button>
      </div>
      {/* 右列：8 列 emoji 网格（白底圆角卡片、无细线、整格可点、emoji 22px）。 */}
      <div className="flex-1 min-w-0 min-h-0 overflow-y-auto thin-scroll p-0.5">
        {err ? (
          <div className="h-full flex items-center justify-center text-sub">加载失败：{err}</div>
        ) : !rules ? (
          <div className="h-full flex items-center justify-center text-sub">加载中…</div>
        ) : cat ? (
          <EmojiGrid cat={cat} onTap={tap} />
        ) : null}
      </div>
    </div>
  );
}

/** emoji 网格：8 列白底圆角卡片、无细线、整格可点；空格补齐。 */
function EmojiGrid({ cat, onTap }: { cat: SymbolCat; onTap: (it: SymItem) => void }) {
  const cols = cat.cols || 8;
  const cell = cat.items.map((it) => ({ it, key: it.text }));
  const pad = (cols - (cell.length % cols)) % cols;
  const cells = pad > 0 ? [...cell, ...Array.from({ length: pad }, () => null)] : cell;
  return (
    <div className="rounded-[11px] overflow-hidden bg-white grid"
      style={{ gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))` }}>
      {cells.map((c, i) => (
        <button key={c ? c.key + i : `empty-${i}`} type="button" disabled={!c}
          className="min-h-0 bg-white border-none cursor-pointer flex items-center justify-center p-0 touch-manipulation select-none"
          style={{ fontSize: 22, minHeight: 44 }}
          onClick={c ? () => onTap(c.it) : undefined}>
          {c ? c.it.text : ""}
        </button>
      ))}
    </div>
  );
}

/** 最近空回退「常用」（baseCats[0] 的 items）；映射成 SymItem（cb=0）。 */
function emojiRecentDefault(recent: readonly string[], baseCats: readonly SymbolCat[]): SymItem[] {
  if (recent.length > 0) return recent.map((text) => ({ text, cursorBack: 0 }));
  return (baseCats[0]?.items ?? []).map((it) => ({ ...it, cursorBack: 0 }));
}
