// 全局设置 store：UI 与服务共用同一份（服务读 getAutoSync 决定收到请求时是否写剪贴板）
type Listener = (v: boolean) => void

let autoSync = true   // 收到请求后自动写入系统剪贴板（默认开）
let listener: Listener | null = null

export function getAutoSync(): boolean { return autoSync }

export function setAutoSync(v: boolean) {
    autoSync = v
    listener?.(v)
}

/** UI 订阅；订阅即收到当前值。返回取消函数。 */
export function subscribeAutoSync(fn: Listener): () => void {
    listener = fn
    fn(autoSync)
    return () => { if (listener === fn) listener = null }
}
