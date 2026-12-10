// 豆包 ASR WebSocket 帧的 protobuf 编解码（纯 Node）。
// 字段号参照 android/app/src/main/java/com/xna/lattice/voice/DoubaoClient.kt 与
// doubao-asr/private/research/doubao-asr-protocol.md：
//   发送：2=app_key 3=namespace 5=event 6=payload 7=data 9=seq_id
//   接收：1=task_id 4=event 5=status_code 6=status_text 7=payload 11=log_id

import { isRecord } from '../util.ts'

export const APPKEY = 'GOqQpfo1fO7slHv8'
export const NS = 'VoiceGenie'

function varint(n: number): Buffer {
  const out: number[] = []
  while (n > 0x7f) {
    out.push((n & 0x7f) | 0x80)
    n >>>= 7
  }
  out.push(n)
  return Buffer.from(out)
}

function rvarint(b: Buffer, i: number): [number, number] {
  let v = 0
  let shift = 0
  for (;;) {
    const x = b[i++]
    v |= (x & 0x7f) << shift
    if ((x & 0x80) === 0) return [v, i]
    shift += 7
  }
}

function pbStr(f: number, s: string | Buffer): Buffer {
  const b = typeof s === 'string' ? Buffer.from(s, 'utf8') : s
  return Buffer.concat([varint(f * 8 + 2), varint(b.length), b])
}

function pbBytes(f: number, b: Buffer): Buffer {
  return Buffer.concat([varint(f * 8 + 2), varint(b.length), b])
}

function pbU64(f: number, n: number): Buffer {
  return Buffer.concat([varint(f * 8), varint(n)])
}

export function encode(
  event: string,
  payload?: string | null,
  data?: Buffer | null,
  seq?: number | null,
): Buffer {
  const parts = [pbStr(2, APPKEY), pbStr(3, NS), pbStr(5, event)]
  if (payload != null) parts.push(pbStr(6, payload))
  if (data != null) parts.push(pbBytes(7, data))
  if (seq != null) parts.push(pbU64(9, seq))
  return Buffer.concat(parts)
}

export interface Resp {
  event: string
  code: number
  text: string
  payload: string | null
  taskId: string | null
  logId: string | null
}

export function decode(buf: Buffer): Resp {
  const fields = new Map<number, Buffer | number>()
  let i = 0
  while (i < buf.length) {
    const [key, i2] = rvarint(buf, i)
    const f = key >> 3
    const wt = key & 7
    i = i2
    if (wt === 0) {
      const [v, i3] = rvarint(buf, i)
      fields.set(f, v)
      i = i3
    } else if (wt === 2) {
      const [n, i3] = rvarint(buf, i)
      fields.set(f, buf.subarray(i3, i3 + n))
      i = i3 + n
    } else if (wt === 1) i += 8
    else if (wt === 5) i += 4
    else break
  }

  const s = (f: number): string | null => {
    const v = fields.get(f)
    return Buffer.isBuffer(v) ? v.toString('utf8') : null
  }
  const u = (f: number): number => {
    const v = fields.get(f)
    return typeof v === 'number' ? v : 0
  }
  return {
    event: s(4) ?? '',
    code: u(5),
    text: s(6) ?? '',
    payload: s(7),
    taskId: s(1),
    logId: s(11),
  }
}

export interface Result {
  text: string
  interim: boolean
}

export function parseResults(payload: string | null): Result[] {
  if (!payload) return []
  let j: unknown
  try {
    j = JSON.parse(payload)
  } catch {
    return []
  }
  if (!isRecord(j)) return []
  const results = j.results
  if (!Array.isArray(results)) return []
  const out: Result[] = []
  for (const it of results) {
    if (!isRecord(it)) continue
    const text = it.text
    const interim = it.is_interim
    if (typeof text === 'string' && text.length > 0) {
      out.push({ text, interim: typeof interim === 'boolean' ? interim : true })
    }
  }
  return out
}
