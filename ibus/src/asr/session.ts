// 豆包 ASR 流式会话（Node 内置 WebSocket）。
// 协议：StartTask→TaskStarted→StartSession→SessionStarted→(TaskRequest×N)→EndASR→ASREnded→FinishSession→SessionFinished
// 关键设计（与 android DoubaoClient.kt 对齐）：
//   - 握手完成（SessionStarted）前的音频帧进内存缓冲（≤MAX_PENDING），握手完成后按实时节奏补发；
//   - 握手未完成就收到 stop() 时只记 endRequested，SessionStarted 后再发 EndASR，
//     否则 EndASR 会排到 StartTask 前被服务端拒绝（StartTaskExpected）；
//   - 服务端对同一段会连发多个 final（修正/加标点/累计全文），以最后一个为准。

import { encode, decode, parseResults } from './proto.ts'
import type { AsrSession, SessionCallbacks, SessionState } from './types.ts'
import type { DoubaoCreds } from '../config.ts'
import { credTag } from '../config.ts'
import { wsSend } from '../util.ts'

const WS_HOST = 'frontier-audio-web-ws.doubao.com'
const WS_PATH0 = '/api/v2/sami/voicegenie'
const FRAME_INTERVAL_MS = 20
const MAX_PENDING = 750 // ≈15s
const START_TIMEOUT_MS = 15000
const END_TIMEOUT_MS = 30000

/** StartSession 载荷里会被本引擎改写/填充的字段（其余原样转发）。 */
interface SessionTemplate {
  _web_id: string
  extra: { did: string; uid: string }
  chat: { uid: string; conversation_id: string }
  asr: { extra: { local_message_id: string } }
}

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

export class DoubaoSession implements AsrSession {
  final = ''
  error: string | null = null
  state: SessionState = 'idle'

  private creds: DoubaoCreds
  private template: Record<string, unknown>
  private cb: SessionCallbacks
  private verbose: boolean

  private queue: Buffer[] = []
  private stopRequested = false
  private sessionStarted = false
  private seq = 0
  private ws: WebSocket | null = null

  private startedResolve!: () => void
  private startedReject!: (e: Error) => void
  private startedPromise: Promise<void>
  private endResolve!: () => void
  private endReject!: (e: Error) => void
  private endPromise: Promise<void>

  constructor(
    creds: DoubaoCreds,
    template: Record<string, unknown>,
    cb: SessionCallbacks = {},
    verbose = false,
  ) {
    this.creds = creds
    this.template = template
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
    this.ws?.close()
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
    console.log(`[asr] ${msg} ${credTag(this.creds)}`)
  }

  private _wsUrl(): string {
    const c = this.creds
    const q = new URLSearchParams({
      api_app_key: 'GOqQpfo1fO7slHv8',
      namespace: 'VoiceGenie',
      version_code: '20800',
      language: 'zh',
      device_platform: 'web',
      doubao_device_platform: 'web',
      pkg_type: 'release_version',
      pc_version: '3.48.1',
      doubao_pc_version: '3.48.1',
      region: 'CN',
      sys_region: 'CN',
      samantha_web: '1',
      'use-olympus-account': '1',
      aid: '497858',
      real_aid: '497858',
      device_id: c.did,
      web_id: c.web_id,
      tea_uuid: c.web_id,
      web_platform: 'browser',
      web_tab_id: crypto.randomUUID(),
    })
    return `wss://${WS_HOST}${WS_PATH0}?${q.toString()}`
  }

  /** 深拷贝模板后填充个人 ID；模板其余字段原样转发。 */
  private _sessionJson(): string {
    const c = this.creds
    const s: SessionTemplate = JSON.parse(JSON.stringify(this.template))
    s._web_id = c.web_id
    s.extra.did = c.did
    s.extra.uid = c.uid
    s.chat.uid = c.uid
    s.chat.conversation_id = c.conversation_id
    s.asr.extra.local_message_id = crypto.randomUUID()
    return JSON.stringify(s)
  }

  private _send(event: string, payload?: string): void {
    if (this.verbose) this._log(`send ${event}`)
    this._raw(encode(event, payload ?? '{}'))
  }

  private _sendAudio(chunk: Buffer): void {
    this.seq++
    this._raw(encode('TaskRequest', '{}', chunk, this.seq))
  }

  private _raw(b: Buffer): void {
    const ws = this.ws
    if (ws) wsSend(ws, b)
  }

  private _drainQueue(): void {
    while (this.queue.length > 0) {
      const chunk = this.queue.shift()
      if (chunk) this._sendAudio(chunk)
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
    this.ws?.close()
  }

  private async _run(): Promise<void> {
    this.state = 'connecting'
    try {
      const ws = new WebSocket(this._wsUrl())
      this.ws = ws
      ws.binaryType = 'arraybuffer'
      ws.onopen = () => {
        this._log('open')
        this._raw(encode('StartTask', '{}'))
      }
      ws.onmessage = (e) => {
        // MessageEvent.data 在 undici 类型里是 any；按运行时类型收窄后再处理。
        const d: unknown = e.data
        if (d instanceof ArrayBuffer) this._onMessage(Buffer.from(d))
      }
      ws.onerror = () => this._fail('ws error')
      ws.onclose = () => {
        if (this.state === 'connecting' || this.state === 'started') this._fail('ws closed')
      }

      // startedPromise 只在 SessionStarted 时 resolve（超时或 _fail 走 reject），
      // 所以这里能走通就必然是 'started'，无需再判 error。
      await this._withTimeout(this.startedPromise, START_TIMEOUT_MS, '握手超时')
      await this._pump()
      await this._withTimeout(this.endPromise, END_TIMEOUT_MS, '服务端超时未收尾')
    } catch (e) {
      this._fail(e instanceof Error ? e.message : String(e))
    }
  }

  private _onMessage(buf: Buffer): void {
    const r = decode(buf)
    if (this.verbose) this._log(`recv ${r.event} code=${r.code} text=${r.text}`)
    switch (r.event) {
      case 'TaskStarted':
        this._send('StartSession', this._sessionJson())
        break
      case 'SessionStarted':
        this.sessionStarted = true
        this.state = 'started'
        this.cb.onState?.('started', '')
        this.startedResolve()
        break
      case 'ASREnded':
        this._send('FinishSession', '{}')
        break
      case 'SessionFinished':
        this.state = 'finished'
        this.cb.onState?.('finished', `final=${JSON.stringify(this.final)}`)
        // 正常收尾也要关 WS：否则每个会话残留一条连接（引擎里即泄漏，CLI 里进程不退出）。
        this.ws?.close()
        this.endResolve()
        break
      case 'SessionFailed':
      case 'TaskFailed':
        this._fail(`${r.event}: ${r.text}`)
        break
      default:
        for (const it of parseResults(r.payload)) {
          if (it.interim) this.cb.onResult?.(it.text, true)
          else {
            this.final = it.text // 多个 final 以最后一个为准
            this.cb.onResult?.(it.text, false)
          }
        }
    }
  }

  /** 握手后：缓冲帧实时节奏补发 → 实时泵 → stop 收尾。 */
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

    // 实时泵：录音中持续把新入队帧按节奏投递，直到 stop。
    while (!this.stopRequested && this.state === 'started') {
      await sleep(FRAME_INTERVAL_MS)
      this._drainQueue()
    }
    if (this.state !== 'started') return

    // 收尾：冲完剩余帧后发一次 EndASR。_pump 每会话只跑一次，天然不会重复；
    // 同时覆盖「握手前已 stop」与「正常 stop」——旧逻辑用 endRequested 判断会漏发。
    this._drainQueue()
    this._send('EndASR', '{}')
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
