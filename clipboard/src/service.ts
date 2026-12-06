// 服务组装：HTTP 接收剪贴板（lib/http-server）+ mDNS 广告（sock）+ 写系统剪贴板。
// 收到 POST /clipboard → 日志（内存 store，不落盘）+ 按设置写入系统剪贴板。
import * as sock from 'sock'
import { AddrFamily, SockType, Protocol } from 'quickwin/constants'
import { HttpServer } from 'quickwin/lib/http-server.js'   // 全局 Request/Response 类型随之引入（http-common declare global）
import { GetComputerName } from 'quickwin/lib/windows/kernel32.js'
import { WCHAR } from 'quickwin/lib/ffi/bind.js'
import { U32 } from 'quickwin/lib/ffi/scalar.js'
import { startMdns } from './mdns.ts'
import { pushLog } from './logStore.ts'
import { setClipboardText } from './clipboard.ts'
import { getAutoSync } from './settings.ts'

const PORT = 8977
const MAX_BODY = 1 << 20                 // 1MB 防滥用
const SERVICE_TYPE = '_lattice-clip._tcp.local'

// 服务信息（UI 状态行读）；服务启动一次，值即定
let info = { running: false, addr: '' }
export function getServiceInfo() { return info }

function hostname(): string {
    try {
        const buf = WCHAR.alloc(256)
        const size = U32.encode(256)
        if (GetComputerName(buf.ptr, size.ptr)) return WCHAR.decode(buf)
    } catch { /* 兜底 */ }
    return 'host'
}

/** 本机 LAN IPv4：UDP socket connect 到外部（不发包，仅选路由）后 getsockname 取源地址。 */
function lanIpv4(): string {
    let s: sock.SockHandle | 0 = 0
    try {
        s = sock.socket(AddrFamily.AF_INET, SockType.SOCK_DGRAM, Protocol.IPPROTO_UDP)
        if (!s) return '127.0.0.1'
        if (sock.connect(s, '8.8.8.8', 53) === 0) {
            const n = sock.getsockname(s)
            if (n && n.addr && n.addr !== '0.0.0.0') return n.addr
        }
    } catch { /* 兜底 */ }
    finally { if (s) sock.closesocket(s) }
    return '127.0.0.1'
}

function json(status: number, obj: unknown) {
    return new Response(JSON.stringify(obj), {
        status,
        headers: { 'content-type': 'application/json; charset=utf-8' },
    })
}

async function handler(req: Request): Promise<Response> {
    if (req.method === 'GET' && req.url === '/') {
        return json(200, { ok: true, msg: 'clipboard-sync listening' })
    }
    if (req.method === 'POST' && req.url === '/clipboard') {
        const body = await req.text()
        if (body.length > MAX_BODY) return json(413, { ok: false, msg: 'too large' })
        let data: unknown
        try { data = JSON.parse(body) }
        catch { return json(400, { ok: false, msg: 'bad json' }) }
        const d = data as { type?: unknown; text?: unknown }
        if (!d || d.type !== 'text' || typeof d.text !== 'string') {
            return json(400, { ok: false, msg: 'unsupported type' })
        }
        pushLog({ dir: '收', from: '手机', content: d.text })
        if (getAutoSync()) setClipboardText(d.text)
        return json(200, { ok: true })
    }
    return json(404, { ok: false, msg: 'not found' })
}

/** 启动 HTTP + mDNS。返回服务信息。 */
export function startService() {
    const name = hostname()
    const instance = name + '.' + SERVICE_TYPE
    const host = name + '-lattice-clip.local'
    const lanIp = lanIpv4()

    const mdnsOk = startMdns({ serviceType: SERVICE_TYPE, instance, host, port: PORT, lanIp })

    const server = new HttpServer(handler)
    server.listen(PORT, '0.0.0.0')

    info = { running: true, addr: `${lanIp}:${PORT}` }
    print(`[http] listening on http://0.0.0.0:${PORT}${mdnsOk ? '' : '（mDNS 启动失败）'}`)
    return info
}
