// 服务组装：HTTP 接收剪贴板（lib/http-server）+ mDNS 广告（sock）+ 写系统剪贴板。
// 收到 POST /clipboard → 日志（内存 store，不落盘）+ 按设置写入系统剪贴板。
import * as sock from 'sock'
import 'quickwin/lib/url.js'   // 全局 URL（handler 用 pathname 匹配；http-server 也依赖）
import { AddrFamily, SockType, Protocol } from 'quickwin/constants'
import { HttpServer } from 'quickwin/lib/http-server.js'   // 全局 Request/Response 类型随之引入（http-common declare global）
import { GetComputerName } from 'quickwin/lib/windows/kernel32.js'
import { WCHAR, bind } from 'quickwin/lib/ffi/bind.js'
import { U32 } from 'quickwin/lib/ffi/scalar.js'
import { PtrArrayBuffer } from 'quickwin/lib/ffi/ctype.js'
import { startMdns, type LanNet } from './mdns.ts'
import { pushLog } from './logStore.ts'
import { setClipboardText } from './clipboard.ts'
import { getAutoSync } from './settings.ts'
import { initFileLog, fileLog } from './fileLog.ts'

const PORT = 8977
const MAX_BODY = 1 << 20                 // 1MB 防滥用
const SERVICE_TYPE = '_lattice-clip._tcp.local'

// 枚举本机 IPv4（GetIpAddrTable）：比「UDP connect 8.8.8.8 + getsockname」可靠——
// 后者在无外网路由时拿回环/失败（QuickWin 环境实测），枚举适配器不依赖路由可达。
const GetIpAddrTable = bind('iphlpapi', 'GetIpAddrTable', '<>ptr <>ptr u32 -> u32')

// 服务信息（UI 状态行读）；服务启动一次，值即定
let info = { running: false, addr: '', mdns: false, lanIp: '', lanIps: [] as string[], mdnsDetail: '', logPath: '' }
export function getServiceInfo() { return info }

// mDNS 手动重广播（UI「重新广播」按钮触发；服务未启动时为 null）
let announceFn: (() => void) | null = null
export function reannounce(): boolean {
    if (!announceFn) return false
    announceFn()
    return true
}

function hostname(): string {
    try {
        const buf = WCHAR.alloc(256)
        const size = U32.encode(256)
        if (GetComputerName(buf.ptr, size.ptr)) return WCHAR.decode(buf)
    } catch { /* 兜底 */ }
    return 'host'
}

/** 本机 LAN IPv4 + 掩码：iphlpapi GetIpAddrTable 枚举适配器，去重并排除回环/APIPA/0.*。
 *  多网卡时（如物理 192.x + 虚拟网卡 201.x）返回全部；掩码供 mDNS 按查询来源子网过滤 A 记录。
 *  优先只保留 192.x 网段（用户环境：手机在 192，虚拟网卡 201 是干扰源；无 192 时回退全部，避免失效）。 */
function lanIpv4All(): LanNet[] {
    const out: LanNet[] = []
    try {
        // MIB_IPADDRTABLE：dwNumEntries(4B) + MIB_IPADDRROW[24B]（dwAddr@0 dwIndex@4 dwMask@8 网络序=内存字节序即点分）
        const buf = new PtrArrayBuffer<''>(1024)   // 够 4 + 40 行
        const size = U32.encode(1024)
        if (GetIpAddrTable(buf.ptr, size.ptr as never, 0) !== 0) return [{ ip: '127.0.0.1', mask: '255.0.0.0' }]
        const b = new Uint8Array(buf)   // PtrArrayBuffer 本身是 ArrayBuffer
        const n = b[0] | (b[1] << 8) | (b[2] << 16) | (b[3] << 24)   // dwNumEntries（小端）
        for (let i = 0; i < n && i < 64; i++) {
            const off = 4 + i * 24
            const ip = `${b[off]}.${b[off + 1]}.${b[off + 2]}.${b[off + 3]}`
            const mask = `${b[off + 8]}.${b[off + 9]}.${b[off + 10]}.${b[off + 11]}`
            if (ip.startsWith('127.') || ip.startsWith('169.254.') || ip.startsWith('0.')) continue
            if (!out.some((x) => x.ip === ip)) out.push({ ip, mask })
        }
    } catch { /* 兜底 */ }
    if (!out.length) return [{ ip: '127.0.0.1', mask: '255.0.0.0' }]
    const pref = out.filter((x) => x.ip.startsWith('192.'))
    return pref.length ? pref : out
}

function json(status: number, obj: unknown) {
    return new Response(JSON.stringify(obj), {
        status,
        headers: { 'content-type': 'application/json; charset=utf-8' },
    })
}

async function handler(req: Request): Promise<Response> {
    // http-server 的 req.url 是完整 URL（http://host/path），路由比较须用 pathname
    const path = new URL(req.url).pathname
    if (req.method === 'GET' && path === '/') {
        return json(200, { ok: true, msg: 'clipboard-sync listening', mdns: info.mdns, lanIp: info.lanIp, lanIps: info.lanIps, mdnsDetail: info.mdnsDetail, logPath: info.logPath })
    }
    if (req.method === 'POST' && path === '/clipboard') {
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
        fileLog('[http] 收剪贴板', (d.text.length * 2) + 'B', 'text=' + d.text)   // UTF-16LE：字节=字符×2
        if (getAutoSync()) setClipboardText(d.text)
        return json(200, { ok: true })
    }
    return json(404, { ok: false, msg: 'not found' })
}

/** 启动 HTTP + mDNS。返回服务信息。 */
export function startService() {
    const logPath = initFileLog()
    const name = hostname()
    const instance = name + '.' + SERVICE_TYPE
    const host = name + '-lattice-clip.local'
    const lanNets = lanIpv4All()
    const lanIps = lanNets.map((x) => x.ip)
    const lanIp = lanIps[0]

    fileLog('[app] 启动', `host=${name}`, `lanIps=${lanIps.join(',')}`, `log=${logPath}`)
    const m = startMdns({ serviceType: SERVICE_TYPE, instance, host, port: PORT, lanNets })
    announceFn = m.announce

    const server = new HttpServer(handler)
    server.listen(PORT, '0.0.0.0')

    info = { running: true, addr: lanIps.map((x) => `${x}:${PORT}`).join('  '), mdns: m.ok, lanIp, lanIps, mdnsDetail: m.detail, logPath }
    print(`[http] listening on http://0.0.0.0:${PORT}${m.ok ? '' : '（mDNS 启动失败：' + m.detail + '）'}`)
    return info
}
