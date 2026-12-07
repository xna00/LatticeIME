// 日志单例 store：服务模块 pushLog()，UI 经 subscribe 订阅；内存态，上限 100 条。
// 落盘日志走 ./fileLog.ts（%TEMP%\lattice-clip-mdns.log，诊断用）；这里只管 UI 列表。
export interface LogEntry {
    time: string   // HH:mm:ss
    dir: string    // 方向：收 / 发
    from: string   // 来源地址（如 192.168.11.142:0）
    content: string
}

type Listener = (entries: readonly LogEntry[]) => void

const MAX = 100
let entries: LogEntry[] = []
let listener: Listener | null = null

function now(): string {
    const d = new Date()
    const p = (n: number) => String(n).padStart(2, '0')
    return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

/** 新增一条日志（最新在前）。服务接收/发送剪贴板时调用。 */
export function pushLog(e: Omit<LogEntry, 'time'>) {
    entries = [{ ...e, time: now() }, ...entries].slice(0, MAX)
    listener?.(entries)
}

export function clearLogs() {
    entries = []
    listener?.(entries)
}

/** UI 订阅；返回取消函数。订阅即收到当前快照。 */
export function subscribeLogs(fn: Listener): () => void {
    listener = fn
    fn(entries)
    return () => { if (listener === fn) listener = null }
}
