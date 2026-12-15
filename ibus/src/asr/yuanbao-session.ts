// 元宝 ASR 流式会话（Node 内置 WebSocket，与 android YuanbaoClient.kt 同协议，
// 协议实测见 docs/yuanbao_voice_api.md）。
// 协议：asr.start → asr.started → (PCM×N) → asr.end → asr.costs → asr.done。
//   - JSON 文本帧（事件），音频为二进制 PCM 帧（16k/16bit/mono，640B/20ms）；
//   - 结束**必须**发 asr.end，否则服务端回 code 1009 asr_voice_timeout，且无 asr.done；
//   - 无鉴权：无需 cookie/uin/配置；enable_audio_archive=false 不存档（隐私友好）；
//   - asr.result.text 为累计全文（interim），asr.done.result.text 为最终整句。
// 缓冲：与豆包同策略——started 前音频进内存缓冲，started 后单泵按 20ms 节奏补发再转 live，
// 天然保序（不照搬 android 的「锁内原子补发」，单线程事件循环无并发交错）。

import { randomInt, randomUUID } from 'node:crypto'
import type { AsrSession, SessionCallbacks, SessionState } from './types.ts'
import { isRecord, isString, wsSend } from '../util.ts'

const WS_URL0 = 'wss://wss-stream.yuanbao.tencent.com/ws/audio/asr'
const FRAME_INTERVAL_MS = 20
const MAX_PENDING = 750 // ≈15s
const START_TIMEOUT_MS = 15000
const END_TIMEOUT_MS = 30000
/** 伪造 uin：服务端不校验（实测），仅占位 X-Sessionid 首段。 */
const FAKE_UIN = 'de5ed60af11f4892a01994a46fe2b076'
const ID_CHARS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

function randomId(len: number): string {
  let s = ''
  for (let i = 0; i < len; i++) s += ID_CHARS[randomInt(ID_CHARS.length)]
  return s
}

export class YuanbaoSession implements AsrSession {
  final = ''
  error: string | null = null
  state: SessionState = 'idle'

  private cb: SessionCallbacks
  private verbose: boolean

  private queue: Buffer[] = []
  private stopRequested = false
  private ws: WebSocket | null = null

  private readonly voiceId = randomUUID()
  private readonly sessionId = randomId(10)

  private startedResolve!: () => void
  private startedReject!: (e: Error) => void
  private startedPromise: Promise<void>
  private endResolve!: () => void
  private endReject!: (e: Error) => void
  private endPromise: Promise<void>

  constructor(cb: SessionCallbacks = {}, verbose = false) {
    this.cb = cb
    this.verbose = verbose
    this.startedPromise = new Promise<void>((res, rej) => {
      this.startedResolve = res
      this.startedReject = rej
    })
    this.endPromise = new Promise<void>((res, rej) => {
      this.endResolve = res
      this.endReject = rej
    })
    // 「握手完成前就失败」时 _run 已在 started 处抛出、永远不会 await endPromise，
    // 该拒绝会变成 unhandledRejection（Node 默认终止进程 → 引擎离线）。这里挂空 catch 兜住。
    void this.endPromise.catch(() => {})
  }

  // ---------- 对外 ----------

  start(): void {
    void this._run()
  }

  feed(chunk: Buffer): void {
    if (this.state === 'finished' || this.state === 'error') return
    if (this.queue.length >= MAX_PENDING) this.queue.shift()
    this.queue.push(chunk)
  }

  stop(): void {
    this.stopRequested = true
  }

  cancel(): void {
    if (this.state === 'finished' || this.state === 'error') return
    this.stopRequested = true
    this.error = 'cancelled'
    this.state = 'error'
    // 立即结算：started 拒绝让 _run 马上退出（不等握手超时），end 正常 resolve（wait() 返回空串，
    // 不把「用户取消」当异常往上抛）。
    this.startedReject(new Error('cancelled'))
    this.endResolve()
    this._close()
  }

  async wait(timeoutMs = END_TIMEOUT_MS): Promise<string> {
    let t: ReturnType<typeof setTimeout> | undefined
    const timeout = new Promise<void>((resolve) => {
      t = setTimeout(resolve, timeoutMs)
    })
    try {
      await Promise.race([this.endPromise, timeout])
    } finally {
      if (t) clearTimeout(t)
    }
    return this.final
  }

  // ---------- 内部 ----------

  private _log(msg: string): void {
    console.log(`[asr] ${msg} [yuanbao]`)
  }

  private _wsUrl(): string {
    const q = new URLSearchParams({
      voice_id: this.voiceId,
      'X-Instance-ID': '5',
      'X-Source': 'web',
      // 服务端不校验内容，仅需格式 <任意>_<n>_<ts>_<k>。
      'X-Sessionid': `${FAKE_UIN}_60_${Date.now()}_1`,
    })
    return `${WS_URL0}?${q.toString()}`
  }

  private _startJson(): string {
    return JSON.stringify({
      voice_id: this.voiceId,
      model_type: '1001',
      event: 'asr.start',
      session_id: this.sessionId,
      enable_audio_archive: false,
    })
  }

  private _endJson(): string {
    return JSON.stringify({ voice_id: this.voiceId, event: 'asr.end', session_id: this.sessionId })
  }

  private _sendText(text: string): void {
    if (this.verbose) this._log(`send ${text.length > 120 ? text.slice(0, 120) + '…' : text}`)
    this.ws?.send(text)
  }

  private _sendAudio(chunk: Buffer): void {
    const ws = this.ws
    if (ws) wsSend(ws, chunk)
  }

  private _drainQueue(): void {
    while (this.queue.length > 0) {
      const chunk = this.queue.shift()
      if (chunk) this._sendAudio(chunk)
    }
  }

  private _close(): void {
    const ws = this.ws
    this.ws = null
    try {
      ws?.close()
    } catch {
      /* 已断开时忽略 */
    }
  }

  private _fail(msg: string): void {
    if (this.state === 'finished') return
    if (this.state !== 'error') {
      this.state = 'error'
      this.error = msg
      this.cb.onState?.('error', msg)
      console.error(`[asr] error: ${msg}`)
    }
    this.startedReject(new Error(msg))
    this.endReject(new Error(msg))
    this._close()
  }

  private async _run(): Promise<void> {
    this.state = 'connecting'
    try {
      const ws = new WebSocket(this._wsUrl())
      this.ws = ws
      ws.binaryType = 'arraybuffer'
      ws.onopen = () => {
        this._log('open')
        this._sendText(this._startJson())
      }
      ws.onmessage = (e) => {
        // 服务端只回文本事件帧；undici 类型里 data 是 any，按运行时类型收窄。
        const d: unknown = e.data
        if (typeof d === 'string') this._onText(d)
      }
      ws.onerror = () => {
        // done 已到后服务端可能直接断 TCP，此时我们 close() 会触发 error/close——属正常收尾。
        if (this.state !== 'finished') this._fail('ws error')
      }
      ws.onclose = () => {
        if (this.state === 'connecting' || this.state === 'started') this._fail('ws closed')
      }

      await this._withTimeout(this.startedPromise, START_TIMEOUT_MS, '握手超时')
      await this._pump()
      await this._withTimeout(this.endPromise, END_TIMEOUT_MS, '服务端超时未收尾')
    } catch (e) {
      this._fail(e instanceof Error ? e.message : String(e))
    }
  }

  private _onText(text: string): void {
    let o: unknown
    try {
      o = JSON.parse(text)
    } catch {
      this._log(`parse err: ${text.slice(0, 120)}`)
      return
    }
    if (!isRecord(o)) return
    const ev = isString(o.event) ? o.event : ''
    if (this.verbose) this._log(`recv ${ev || `code=${String(o.code)}`}`)
    const result = isRecord(o.result) ? o.result : {}
    const rtext = isString(result.text) ? result.text : ''

    switch (ev) {
      case 'asr.started':
        this.state = 'started'
        this.cb.onState?.('started', '')
        this.startedResolve()
        break
      case 'asr.result':
        // 累计全文，逐次替换。
        if (rtext) this.cb.onResult?.(rtext, true)
        break
      case 'asr.done':
        this.state = 'finished'
        if (rtext) {
          this.final = rtext
          this.cb.onResult?.(rtext, false)
        }
        this.cb.onState?.('finished', `final=${JSON.stringify(this.final)}`)
        // 正常收尾也主动关 WS（否则每会话残留连接）；已由服务端关闭时 close() 无副作用。
        this._close()
        this.endResolve()
        break
      default: {
        // 错误帧：{"code":1009,"message":"asr_voice_timeout"}（无 event 字段）。
        if (typeof o.code === 'number' && o.code !== 0) {
          const msg = isString(o.message) ? o.message : `服务端错误 ${o.code}`
          this._fail(`code ${o.code}: ${msg}`)
        }
      }
    }
  }

  /** 握手后：缓冲帧实时节奏补发 → 实时泵 → stop 收尾发 asr.end。 */
  private async _pump(): Promise<void> {
    const base = Date.now()
    let k = 0
    while (this.queue.length > 0 && this.state === 'started') {
      const target = base + k * FRAME_INTERVAL_MS
      const now = Date.now()
      if (target > now) await sleep(target - now)
      const chunk = this.queue.shift()
      if (chunk) this._sendAudio(chunk)
      k++
    }

    // 实时泵：录音中持续按节奏投递新入队帧，直到 stop。
    while (!this.stopRequested && this.state === 'started') {
      await sleep(FRAME_INTERVAL_MS)
      this._drainQueue()
    }
    if (this.state !== 'started') return

    // 收尾：冲完剩余帧后发一次 asr.end（漏发 → 服务端 1009 超时，无 asr.done）。
    this._drainQueue()
    this._sendText(this._endJson())
  }

  private async _withTimeout<T>(p: Promise<T>, ms: number, msg: string): Promise<T> {
    let t: NodeJS.Timeout | undefined
    const timeout = new Promise<never>((_, rej) => {
      t = setTimeout(() => rej(new Error(msg)), ms)
      t.unref?.()
    })
    return Promise.race([p, timeout]).finally(() => clearTimeout(t))
  }
}
