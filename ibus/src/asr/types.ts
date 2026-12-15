// ASR 会话公共接口：引擎/CLI 只依赖 AsrSession，供应商实现各自封装协议。
// 实现（豆包 protobuf / 元宝 JSON）都在握手完成前把音频帧进内存缓冲，
// started 后按 20ms 实时节奏补发（单泵，天然保序），stop() 后冲完缓冲再发结束帧。

export type SessionState = 'idle' | 'connecting' | 'started' | 'finished' | 'error'

export interface SessionCallbacks {
  onState?: (state: SessionState, detail: string) => void
  /** interim：流式中间结果（累计全文）；false：最终整句。 */
  onResult?: (text: string, interim: boolean) => void
}

export interface AsrSession {
  /** 最终整句（服务端多次 final 时以最后一次为准）。 */
  readonly final: string
  /** 失败原因；正常收尾为 null。 */
  readonly error: string | null
  readonly state: SessionState

  /** 建连并握手（异步进行，不阻塞）。 */
  start(): void
  /** 推一帧 PCM（16k/16bit/mono，640B）。握手完成前进缓冲。 */
  feed(chunk: Buffer): void
  /** 请求结束：冲完缓冲后发结束帧。 */
  stop(): void
  /** 中止：不等待结果，直接断连。 */
  cancel(): void
  /** 等待收尾（或超时），返回 final。 */
  wait(timeoutMs?: number): Promise<string>
}
