// 通用类型守卫（避免 as/any 的干净替代）。
// isRecord：unknown → Record<string, unknown> 的安全收窄。

export function isRecord(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

export function isString(v: unknown): v is string {
  return typeof v === 'string'
}

export function isBoolean(v: unknown): v is boolean {
  return typeof v === 'boolean'
}

/**
 * 发一帧二进制。undici 的 send 要 `NonSharedArrayBufferView | ArrayBuffer`，而 Buffer 的底层
 * 类型是 `ArrayBufferLike`（可能 SharedArrayBuffer），两者不兼容。这里拷到一个确定非共享的
 * ArrayBuffer 上，代价是一帧 640B 的一次拷贝，可忽略。
 */
export function wsSend(ws: WebSocket, b: Buffer): void {
  const ab = new ArrayBuffer(b.byteLength)
  new Uint8Array(ab).set(b)
  ws.send(ab)
}
