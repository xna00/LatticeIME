// CandArea.tsx — 候选区组件组：拼音串 / 候选词行 / 展开面板 / 无匹配 / 工具图标行。
//   与键盘以 ReactNode（candArea/candPanel）组合，键盘内位置固定，避免逐层透传 props。

import { enginePicks, engineRest, type Engine } from "../engine.js";
import type { Scheme } from "../scheme.js";
import { restDisplay } from "./helpers.js";
import { CHEVRON_RIGHT, KB_ICON, CLIP_ICON, SMILE_ICON, CAND_BAR_H } from "./const.js";
import { PinyinCol } from "./PinyinCol.js";

export function PinyinBar({ es, scheme, rerankedOrder }: { es: Engine; scheme: Scheme; rerankedOrder: readonly number[] | null }) {
  const parts: React.ReactNode[] = [];
  let i = 0;
  for (const p of enginePicks(es)) {
    if (i > 0) parts.push("'");
    parts.push(<span key={i++} className="text-candblue font-semibold">{p.hanzi ?? p.syl}</span>);
  }
  const rest = engineRest(es);
  if (rest.length > 0) {
    if (i > 0) parts.push("'");
    parts.push(<span key={i++} className="text-candtext">{restDisplay(es, scheme, rerankedOrder).replace(/ /g, "'")}</span>);
  }
  return <div className="flex items-center gap-0.5 px-1.5 text-[12px] leading-[1.1] text-candtext whitespace-nowrap overflow-hidden min-w-0">{parts}</div>;
}

/** 候选区容器：拼音串 + 候选行（收起）/ 展开面板（候选网格 + 拼音列）/ 无匹配。 */
export function CandArea({ es, rerankedOrder, candExpanded, scheme, onCommit, setCandExpand, onPick, onPin, onSymbol }: {
  es: Engine;
  rerankedOrder: readonly number[] | null;
  candExpanded: boolean;
  scheme: Scheme;
  onCommit: (i: number) => void;
  setCandExpand: (e: boolean) => void;
  onPick: (syl: string) => void;
  onPin: (init: string) => void;
  onSymbol: (ch: string) => void;
}) {
  const cands = es.cands;
  return (
    <>
      <PinyinBar es={es} scheme={scheme} rerankedOrder={rerankedOrder} />
      {cands.length > 0 ? (
        candExpanded ? (
          <div className="flex-1 min-h-0 flex gap-x-[var(--gap-x)] p-1">
            <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
              <PinyinCol className="flex-1 min-h-0 bg-gray rounded-key flex flex-col justify-start p-1 min-w-0" es={es} scheme={scheme} onPick={onPick} onPin={onPin} onSymbol={onSymbol} />
              <button onClick={() => setCandExpand(false)} className="border-none rounded-key bg-gray text-candtext cursor-pointer text-[14.625px] flex items-center justify-center p-1 shrink-0 touch-manipulation select-none">返回</button>
            </div>
            <div className="flex-1 min-w-0 bg-key rounded-key flex flex-wrap content-start gap-2.5 p-1 overflow-y-auto thin-scroll">
              {cands.map((_, i) => {
                const idx = rerankedOrder !== null ? (rerankedOrder[i] ?? i) : i;
                const c = cands[idx];
                if (c === undefined) return null;
                return <button key={c.text} type="button" className="flex-none px-1 py-0.5 text-[16.5px] text-candtext whitespace-nowrap overflow-visible text-center cursor-pointer touch-manipulation select-none rounded hover:bg-gray/60" onClick={() => onCommit(idx)}>{c.text}</button>;
              })}
            </div>
          </div>
        ) : (
          <CandRow es={es} rerankedOrder={rerankedOrder} candExpanded={candExpanded} onCommit={onCommit} onExpand={() => setCandExpand(true)} />
        )
      ) : (
        <div className="flex items-center gap-0.5 flex-1 min-h-0 px-1 min-w-0"><span className="text-[#aaa] text-[14px]">（无匹配）</span></div>
      )}
    </>
  );
}

export function CandRow({ es, rerankedOrder, candExpanded, onCommit, onExpand }: {
  es: Engine;
  rerankedOrder: readonly number[] | null;
  candExpanded: boolean;
  onCommit: (i: number) => void;
  onExpand: () => void;
}) {
  const cands = es.cands;
  if (cands.length === 0) {
    return <div className="flex items-center gap-0.5 flex-1 min-h-0 px-1 min-w-0" />;
  }
  return (
    <div className="flex items-center gap-0.5 flex-1 min-h-0 px-1 min-w-0">
      <div className="cand-scroll">
        {cands.map((_, i) => {
          const idx = rerankedOrder !== null ? (rerankedOrder[i] ?? i) : i;
          const c = cands[idx];
          if (c === undefined) return null;
          return (
            // 文字色唯一：首选 text-candblue、其余 text-candtext（Tailwind v4 类按字母序排，
            //   同屏多个 text- 时后定义的赢，靠「基底 text-candtext + 覆盖 text-candblue」不可靠——首选曾因此失效）。
            // 字号/字重对齐百度：21.4px；首候选 font-normal(400)、其余 font-light(300)（见 docs §3.9）。
            <button key={i} type="button" className={"flex-none px-0.5 text-[21.4px] whitespace-nowrap overflow-visible text-center cursor-pointer touch-manipulation select-none" + (i === 0 ? " text-candblue font-normal" : " text-candtext font-light")} onClick={() => onCommit(idx)}>
              {c.text}
            </button>
          );
        })}
      </div>
      <button type="button" className="border-none bg-transparent flex-[0_0_30px] h-full mr-2 flex items-center justify-center cursor-pointer text-chevron touch-manipulation select-none" aria-expanded={candExpanded} onClick={onExpand} dangerouslySetInnerHTML={{ __html: CHEVRON_RIGHT }} />
    </div>
  );
}

export function ToolButtons({ keyHints, aiRerank, onHints, onAi, onEmoji }: {
  keyHints: boolean;
  aiRerank: boolean;
  onHints: () => void;
  onAi: () => void;
  /** emoji 入口（笑脸）；undefined 不渲染（数字面板不接，对齐 android）。 */
  onEmoji?: () => void;
}) {
  const iconBase = "border-none bg-transparent text-[#5B5F66] cursor-pointer p-0.5 touch-manipulation select-none";
  return (
    <div className="min-w-0 flex items-center justify-between px-2.5" style={{ height: CAND_BAR_H }}>
      <button type="button" className={iconBase} dangerouslySetInnerHTML={{ __html: KB_ICON }} />
      <button type="button" className={iconBase + " text-[11.25px] text-[#9E9EA6] px-1.5 py-0.5" + (keyHints ? " text-blue font-semibold" : "")} aria-pressed={keyHints} onClick={onHints}>声韵</button>
      <button type="button" className={iconBase + " text-[11.25px] text-[#9E9EA6] px-1.5 py-0.5" + (aiRerank ? " text-blue font-semibold" : "")} aria-pressed={aiRerank} onClick={onAi}>AI</button>
      {onEmoji && <button type="button" className={iconBase} aria-label="表情" title="表情" onClick={onEmoji} dangerouslySetInnerHTML={{ __html: SMILE_ICON }} />}
      <button type="button" className={iconBase} dangerouslySetInnerHTML={{ __html: CLIP_ICON }} />
    </div>
  );
}

/** 上屏后联想行：替换空态工具条；点词上屏（链式联想），× 收起回工具条。 */
export function AssocRow({ words, onPick, onClose }: {
  words: readonly string[];
  onPick: (w: string) => void;
  onClose: () => void;
}) {
  return (
    <div className="flex items-center gap-1 px-1 min-w-0 shrink-0" style={{ height: CAND_BAR_H }}>
      <span className="flex-none text-[11.25px] text-[#9E9EA6] px-0.5 select-none">联</span>
      <div className="cand-scroll">
        {words.map((w, i) => (
          <button key={w} type="button" className={"flex-none px-0.5 text-[21.4px] whitespace-nowrap overflow-visible text-center cursor-pointer touch-manipulation select-none rounded hover:bg-gray/60" + (i === 0 ? " text-candblue font-normal" : " text-candtext font-light")} onClick={() => onPick(w)}>{w}</button>
        ))}
      </div>
      <button type="button" className="flex-none border-none bg-transparent text-[#9E9EA6] text-[18px] leading-none px-1.5 cursor-pointer touch-manipulation select-none" aria-label="收起联想" onClick={onClose}>×</button>
    </div>
  );
}
