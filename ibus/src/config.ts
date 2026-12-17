// lattice-voice 配置：~/.config/lattice-voice/config.json（0600，含个人 ID，绝不入库）。
// 结构：
//   {
//     "provider": "doubao",     // 语音供应商：doubao（默认）/ yuanbao
//     "hotkey": "Alt_R",        // 触发键（右 Alt；也支持 F1–F12 / ISO_Level3_Shift / Control_R / Menu）
//     "mode": "ptt",            // ptt（按住说话）/ toggle（点按开关）
//     "auto_enter": false,      // 上屏后自动回车
//     "doubao": { conversation_id, uid, did, web_id }
//   }
// 没有配置 → 随机 ID（能识别，但拿不到个人词库）。元宝无需任何配置/鉴权。
// 引擎每次按键都会重读本文件（实测约 4µs，可忽略）→ 改 provider/hotkey/auto_enter 立即生效。
import { randomInt } from 'node:crypto'
import { mkdirSync, readFileSync, writeFileSync, chmodSync, existsSync, renameSync } from 'node:fs'
import { homedir } from 'node:os'
import { dirname, join } from 'node:path'
import { isRecord, isString } from './util.ts'

export const CONFIG_DIR = join(homedir(), '.config', 'lattice-voice')
export const CONFIG_PATH = join(CONFIG_DIR, 'config.json')
const STATE_DIR = join(homedir(), '.local', 'state', 'lattice-voice')
const STATE_PATH = join(STATE_DIR, 'ids.json')

export interface DoubaoCreds {
  conversation_id: string
  uid: string
  did: string
  web_id: string
}

/** 语音供应商：doubao（豆包，默认）/ yuanbao（元宝，无需配置）。 */
export type VoiceProvider = 'doubao' | 'yuanbao'

export interface Config {
  provider: VoiceProvider
  hotkey: string
  mode: 'ptt' | 'toggle'
  auto_enter: boolean
  doubao: DoubaoCreds
}

// 生成 len 位十进制数字字符串（首位 1–9）。ID 是 16–19 位，超出 Number 安全整数范围，
// 必须按字符串生成；不能用 crypto.randomInt 直接产生大整数（其 range 须 < 2^48 且为安全整数）。
const randDigits = (len: number): string => {
  let s = String(randomInt(1, 10))
  for (let i = 1; i < len; i++) s += String(randomInt(0, 10))
  return s
}

function persistRandomIds(): DoubaoCreds {
  const ids: DoubaoCreds = {
    did: randDigits(19),
    web_id: randDigits(19),
    uid: randDigits(16),
    conversation_id: 'local_1072451831971922',
  }
  try {
    mkdirSync(STATE_DIR, { recursive: true })
    const tmp = STATE_PATH + '.tmp'
    writeFileSync(tmp, JSON.stringify(ids))
    chmodSync(tmp, 0o600)
    renameSync(tmp, STATE_PATH)
  } catch {
    /* 持久化失败忽略 */
  }
  return ids
}

function readJson(p: string): Record<string, unknown> | null {
  try {
    if (!existsSync(p)) return null
    const j: unknown = JSON.parse(readFileSync(p, 'utf8'))
    return isRecord(j) ? j : null
  } catch {
    return null
  }
}

export function loadConfig(): Config {
  const cfg: Config = {
    provider: 'doubao',
    hotkey: 'Alt_R',
    mode: 'ptt',
    auto_enter: false,
    doubao: { conversation_id: '', uid: '', did: '', web_id: '' },
  }
  const user = readJson(CONFIG_PATH) ?? {}
  if (user.provider === 'doubao' || user.provider === 'yuanbao') cfg.provider = user.provider
  if (isString(user.hotkey)) cfg.hotkey = user.hotkey
  if (user.mode === 'ptt' || user.mode === 'toggle') cfg.mode = user.mode
  if (typeof user.auto_enter === 'boolean') cfg.auto_enter = user.auto_enter

  const dd = isRecord(user.doubao) ? user.doubao : {}
  cfg.doubao = {
    conversation_id: isString(dd.conversation_id) ? dd.conversation_id : '',
    uid: isString(dd.uid) ? dd.uid : '',
    did: isString(dd.did) ? dd.did : '',
    web_id: isString(dd.web_id) ? dd.web_id : '',
  }

  // 补齐 4 个 ID：配置缺 → 持久化随机 → 新生成
  let ids = cfg.doubao
  if (!ids.did || !ids.uid) {
    const state = readJson(STATE_PATH)
    if (
      state &&
      typeof state.did === 'string' &&
      typeof state.uid === 'string'
    ) {
      ids.did ||= state.did
      ids.web_id ||= typeof state.web_id === 'string' ? state.web_id : state.did
      ids.uid ||= state.uid
    }
    if (!ids.did || !ids.uid) {
      ids = persistRandomIds()
    }
  }
  ids.web_id ||= ids.did
  ids.conversation_id ||= 'local_1072451831971922'
  cfg.doubao = ids
  return cfg
}

export function saveConfig(cfg: Config): void {
  mkdirSync(CONFIG_DIR, { recursive: true })
  const tmp = CONFIG_PATH + '.tmp'
  writeFileSync(tmp, JSON.stringify(cfg, null, 2))
  chmodSync(tmp, 0o600)
  renameSync(tmp, CONFIG_PATH)
}

/** 脱敏标签（日志用，只打后四位）。 */
export function credTag(c: DoubaoCreds): string {
  return `conv=${c.conversation_id} uid=…${c.uid.slice(-4)} did=…${c.did.slice(-4)}`
}
