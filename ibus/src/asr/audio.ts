// 麦克风采集：spawn parec → 16k/16bit/mono，20ms 帧（640B）回调。
// 在 IBus 引擎里用回调式（frame 一到就 push 给 session）；CLI 用迭代读。
import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process'

export const FRAME_BYTES = 640 // 20ms @16k mono s16le

export interface MicOptions {
  device?: string
  onFrame: (chunk: Buffer) => void
  onEnd?: (ok: boolean, err?: string) => void
}

export class MicCapture {
  private proc: ChildProcessWithoutNullStreams | null = null
  private buf = Buffer.alloc(0)
  private opts: MicOptions

  constructor(opts: MicOptions) {
    this.opts = opts
  }

  start(): boolean {
    const args = ['--rate=16000', '--channels=1', '--format=s16le', '--latency-msec=15']
    if (this.opts.device) args.push('--device', this.opts.device)
    try {
      const proc = spawn('parec', args)
      this.proc = proc
      proc.stdout.on('data', (d: Buffer) => this._onData(d))
      proc.stderr.on('data', () => void 0)
      proc.on('error', (e) => this.opts.onEnd?.(false, `parec 启动失败: ${e.message}`))
      proc.on('close', (code) => this.opts.onEnd?.(code === 0, `parec 退出 code=${code}`))
      return true
    } catch (e) {
      this.opts.onEnd?.(false, e instanceof Error ? e.message : String(e))
      return false
    }
  }

  private _onData(d: Buffer): void {
    this.buf = Buffer.concat([this.buf, d])
    while (this.buf.length >= FRAME_BYTES) {
      const frame = this.buf.subarray(0, FRAME_BYTES)
      this.buf = this.buf.subarray(FRAME_BYTES)
      this.opts.onFrame(Buffer.from(frame))
    }
  }

  /** 阻塞读一帧（CLI 用）：读够 640B 才返回。 */
  async readFrame(): Promise<Buffer | null> {
    const proc = this.proc
    if (!proc) return null
    for (;;) {
      if (this.buf.length >= FRAME_BYTES) {
        const f = this.buf.subarray(0, FRAME_BYTES)
        this.buf = this.buf.subarray(FRAME_BYTES)
        return Buffer.from(f)
      }
      const chunk = await new Promise<Buffer | null>((resolve) => {
        const onData = (d: Buffer) => {
          cleanup()
          resolve(d)
        }
        const onEnd = () => {
          cleanup()
          resolve(null)
        }
        const cleanup = () => {
          proc.stdout.off('data', onData)
          proc.off('close', onEnd)
        }
        proc.stdout.once('data', onData)
        proc.once('close', onEnd)
      })
      if (!chunk) return null
      this.buf = Buffer.concat([this.buf, chunk])
    }
  }

  stop(): void {
    const proc = this.proc
    this.proc = null
    if (!proc) return
    try {
      proc.kill('SIGTERM')
    } catch {
      try {
        proc.kill('SIGKILL')
      } catch {
        /* ignore */
      }
    }
  }

  get error(): string | null {
    return null
  }
}
