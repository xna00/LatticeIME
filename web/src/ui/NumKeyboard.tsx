// NumKeyboard.tsx — 数字面板：候选区 + 数字网格/功能列(⌫ . @) + 底行(符 返回 0 空格 确认)。

import { BACKSPACE_ICON } from "./const.js";
import { vibrate } from "./helpers.js";

export function NumKeyboard({ candArea, onKey, onBackspace, onSpace, onConfirm, onSymbols, onBack }: {
  candArea: React.ReactNode;
  onKey: (ch: string) => void;
  onBackspace: () => void;
  onSpace: () => void;
  onConfirm: () => void;
  onSymbols: () => void;
  onBack: () => void;
}) {
  // 输入键触觉反馈：数字/符号/空格/确认/退格（功能切换键不振动）。
  const key = (d: string) => { vibrate(); onKey(d); };
  const backspace = () => { vibrate(); onBackspace(); };
  const space = () => { vibrate(); onSpace(); };
  const confirm = () => { vibrate(); onConfirm(); };
  const keyBase = "border-none rounded-key cursor-pointer min-w-0 min-h-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.96] text-[18.75px] bg-key text-text flex items-center justify-center";
  const funcKeyBase = "border-none rounded-key cursor-pointer min-w-0 min-h-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.96] flex-1 h-auto text-[16.125px] bg-gray text-candtext flex items-center justify-center";
  // 底行键：背景色唯一（同 NineKeys；确认键 bg-blue 曾因「基底 bg-gray 覆盖」失效）。
  const bkBase = "border-none rounded-key text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none hover:brightness-[0.99]";
  return (
    <>
      {candArea}
      <div className="key-area">
        <div className="flex-1 min-w-0 grid grid-cols-3 grid-rows-3 gap-x-[var(--gap-x)] gap-y-[var(--gap-y)]">
          {Array.from({ length: 9 }, (_, i) => String(i + 1)).map((d) => (
            <button key={d} type="button" className={keyBase} onClick={() => key(d)}>{d}</button>
          ))}
        </div>
        <div className="flex-[0_0_15%] min-w-0 flex flex-col gap-y-[var(--gap-y)]">
          <button type="button" className={funcKeyBase} onClick={backspace} dangerouslySetInnerHTML={{ __html: BACKSPACE_ICON }} />
          <button type="button" className={funcKeyBase} onClick={() => key(".")}>.</button>
          <button type="button" className={funcKeyBase} onClick={() => key("@")}>@</button>
        </div>
      </div>
      <div className="flex gap-x-[var(--gap-x)] shrink-0 h-keyh">
        <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={onSymbols}>符</button>
        <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={onBack}>返回</button>
        <button type="button" className={bkBase + " flex-[349_1_0] bg-key"} onClick={() => key("0")}>0</button>
        <button type="button" className={bkBase + " flex-[160_1_0] bg-gray"} onClick={space}>空格</button>
        <button type="button" className={bkBase + " flex-[161_1_0] bg-blue text-white font-semibold hover:brightness-[1.02]"} onClick={confirm}>确认</button>
      </div>
    </>
  );
}
