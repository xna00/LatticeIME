// 写系统剪贴板（CF_UNICODETEXT）。quickwin 无高级剪贴板封装，这里用其提供的
// user32（Open/Empty/SetClipboardData）+ kernel32（GlobalAlloc/Lock/Unlock/Free/MoveMemory）
// 拼标准 Win32 流程；UTF-16LE 编码手写（不依赖 DOM TextEncoder，tsconfig 无 DOM）。
import { NULL } from 'quickwin/lib/ffi/ctype.js'
import { WCHAR } from 'quickwin/lib/ffi/bind.js'   // 内建 UTF-16 codec：encode 即 UTF-16LE + NUL
import { OpenClipboard, CloseClipboard, EmptyClipboard, SetClipboardData } from 'quickwin/lib/windows/user32.js'
import { GlobalAlloc, GlobalLock, GlobalUnlock, GlobalFree, RtlMoveMemory } from 'quickwin/lib/windows/kernel32.js'

const CF_UNICODETEXT = 13
const GMEM_MOVEABLE = 0x2

/** 写文本到系统剪贴板。成功返回 true；失败（剪贴板被占用等）返回 false。 */
export function setClipboardText(text: string): boolean {
    const utf16 = WCHAR.encode(text)   // PtrArrayBuffer<'WCHAR'>：UTF-16LE 字节含结尾 NUL

    const h = GlobalAlloc(GMEM_MOVEABLE, utf16.byteLength as never)   // dwBytes 是字节数（SIZE_T）
    if (!h) return false

    const p = GlobalLock(h)
    if (!p) { GlobalFree(h); return false }

    RtlMoveMemory(p, utf16, utf16.byteLength)
    GlobalUnlock(h)

    if (!OpenClipboard(NULL)) { GlobalFree(h); return false }
    EmptyClipboard()
    const ok = !!SetClipboardData(CF_UNICODETEXT, h)   // 成功后所有权归系统
    CloseClipboard()
    if (!ok) GlobalFree(h)
    return ok
}
