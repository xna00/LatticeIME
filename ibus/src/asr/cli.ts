// 命令行验证工具：回放 PCM / 实时录音 → 云端 ASR 识别。
//
//   npm run asr -- replay <file.pcm> [--provider doubao|yuanbao] [--conv ID] [--uid U] [--did D] [--web W]
//   npm run asr -- record <seconds> [--provider doubao|yuanbao]
//
// replay：按实时节奏推帧（20ms/640B），验证协议层；
// record：接麦克风录 N 秒。最后一行打印最终结果 JSON。
// --provider 缺省取配置（~/.config/lattice-voice/config.json 的 provider，默认 doubao）。
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import type { DoubaoCreds, VoiceProvider } from '../config.ts'
import { loadConfig } from '../config.ts'
import type { AsrSession, SessionCallbacks } from './types.ts'
import { DoubaoSession } from './session.ts'
import { YuanbaoSession } from './yuanbao-session.ts'
import { MicCapture, FRAME_BYTES } from './audio.ts'

const TEMPLATE_PATH = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'session_template.json')
const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

interface CliArgs {
  conv?: string
  uid?: string
  did?: string
  web?: string
  provider?: VoiceProvider
  verbose?: boolean
}

/** 取值的选项：解析位置参数时要把它们的值跳过，否则 `--provider yuanbao replay …` 会错位。 */
const VALUE_FLAGS = new Set(['--provider', '--conv', '--uid', '--did', '--web'])

function parseArgs(argv: string[]): { cmd: string; path: string; opts: CliArgs } {
  const rest: string[] = []
  for (let i = 0; i < argv.length; i++) {
    if (VALUE_FLAGS.has(argv[i])) {
      i++
      continue
    }
    if (argv[i].startsWith('-')) continue // -v / --verbose 等开关
    rest.push(argv[i])
  }
  const get = (k: string): string | undefined => {
    const i = argv.indexOf('--' + k)
    return i >= 0 ? argv[i + 1] : undefined
  }
  const p = get('provider')
  const provider: VoiceProvider | undefined = p === 'doubao' || p === 'yuanbao' ? p : undefined
  if (p && !provider) {
    console.error(`未知 provider: ${p}（可选 doubao | yuanbao）`)
    process.exit(2)
  }
  return {
    cmd: rest[0] ?? '',
    path: rest[1] ?? '',
    opts: {
      conv: get('conv'),
      uid: get('uid'),
      did: get('did'),
      web: get('web'),
      provider,
      verbose: argv.includes('-v'),
    },
  }
}

function creds(opts: CliArgs): DoubaoCreds {
  const d = loadConfig().doubao
  return {
    conversation_id: opts.conv ?? d.conversation_id,
    uid: opts.uid ?? d.uid,
    did: opts.did ?? d.did,
    web_id: opts.web ?? d.web_id,
  }
}

function makeSession(
  provider: VoiceProvider,
  c: DoubaoCreds,
  cb: SessionCallbacks,
  verbose: boolean,
): AsrSession {
  if (provider === 'yuanbao') return new YuanbaoSession(cb, verbose)
  const template: Record<string, unknown> = JSON.parse(readFileSync(TEMPLATE_PATH, 'utf8'))
  return new DoubaoSession(c, template, cb, verbose)
}

async function run(provider: VoiceProvider, c: DoubaoCreds, verbose: boolean, producer: (s: AsrSession) => Promise<void>): Promise<AsrSession> {
  console.log(`[provider] ${provider}`)
  const s = makeSession(
    provider,
    c,
    {
      onState: (st, det) => console.log(`[state] ${st} ${det}`),
      onResult: (text, interim) => console.log(`${interim ? 'interim' : 'FINAL'}: ${text}`),
    },
    verbose,
  )
  s.start()
  await producer(s)
  await s.wait()
  return s
}

async function replay(path: string, s: AsrSession): Promise<void> {
  const pcm = readFileSync(path)
  const frames: Buffer[] = []
  for (let i = 0; i < pcm.length; i += FRAME_BYTES) frames.push(pcm.subarray(i, i + FRAME_BYTES))
  console.log(`[file] ${path} frames=${frames.length} (${(pcm.length / 32000).toFixed(2)}s)`)
  const t0 = Date.now()
  for (let k = 0; k < frames.length; k++) {
    // 按绝对时刻投递，保证实时节奏（避免累加 sleep 漂移）
    const target = t0 + k * 20
    const delta = target - Date.now()
    if (delta > 0) await sleep(delta)
    s.feed(Buffer.from(frames[k]))
  }
  s.stop()
}

async function record(seconds: number, s: AsrSession): Promise<void> {
  const mic = new MicCapture({ onFrame: (f) => s.feed(f) })
  if (!mic.start()) {
    s.cancel()
    return
  }
  const t0 = Date.now()
  while (Date.now() - t0 < seconds * 1000) {
    const f = await mic.readFrame()
    if (!f) break
  }
  mic.stop()
  s.stop()
  await sleep(50)
}

async function main(): Promise<void> {
  const { cmd, path, opts } = parseArgs(process.argv.slice(2))
  if (cmd !== 'replay' && cmd !== 'record') {
    console.error('用法: asr <replay <file.pcm> | record <seconds>> [--provider doubao|yuanbao] [--conv ID] [--uid U] [--did D] [--web W]')
    process.exit(2)
  }
  const c = creds(opts)
  const provider = opts.provider ?? loadConfig().provider
  if (cmd === 'replay') {
    const s = await run(provider, c, opts.verbose ?? false, (ss) => replay(path, ss))
    console.log('RESULT', JSON.stringify({ text: s.final, error: s.error }))
  } else {
    const s = await run(provider, c, opts.verbose ?? false, (ss) => record(Number(path) || 5, ss))
    console.log('RESULT', JSON.stringify({ text: s.final, error: s.error }))
  }
}

void main()
