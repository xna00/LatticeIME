// const.ts — UI 共享常量：键位标签 / 符号分类 / SVG 图标 / 共享类型。

export const GRID_LABELS: Readonly<Record<string, string>> = {
  "1": "分词", "2": "ABC", "3": "DEF", "4": "GHI", "5": "JKL",
  "6": "MNO", "7": "PQRS", "8": "TUV", "9": "WXYZ",
};
/** 符号键盘分类（左列各分类一个按钮，label 为词；右列网格滚动当前类符号）。 */
export const SYMBOL_CATEGORIES: readonly { label: string; symbols: readonly string[] }[] = [
  {
    label: "中文",
    symbols: ["，", "。", "、", "？", "！", "：", "；", "·", "…", "—", "～", "《", "》", "「", "」", "『", "』", "【", "】", "（", "）"],
  },
  {
    label: "英文",
    symbols: [",", ".", "?", "!", ";", ":", "'", "\"", "(", ")", "[", "]", "{", "}", "<", ">", "/", "\\", "|", "-", "_", "=", "+", "*", "&", "%", "@", "#", "$", "~", "^", "`"],
  },
  {
    label: "数学",
    symbols: ["＋", "－", "×", "÷", "＝", "±", "＜", "＞", "≤", "≥", "％", "‰", "°", "√", "π", "∞", "∫", "∑", "≠", "≈", "≡", "∴", "∵"],
  },
  {
    label: "序号",
    symbols: ["①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩", "⑴", "⑵", "⑶", "⑷", "⑸", "⑹", "⑺", "⑻", "⑼", "⑽", "㈠", "㈡", "㈢", "㈣", "㈤", "㈥", "㈦", "㈧", "㈨", "㈩", "Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ", "Ⅵ", "Ⅶ", "Ⅷ", "Ⅸ", "Ⅹ"],
  },
];
/** 未输入拼音时，9 键拼音区（左列）显示的常用符号，点按直接上屏。 */
export const COMMON_SYMBOLS: readonly string[] = ["，", "。", "、", "？", "！", "："];
/** 候选区顶栏（ToolButtons：声韵/AI/图标排）高度 px；九键收起态容器高度 = 此值。 */
export const CAND_BAR_H = 42;
export const KEY_HINTS_STORE = "lattice.keyHints";

/** 候选展开箭头：右向 ›（对齐百度实拍 9.4×17dp、描边 2.4dp、圆头）。 */
export const CHEVRON_RIGHT = `<svg width="11" height="19" viewBox="0 0 11 19" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M2 2 L9 9.5 L2 17"/></svg>`;
/** 右下回车箭头：百度 db_sym_keyboard_done（bd_enter.png 66×66，描边≈5）的 SVG 复刻。 */
export const ENTER_ICON = `<svg width="22" height="22" viewBox="0 0 66 66" fill="none" stroke="currentColor" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"><path d="M61 16 L61 30 Q61 35 56 35 L20 35 M19 22 L5 35 L19 48"/></svg>`;
export const MIC_ICON = `<svg class="mic" viewBox="-24 -28 48 60" fill="none" stroke="currentColor" stroke-width="4" stroke-linecap="round"><rect x="-12" y="-24" width="24" height="30" rx="12"/><path d="M -19 2 Q -19 19 0 19 Q 19 19 19 2"/><path d="M 0 19 L 0 26 M -11 26 L 11 26"/></svg>`;
export const BACKSPACE_ICON = `<svg class="icon" viewBox="-28 -16 52 32" fill="none" stroke="currentColor" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"><path d="M -24 -11 L 4 -11 L 17 0 L 4 11 L -24 11 Z"/><path d="M -8 -5 L 4 5 M 4 -5 L -8 5"/></svg>`;
export const KB_ICON = `<svg class="icon" viewBox="-42 -28 84 56" fill="none" stroke="currentColor" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"><rect x="-38" y="-24" width="76" height="48" rx="11"/><path d="M -24 -9 h 6 M -11 -9 h 6 M 2 -9 h 6 M 15 -9 h 6 M -24 2 h 6 M -11 2 h 6 M 2 2 h 6 M 15 2 h 6 M -17 13 h 34"/></svg>`;
export const CLIP_ICON = `<svg class="icon" viewBox="-36 -30 72 58" fill="none" stroke="currentColor" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"><rect x="-24" y="-15" width="48" height="40" rx="7"/><rect x="-31" y="-25" width="48" height="40" rx="7"/><path d="M -20 -10 h 26 M -20 0 h 18"/></svg>`;

/** 当前键盘：九键中文 / 英文 QWERTY / 数字面板 / 符号键盘。 */
export type Keyboard = "9keys" | "qwerty" | "num" | "symbols";
export type RerankerState = "loading" | "ready" | "failed";
export type ShiftMode = "off" | "once" | "lock";

// ---- 英文 QWERTY 键盘（ascii 模式，按 reference/qwerty.svg） ----
// 行1 qwertyuiop（字母上标数字 1-0）、行2 asdfghjkl（左缩进，上标 ~@#!%&*()）、
// 行3 ⇧ zxcvbnm ⌫。上标为纯视觉提示（数字走 123 面板、符号走符面板）。
export const QWERTY_ROWS: readonly (readonly string[])[] = [
  ["q", "w", "e", "r", "t", "y", "u", "i", "o", "p"],
  ["a", "s", "d", "f", "g", "h", "j", "k", "l"],
  ["z", "x", "c", "v", "b", "n", "m"],
];
export const QWERTY_SUP_ROW0 = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"];
export const QWERTY_SUP_ROW1 = ["~", "@", "#", "!", "%", "&", "*", "(", ")"];
