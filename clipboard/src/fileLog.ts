// 文件日志：诊断用（quickwin 无 node:fs，用 std.open=libc fopen 追加写 + flush）。
// 路径：%TEMP%\lattice-clip-mdns.log（TEMP 缺失退到当前目录）。多网卡/mDNS 时断时续排查用。
import * as std from 'std'
import * as os from 'os'

let f: std.FILE | null = null
let path = ''

function ts(): string {
    const d = new Date()
    const p = (n: number, w = 2) => String(n).padStart(w, '0')
    return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}`
}

/** 打开日志（追加）。返回实际路径；失败返回 ''。 */
export function initFileLog(): string {
    try {
        const tmp = std.getenv('TEMP') || std.getenv('TMP') || (os.getcwd()[0] ?? '.')
        path = tmp.replace(/[\\/]+$/, '') + '\\lattice-clip-mdns.log'
        f = std.open(path, 'a')
        if (!f) { path = ''; return '' }
        f.puts(`===== ${ts()} 会话开始 =====\n`)
        f.flush()
    } catch { f = null; path = '' }
    return path
}

export function fileLogPath(): string { return path }

/** 写一行带时间戳的日志。日志未初始化/失败时静默丢弃（不阻塞业务）。 */
export function fileLog(...args: unknown[]): void {
    if (!f) return
    try {
        f.puts(ts() + ' ' + args.map((a) => String(a)).join(' ') + '\n')
        f.flush()
    } catch { /* 写失败忽略 */ }
}
