// 开机自启动：写/删/读 HKCU\Software\Microsoft\Windows\CurrentVersion\Run。
// quickwin 的 advapi32 提供 RegCreateKeyEx/RegSetValueEx/RegQueryValueEx/RegCloseKey。
import { HKey, RegAccess, RegType } from 'quickwin/constants'
import { NULL, type Ptr } from 'quickwin/lib/ffi/ctype.js'
import { PtrArrayBuffer } from 'quickwin/lib/ffi/ctype.js'
import * as ffi from 'ffi'
import { RegCreateKeyEx, RegSetValueEx, RegQueryValueEx, RegOpenKeyEx, RegCloseKey, RegDeleteKeyValue } from 'quickwin/lib/windows/advapi32.js'
import { GetModuleFileName } from 'quickwin/lib/windows/kernel32.js'
import { WCHAR } from 'quickwin/lib/ffi/bind.js'
import { U32 } from 'quickwin/lib/ffi/scalar.js'
import { APP_NAME } from './config.ts'

const RUN_KEY = 'Software\\Microsoft\\Windows\\CurrentVersion\\Run'

/** 当前 exe 完整路径（GetModuleFileName），失败返回 null。 */
export function exePath(): string | null {
    try {
        const buf = WCHAR.alloc(1024)   // MAX_PATH 260，留余量
        const n = GetModuleFileName(NULL, buf.ptr, 1024)
        if (n > 0) return WCHAR.decode(buf)
    } catch { /* 兜底 */ }
    return null
}

/** 写自启动项（enabled=true 写入当前 exe 路径；false 删除值）。返回是否成功。 */
export function setAutoStart(enabled: boolean): boolean {
    if (!enabled) {
        // RegDeleteKeyValue 是 Vista+ 可选绑定，老系统为 null（删不掉，返回失败即可）
        if (!RegDeleteKeyValue) return false
        return RegDeleteKeyValue(HKey.CURRENT_USER as never, RUN_KEY, APP_NAME) === 0
    }
    const path = exePath()
    if (!path) return false

    const hkey = new PtrArrayBuffer<''>(8)   // [out] 键句柄槽
    if (RegCreateKeyEx(HKey.CURRENT_USER as never, RUN_KEY, 0, NULL, 0, RegAccess.SET_VALUE, NULL, hkey, NULL) !== 0) return false
    const h = ffi.readPtr(hkey.ptr) as unknown as Ptr<''>
    const value = WCHAR.encode(path)          // UTF-16LE + NUL
    const ok = RegSetValueEx(h, APP_NAME, 0, RegType.SZ, value, value.byteLength) === 0
    RegCloseKey(h)
    return ok
}

/** 读自启动项是否存在。 */
export function getAutoStart(): boolean {
    const hkey = new PtrArrayBuffer<''>(8)
    if (RegOpenKeyEx(HKey.CURRENT_USER as never, RUN_KEY, 0, RegAccess.READ, hkey) !== 0) return false
    const h = ffi.readPtr(hkey.ptr) as unknown as Ptr<''>
    const size = U32.alloc()
    const ret = RegQueryValueEx(h, APP_NAME, NULL, NULL, NULL, size.ptr)   // 第一跳：只查尺寸
    RegCloseKey(h)
    return ret === 0 && U32.decode(size) > 0
}
