// Qwerty.tsx — 英文 QWERTY 键盘（ascii 模式，按 reference/qwerty.svg）。
//   ⇧ 状态（ShiftMode）是键盘自身 UI 状态，不外泄到 AppRoot（每次挂载回 off）。

import { useState } from "react";
import { BACKSPACE_ICON, MIC_ICON, QWERTY_ROWS, QWERTY_SUP_ROW0, QWERTY_SUP_ROW1, type ShiftMode } from "./const.js";
import { vibrate } from "./helpers.js";

export function Qwerty({ candArea, onKey, onBackspace, onNum, onToggleKb, onEnter, onSymbols }: {
  candArea: React.ReactNode;
  onKey: (ch: string) => void;
  onBackspace: () => void;
  onNum: () => void;
  onToggleKb: () => void;
  onEnter: () => void;
  onSymbols: () => void;
}) {
  const [shiftMode, setShiftMode] = useState<ShiftMode>("off");
  const upper = shiftMode !== "off";
  const letter = (ch: string) => (upper ? ch.toUpperCase() : ch);
  // ⇧ 循环：off → once（打一个键后自动回小写）→ lock（锁定大写）→ off。
  const cycleShift = () => setShiftMode(shiftMode === "off" ? "once" : shiftMode === "once" ? "lock" : "off");
  // 字母/符号键：直上屏；once（单次大写）打一个键后自动回小写。
  const pressKey = (ch: string) => {
    vibrate();
    onKey(ch);
    if (shiftMode === "once") setShiftMode("off");
  };
  // ⇧ 视觉：off 灰 / once 蓝字高亮 / lock 蓝底白字（更强指示）。
  //   qkeyBase 不含背景色：三态各给唯一 bg（Tailwind v4 类按字母序排，多个 bg- 同屏时靠
  //   「基底 bg-key + 覆盖 bg-blue」不可靠——Shift lock 蓝底曾因此失效）。
  //   qkeyRest 为字母键公共样式（不含 flex）；qkeyBase 字母键 flex-1，qkeyWide 行3 ⇧/⌫ 加宽
  //   （flex 158.2:1，≈android weight 1.582:1），使行3 字母与行2 等宽 → z 对齐 s（标准 QWERTY 错位）。
  const qkeyRest = "min-w-0 border-none rounded-key text-candtext cursor-pointer flex items-center justify-center p-0 relative touch-manipulation select-none hover:brightness-[0.99] active:brightness-[0.95]";
  const qkeyBase = "flex-1 " + qkeyRest;
  const qkeyWide = "flex-[158.2_1_0] " + qkeyRest;
  const shiftCls = qkeyWide
    + (shiftMode === "off" ? " bg-gray" : shiftMode === "once" ? " bg-key text-blue font-semibold" : " bg-blue text-white font-semibold");
  const qrowCls = "flex-1 min-h-0 flex gap-x-[var(--gap-x)]";
  // 底行键：背景色唯一（同 NineKeys；⏎ bg-blue 曾因「基底 bg-gray 覆盖」失效）。
  const qbBase = "border-none rounded-key text-candtext cursor-pointer text-[16.5px] flex items-center justify-center p-0 whitespace-nowrap touch-manipulation select-none hover:brightness-[0.99]";
  return (
    <>
      {candArea}
      <div className="key-area">
        <div className="flex-1 min-w-0 flex flex-col gap-y-[var(--gap-y)]">
          <div className={qrowCls}>
            {QWERTY_ROWS[0]!.map((ch, i) => (
              <button key={ch} type="button" className={qkeyBase + " bg-key"} onClick={() => pressKey(letter(ch))}>
                {QWERTY_SUP_ROW0[i] !== undefined ? <span className="absolute top-[5%] left-[14%] text-[9.75px] text-qsup leading-none">{QWERTY_SUP_ROW0[i]}</span> : null}
                <span className="text-[17.25px] leading-none">{letter(ch)}</span>
              </button>
            ))}
          </div>
          <div className={qrowCls + " px-[5.07%]"}>
            {QWERTY_ROWS[1]!.map((ch, i) => (
              <button key={ch} type="button" className={qkeyBase + " bg-key"} onClick={() => pressKey(letter(ch))}>
                {QWERTY_SUP_ROW1[i] !== undefined ? <span className="absolute top-[5%] left-[14%] text-[9.75px] text-qsup leading-none">{QWERTY_SUP_ROW1[i]}</span> : null}
                <span className="text-[17.25px] leading-none">{letter(ch)}</span>
              </button>
            ))}
          </div>
          <div className={qrowCls}>
            <button type="button" className={shiftCls} onClick={cycleShift}>⇧</button>
            {QWERTY_ROWS[2]!.map((ch) => (
              <button key={ch} type="button" className={qkeyBase + " bg-key"} onClick={() => pressKey(letter(ch))}>
                <span className="text-[17.25px] leading-none">{letter(ch)}</span>
              </button>
            ))}
            <button type="button" className={qkeyWide + " bg-gray"} onClick={() => { vibrate(); onBackspace(); }} dangerouslySetInnerHTML={{ __html: BACKSPACE_ICON }} />
          </div>
        </div>
      </div>
      {/* 行4：符 | 123 | , | 空格(麦) | . | 中/英 | ⏎（蓝），按 reference/qwerty.svg。 */}
      <div className="flex gap-x-[var(--gap-x)] shrink-0 h-keyh">
        <button type="button" className={qbBase + " flex-[146_1_0] bg-gray"} onClick={onSymbols}>符</button>
        <button type="button" className={qbBase + " flex-[146_1_0] bg-gray"} onClick={onNum}>123</button>
        <button type="button" className={qbBase + " flex-[93_1_0] bg-key"} onClick={() => pressKey(",")}>,</button>
        <button type="button" className={qbBase + " flex-[265_1_0] bg-key"} onClick={() => pressKey(" ")} dangerouslySetInnerHTML={{ __html: MIC_ICON }} />
        <button type="button" className={qbBase + " flex-[93_1_0] bg-key"} onClick={() => pressKey(".")}>.</button>
        {/* 中/英：激活语言字大/黑、未激活字小/灰。Qwerty=英文态。 */}
        <button type="button" className={qbBase + " flex-[108_1_0] text-[15px] bg-gray"} onClick={onToggleKb}>
          <span className="flex items-end leading-none">
            <span className="text-[5.2px] text-[#666768]">中</span>
            <span className="text-[5.2px] text-[#666768]">/</span>
            <span className="text-[14.7px] text-candtext">英</span>
          </span>
        </button>
        <button type="button" className={qbBase + " flex-[147_1_0] bg-blue text-white font-semibold"} onClick={() => { vibrate(); onEnter(); }}>⏎</button>
      </div>
    </>
  );
}
