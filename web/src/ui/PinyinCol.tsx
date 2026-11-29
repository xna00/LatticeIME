// PinyinCol.tsx — 拼音列：缓冲空→常用符号；有完整音节块→该块音节；否则→声母。
import { engineCurrentChunk, engineCurrentInit, engineRest, type Engine } from "../engine.js";
import { initialOf, initialsOf, syllablesOf, type Scheme } from "../scheme.js";
import { COMMON_SYMBOLS } from "./const.js";

export function PinyinCol({ es, scheme, onPick, onPin, onSymbol, className }: {
  es: Engine;
  scheme: Scheme;
  onPick: (syl: string) => void;
  onPin: (init: string) => void;
  onSymbol: (ch: string) => void;
  /** 覆写根卡片类（默认收起态 15% 宽灰卡；展开态由调用方给定）。 */
  className?: string;
}) {
  const rest = engineRest(es);
  const colCls = className ?? "flex-[0_0_15%] bg-gray rounded-key flex flex-col justify-start p-1 min-w-0";
  const scrollCls = "flex-1 min-h-0 overflow-y-auto thin-scroll flex flex-col justify-evenly";
  const btnCls = "flex-[0_0_25%] min-h-0 flex items-center justify-center border-none bg-transparent text-[14.625px] text-candtext py-0.5 cursor-pointer text-center touch-manipulation select-none active:text-candblue";
  // 未输入拼音（缓冲空）→ 左列显示常用符号，点按直接上屏。
  if (rest.length === 0) {
    return (
      <div className={colCls}>
        <div className={scrollCls}>
          {COMMON_SYMBOLS.map((ch) => (
            <button key={ch} type="button" className={btnCls} onClick={() => onSymbol(ch)}>{ch}</button>
          ))}
        </div>
      </div>
    );
  }
  const chunk = engineCurrentChunk(es);
  const init = engineCurrentInit(es);
  if (chunk !== null) {
    return (
      <div className={colCls}>
        <div className={scrollCls}>
          {syllablesOf(scheme, chunk, 8).filter((syl) => init === undefined || initialOf(scheme, syl) === init).map((syl) => (
            <button key={syl} type="button" className={btnCls} onClick={() => onPick(syl)}>{syl}</button>
          ))}
        </div>
      </div>
    );
  }
  return (
    <div className={colCls}>
      <div className={scrollCls}>
        {initialsOf(scheme, rest).map((ini) => (
          <button key={ini} type="button" className={btnCls} onClick={() => onPin(ini)}>{ini === "" ? "零" : ini}</button>
        ))}
      </div>
    </div>
  );
}
