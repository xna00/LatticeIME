// 防火墙放行：quickwin 的 lib/netfw 提供只读查询 + UAC 放行，专为本场景
// （本机监听入站端口给局域网访问，Windows 防火墙默认拦截、程序内无提示）补信息链。
// queryFirewall 只读不需管理员；allowApp 走 ShellExecuteW("runas") 弹 UAC（SW_HIDE 窗口）。
import { queryFirewall, allowApp, type FirewallStatus } from 'quickwin/lib/netfw.js'
import { exePath } from './autostart.ts'

export type { FirewallStatus }

// UAC 归属窗口（main.tsx 建窗后注入；0 = 不归属，UAC 系统级居中）
let mainHwnd = 0
export function setMainHwnd(h: number) { mainHwnd = h }

/** 查询本 exe 的防火墙状态（含 profile 开关、是否已放行）。exe 路径取不到时返回 null。 */
export function getFirewallStatus(): FirewallStatus | null {
    const p = exePath()
    if (!p) return null
    try {
        return queryFirewall(p)
    } catch { /* COM 初始化失败等，调用方当"无法查询" */ }
    return null
}

/** 弹 UAC 放行本 exe 入站。返回是否成功拉起提权进程（≠ 规则已生效，需稍后重查确认）。 */
export function allowThroughFirewall(): boolean {
    const p = exePath()
    if (!p) return false
    try {
        return allowApp(p, mainHwnd || undefined)
    } catch { /* 兜底 */ }
    return false
}
