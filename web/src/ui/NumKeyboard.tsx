// NumKeyboard.tsx — 数字面板：候选区 + 左列常用符号(可滚动) + 数字网格/功能列(⌫ . @) + 底行(符 返回 0 空格 确认)。

import { BACKSPACE_ICON } from "./const.js";
import { vibrate } from "./helpers.js";

/** 数字面板左列常用符号（加减乘除/百分号/等号/人民币；每个占约 1/4 左列高，可上下滚动）。 */
const NUM_COMMON_SYMBOLS = ["+", "-", "×", "÷", "%", "=", "¥"];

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
  // 左列符号键：高=1/4 符号区高（4 个可见可滚动）；背景透明，符号区域整体为灰块圆角，紧贴无 gap。
  const symKeyBase = "border-none rounded-key cursor-pointer min-w-0 min-h-0 touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.96] text-[16.125px] bg-transparent text-candtext flex items-center justify-center shrink-0 h-[calc((3*var(--key-h)+2*var(--gap-y))/4)]";
  // 底行键：背景色唯一（同 NineKeys；确认键 bg-blue 曾因「基底 bg-gray 覆盖」失效）。
  const bkBase = "border-none rounded-key text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 touch-manipulation select-none hover:brightness-[0.99]";
  return (
    <>
      {candArea}
      <div className="num-grid">
        {/* 符号区：左列 3 行灰块可滚动 */}
        <div className="flex flex-col overflow-y-auto thin-scroll bg-gray rounded-key overflow-hidden" style={{ gridRow: "1 / 4", gridColumn: "1" }}>
          {NUM_COMMON_SYMBOLS.map((s) => (
            <button key={s} type="button" className={symKeyBase} onClick={() => key(s)}>{s}</button>
          ))}
        </div>
        {/* 数字 1-9：列2-4、行1-3 */}
        {Array.from({ length: 9 }, (_, i) => String(i + 1)).map((d, i) => (
          <button key={d} type="button" className={keyBase} style={{ gridRow: Math.floor(i / 3) + 1, gridColumn: (i % 3) + 2 }} onClick={() => key(d)}>{d}</button>
        ))}
        {/* 功能列：⌫ . @（列5、行1-3） */}
        <button type="button" className={funcKeyBase} style={{ gridRow: 1, gridColumn: 5 }} onClick={backspace} dangerouslySetInnerHTML={{ __html: BACKSPACE_ICON }} />
        <button type="button" className={funcKeyBase} style={{ gridRow: 2, gridColumn: 5 }} onClick={() => key(".")}>.</button>
        <button type="button" className={funcKeyBase} style={{ gridRow: 3, gridColumn: 5 }} onClick={() => key("@")}>@</button>
        {/* 底行（行4）：符 返回 0 空格 确认 */}
        <button type="button" className={bkBase + " bg-gray"} style={{ gridRow: 4, gridColumn: 1 }} onClick={onSymbols}>符</button>
        <button type="button" className={bkBase + " bg-gray"} style={{ gridRow: 4, gridColumn: 2 }} onClick={onBack}>返回</button>
        <button type="button" className={bkBase + " bg-key"} style={{ gridRow: 4, gridColumn: 3 }} onClick={() => key("0")}>0</button>
        <button type="button" className={bkBase + " bg-gray"} style={{ gridRow: 4, gridColumn: 4 }} onClick={space}>空格</button>
        <button type="button" className={bkBase + " bg-blue text-white font-semibold hover:brightness-[1.02]"} style={{ gridRow: 4, gridColumn: 5 }} onClick={confirm}>确认</button>
      </div>
    </>
  );
}
