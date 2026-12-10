// 探针：Node 内置 WebSocket 直连豆包 WS，只发 StartTask，看能否收到 TaskStarted。
// 验证：不携带任何自定义头（包括 Origin）时，服务端是否接受。
import { encode, decode } from '../src/asr/proto.ts'
import { wsSend } from '../src/util.ts'

const base = 'wss://frontier-audio-web-ws.doubao.com/api/v2/sami/voicegenie'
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
  device_id: '7635858316493260329',
  web_id: '7635858331186054671',
  tea_uuid: '7635858331186054671',
  web_platform: 'browser',
  web_tab_id: crypto.randomUUID(),
})
const url = base + '?' + q.toString()

const ws = new WebSocket(url)
ws.binaryType = 'arraybuffer'

const timer = setTimeout(() => {
  console.log('TIMEOUT: no TaskStarted in 15s')
  process.exit(4)
}, 15000)

ws.onopen = () => {
  console.log('OPEN')
  wsSend(ws, encode('StartTask', '{}'))
}
ws.onmessage = (e) => {
  // MessageEvent.data 在 undici 类型里是 any；按运行时类型收窄后再处理。
  const d: unknown = e.data
  if (!(d instanceof ArrayBuffer)) return
  const r = decode(Buffer.from(d))
  console.log('RECV', r.event, 'code=', r.code, 'text=', r.text)
  if (r.event === 'TaskStarted') {
    clearTimeout(timer)
    console.log('OK: 内置 WebSocket 可连豆包（无自定义头）')
    ws.close()
    process.exit(0)
  }
  if (r.event === 'TaskFailed' || r.event === 'SessionFailed') process.exit(1)
}
ws.onerror = (e) => {
  console.log('ERROR', e.type, e)
  process.exit(2)
}
ws.onclose = (e) => {
  console.log('CLOSE', e.code, e.reason)
  process.exit(3)
}
