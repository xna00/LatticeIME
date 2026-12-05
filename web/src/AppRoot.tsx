// AppRoot.tsx — React 全量 UI 根组件：状态 + 事件处理器 + 布局。
//   状态 = 各 useState（editor / keyboard / UI 各字段），子组件只收自己用到的字段。
//   es（EngineState）已下沉到 NineKeys（九键内部闭环：组合/候选/上屏/持久化/AI 重排/状态栏）。
//   keyboard: "9keys" | "qwerty" | "num" | "symbols" | "emoji"（num/symbols/emoji 为覆盖键盘，来源栈供「返回」逐级回源）。
//   其他键盘（Qwerty/Num/Symbol）纯 editor 上屏，不碰 es。
//   子组件按用途拆分到 ui/（顶栏/候选区/各键盘），常量与纯函数在 ui/const.ts、ui/helpers.ts。
import { Component, Suspense, useCallback, useRef, useState, type ReactNode } from "react";
import { clearUser, clearUserLexicon } from "./user.js";
import { KEY_HINTS_STORE, type Keyboard } from "./ui/const.js";
import { EMAIL_SUFFIXES } from "./emailAssoc.js";
import { copyStatus } from "./ui/helpers.js";
import { SuggestionRow, ToolButtons } from "./ui/CandArea.js";
import { NineKeys } from "./ui/NineKeys.js";
import { NumKeyboard } from "./ui/NumKeyboard.js";
import { Qwerty } from "./ui/Qwerty.js";
import { SymbolKeyboard } from "./ui/SymbolKeyboard.js";
import { EmojiKeyboard } from "./ui/EmojiKeyboard.js";
import { Toolbar } from "./ui/Toolbar.js";

// depsPromise reject 时 use() 抛错 → 键盘区显示加载失败（替代 Boot 的 setErr 门控）。
class DepsBoundary extends Component<{ children: ReactNode }, { err: string | null }> {
  override state = { err: null };
  static getDerivedStateFromError(e: unknown) {
    return { err: e instanceof Error ? e.message : String(e) };
  }
  override render() {
    if (this.state.err !== null) {
      return <div className="h-full min-h-[120px] flex items-center justify-center text-sub">加载失败：{this.state.err}</div>;
    }
    return this.props.children;
  }
}

// ---- 主组件 ----
export function AppRoot() {

  // ---- 状态（es 已下沉 NineKeys） ----
  const [editor, setEditor] = useState("");
  /** 当前键盘；覆盖键盘（num/symbols/emoji）来源栈，供「返回/关闭」逐级回源。 */
  const [keyboard, setKeyboard] = useState<Keyboard>("9keys");
  const keyboardStack = useRef<Keyboard[]>([]);
  const [keyHints, setKeyHints] = useState(() => localStorage.getItem(KEY_HINTS_STORE) === "1");
  const [aiRerank, setAiRerank] = useState(() => localStorage.getItem("lattice.aiRerank") === "1");
  // 邮箱域名候选：上屏 `@` 后显示（其它字符/退格/切面板清空）；与九键中文联想互不影响。
  const [emailSugg, setEmailSugg] = useState<readonly string[]>([]);
  // 状态栏文本（NineKeys 上报，仅复制按钮读取 → ref 避免重渲染）。
  const statusRef = useRef("");

  // ---- 事件处理器（editor 层，各键盘共用） ----
  const commitText = (text: string) => {
    setEditor((prev) => prev + text);
    // 上屏 `@` → 显示邮箱域名候选；其它上屏（含点选域名本身）→ 清空。
    setEmailSugg(text.endsWith("@") ? EMAIL_SUFFIXES : []);
  };
  const backspaceChar = () => {
    setEditor((prev) => prev.slice(0, -1));
    setEmailSugg([]);
  };
  const onStatusChange = useCallback((s: string) => { statusRef.current = s; }, []);

  // ---- 键盘切换 ----
  /** 进入覆盖键盘（num/symbols/emoji）：压栈来源，供「返回/关闭」逐级回源（emoji 从 num 进不入栈，返回回 num 的来源）。 */
  const openOverlay = (kb: "num" | "symbols" | "emoji") => {
    if (!(kb === "emoji" && keyboard === "num")) keyboardStack.current.push(keyboard);
    setKeyboard(kb);
    setEmailSugg([]);
  };
  /** 覆盖键盘「返回/关闭」：弹栈回源（栈空兜底回九键）。 */
  const closeOverlay = () => {
    setKeyboard(keyboardStack.current.pop() ?? "9keys");
    setEmailSugg([]);
  };
  /** 中/英切换：九键 ↔ QWERTY（es 随 NineKeys 卸载复位）。 */
  const toggleKeyboard = () => {
    setKeyboard(keyboard === "qwerty" ? "9keys" : "qwerty");
    setEmailSugg([]);
  };

  // 九键/QWERTY 工具条含 emoji 入口；数字面板不接（对齐 android，用户要求）。
  const toolButtons = <ToolButtons keyHints={keyHints} aiRerank={aiRerank}
    onHints={() => { setKeyHints(!keyHints); localStorage.setItem(KEY_HINTS_STORE, keyHints ? "0" : "1"); }}
    onAi={() => { setAiRerank(!aiRerank); localStorage.setItem("lattice.aiRerank", aiRerank ? "0" : "1"); }}
    onEmoji={() => openOverlay("emoji")}
  />
  const toolButtonsPlain = <ToolButtons keyHints={keyHints} aiRerank={aiRerank}
    onHints={() => { setKeyHints(!keyHints); localStorage.setItem(KEY_HINTS_STORE, keyHints ? "0" : "1"); }}
    onAi={() => { setAiRerank(!aiRerank); localStorage.setItem("lattice.aiRerank", aiRerank ? "0" : "1"); }}
  />
  // 上屏 `@` 后：顶栏显示邮箱域名候选（复用统一候选行）；否则用原工具条。
  const withEmailAssoc = (fallback: ReactNode): ReactNode =>
    emailSugg.length > 0
      ? <SuggestionRow words={emailSugg} onPick={(w) => commitText(w)} onClose={() => setEmailSugg([])} />
      : fallback;
  return (
    <div className="w-full max-w-[375px] mx-auto h-full flex flex-col gap-2">
      <Toolbar
        onReset={() => {
          clearUser();
          clearUserLexicon();
          for (const k of ["lattice.aiRerank", KEY_HINTS_STORE]) { try { localStorage.removeItem(k); } catch { /* ignore */ } }
          location.reload();
        }}
        onCopy={() => copyStatus(statusRef.current)}
      />
      {/* 状态栏渲染由 NineKeys portal 提供（只在九键显示）。 */}
      <div id="status-slot" />
      <div className="flex-1 min-h-[40px] p-3 bg-white border border-[#ddd] rounded-[10px] text-[22px] leading-[1.4] outline-none whitespace-pre-wrap break-all overflow-y-auto select-text">{editor}</div>
      <div className="kb-shell">
        {keyboard === "symbols" ? (
          <SymbolKeyboard onSymbol={commitText} onClose={closeOverlay} />
        ) : keyboard === "emoji" ? (
          <EmojiKeyboard onSymbol={commitText} onClose={closeOverlay} />
        ) : keyboard === "qwerty" ? (
          <Qwerty
            candArea={withEmailAssoc(toolButtons)}
            onKey={(ch) => commitText(ch)} onBackspace={backspaceChar}
            onNum={() => openOverlay("num")} onToggleKb={toggleKeyboard} onEnter={() => commitText("\n")} onSymbols={() => openOverlay("symbols")}
          />
        ) : keyboard === "num" ? (
          <NumKeyboard
            candArea={withEmailAssoc(toolButtonsPlain)} onKey={commitText} onBackspace={backspaceChar} onSpace={() => commitText(" ")}
            onConfirm={() => commitText("\n")} onSymbols={() => openOverlay("symbols")}
            onBack={closeOverlay}
          />
        ) : (
          <DepsBoundary>
            <Suspense fallback={<div className="h-full min-h-[120px] flex items-center justify-center text-sub">加载中…</div>}>
              <NineKeys
                toolButtons={toolButtons}
                editor={editor} keyHints={keyHints}
                aiRerank={aiRerank}
                onCommitText={commitText} onBackspaceChar={backspaceChar}
                onNum={() => openOverlay("num")} onToggleKb={toggleKeyboard} onSymbols={() => openOverlay("symbols")}
                onStatusChange={onStatusChange}
              />
            </Suspense>
          </DepsBoundary>
        )}
      </div>
    </div>
  );
}
