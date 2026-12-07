// mDNS 广告（RFC 6762 子集）：监听 224.0.0.251:5353，响应 _lattice-clip._tcp.local 查询，
// 启动 + 每 60s 周期 announce。quickwin 3.7 给 sock 加了 setsockopt/sendto/recvfrom，这里全用它。
// DNS 包编解码走 ./dns.ts（quickwin 无 DNS 封装）。
// 注：setsockopt 是 winsock 原形薄封装（透传 optname），故选项用 winsock 标准值；
// SocketOpt.REUSEADDR=4 即 winsock 的 SO_REUSEADDR（0x0004；Linux 才是 0x0204，Windows 不可用）。
import * as sock from 'sock'
import { AddrFamily, SockType, Protocol, FdEvent, SocketLevel, SocketOpt } from 'quickwin/constants'
import { PtrArrayBuffer } from 'quickwin/lib/ffi/ctype.js'
import { U32 } from 'quickwin/lib/ffi/scalar.js'
import { encodeName, decodeName, buildResponse, type Rec, type Q } from './dns.ts'
import { fileLog } from './fileLog.ts'

/** 本机一个 LAN 网卡：IPv4 + 掩码（掩码供按查询来源子网过滤 A 记录）。 */
export interface LanNet { ip: string; mask: string }

// winsock 原值（winsock2.h）：SO_REUSEADDR=0x0004, IP_MULTICAST_TTL=10, IP_MULTICAST_LOOP=11,
// IP_MULTICAST_IF=9, IP_ADD_MEMBERSHIP=12
const SO_REUSEADDR = SocketOpt.REUSEADDR
const IP_MULTICAST_IF = 9
const IP_MULTICAST_TTL = 10
const IP_MULTICAST_LOOP = 11
const IP_ADD_MEMBERSHIP = 12

const MDNS_PORT = 5353
const MDNS_GROUP = '224.0.0.251'
const TTL = 120

export interface MdnsOpts {
    serviceType: string   // _lattice-clip._tcp.local
    instance: string      // <host>._lattice-clip._tcp.local
    host: string          // <host>-lattice-clip.local
    port: number          // 8977（SRV 端口）
    lanNets: LanNet[]     // 本机所有 LAN IPv4+掩码（每接口加组；响应按查询来源子网过滤 A 记录）
}

/** 设置一个 int 选项（SO_REUSEADDR / IP_MULTICAST_TTL / …）。 */
function setIntOpt(s: sock.SockHandle, level: number, opt: number, val: number): void {
    const v = U32.encode(val)
    sock.setsockopt(s, level, opt, v.ptr as unknown as number, 4)
}

/** 拼 struct ip_mreq（组地址 4B + 接口地址 4B，网络字节序）。 */
function ipMreq(group: string, iface: string): PtrArrayBuffer<''> {
    const pab = new PtrArrayBuffer<''>(8)
    const b = new Uint8Array(pab)
    const put = (off: number, ip: string) => {
        const p = ip.split('.').map(Number)
        for (let i = 0; i < 4; i++) b[off + i] = p[i]
    }
    put(0, group)
    put(4, iface)
    return pab
}

/** 指定组播发送接口（IP_MULTICAST_IF=9，in_addr 4B 网络序）。返回是否成功。 */
function setMulticastIf(s: sock.SockHandle, iface: string): boolean {
    const pab = new PtrArrayBuffer<''>(4)
    const b = new Uint8Array(pab)
    const p = iface.split('.').map(Number)
    for (let i = 0; i < 4; i++) b[i] = p[i]
    return sock.setsockopt(s, SocketLevel.IPPROTO_IP, IP_MULTICAST_IF, pab.ptr as unknown as number, 4) === 0
}

/** "a.b.c.d" → 32 位无符号整数（网络字节序，与掩码按位与用）。 */
function ipv4(s: string): number {
    const p = s.split('.').map(Number)
    return ((p[0] << 24) | (p[1] << 16) | (p[2] << 8) | p[3]) >>> 0
}

/** addr 是否与某本机 IP 同子网（RFC 6762 §5.4：响应 A 记录只含查询来源接口上有效的地址）。 */
function sameSubnet(addr: string, net: LanNet): boolean {
    const m = ipv4(net.mask)
    if (m === 0) return true   // 掩码异常（全 0）时不筛（回退全部）
    return (ipv4(addr) & m) === (ipv4(net.ip) & m)
}

/** 启动 mDNS 广告。返回 { ok, detail, announce }（组播加组失败只告警不致命，仍算 ok；announce 供手动重广播）。 */
export function startMdns(opts: MdnsOpts): { ok: boolean; detail: string; announce: () => void } {
    const { serviceType, instance, host, port, lanNets } = opts
    const lanIps = lanNets.map((x) => x.ip)

    const noop = () => {}
    const s = sock.socket(AddrFamily.AF_INET, SockType.SOCK_DGRAM, Protocol.IPPROTO_UDP)
    // js_socket 返回槽位索引（从 0 起），成功可为 0；仅 -1 为失败，故用 s < 0 判空。
    if (s < 0) return { ok: false, detail: 'socket 失败', announce: noop }
    const reuse = sock.setsockopt(s, SocketLevel.SOL_SOCKET, SO_REUSEADDR, U32.encode(1).ptr as unknown as number, 4)
    // 收组播靠 IP_ADD_MEMBERSHIP(224.0.0.251, ifaceIp) 加组，而非 bind 组播地址：
    // Windows 禁止把 UDP socket 直接 bind 到组播地址 224.0.0.251（报 WSAEADDRNOTAVAIL「指定该地址无效」），
    // 须 bind INADDR_ANY。配合 SO_REUSEADDR 与 svchost 内置 mDNS（占 0.0.0.0:5353）共存（.NET 实测可共享）。
    const bindRc = sock.bind(s, '0.0.0.0', MDNS_PORT)
    if (bindRc !== 0) {
        sock.closesocket(s)
        return { ok: false, detail: `bind 0.0.0.0:${MDNS_PORT} 失败 rc=${bindRc} reuse=${reuse} err=${sock.last_error()}`, announce: noop }
    }

    // 多网卡：每个 LAN IPv4 各加一次组播成员（RFC 6762 要求在每接口收组播）。
    // 若只加一个接口（如虚拟网卡 10.x），手机所在子网（192.x）的组播查询收不到 → 发现时断时续。
    const joined: string[] = []
    for (const ip of lanIps) {
        const rc = sock.setsockopt(s, SocketLevel.IPPROTO_IP, IP_ADD_MEMBERSHIP, ipMreq(MDNS_GROUP, ip).ptr as unknown as number, 8)
        joined.push(`${ip}:${rc === 0 ? 'ok' : 'fail'}`)
        fileLog('[mdns] 加组', ip, rc === 0 ? 'ok' : `fail err=${sock.last_error()}`)
        if (rc !== 0) print(`[mdns] IP_ADD_MEMBERSHIP ${ip} failed`)
    }
    setIntOpt(s, SocketLevel.IPPROTO_IP, IP_MULTICAST_TTL, 255)
    setIntOpt(s, SocketLevel.IPPROTO_IP, IP_MULTICAST_LOOP, 1)

    const relevant = [serviceType, instance, host]
    // nets 为空 → 用全部（announce/兜底）；否则只含 nets 的 A 记录（按查询来源子网过滤）
    const records = (nets?: LanNet[]): Rec[] => {
        const use = nets && nets.length ? nets : lanNets
        return [
            { name: serviceType, type: 12, cls: 1, ttl: TTL, rdata: encodeName(instance) },          // PTR
            { name: instance, type: 33, cls: 0x8001, ttl: TTL, rdata: srvRdata(port, host) },        // SRV
            { name: instance, type: 16, cls: 0x8001, ttl: TTL, rdata: Uint8Array.of(0) },           // TXT（空）
            // 每个 LAN IPv4 一个 A 记录；查询响应只含与来源同子网的（避免广告虚拟网卡 201.x 让手机选错）
            ...use.map((n) => ({ name: host, type: 1, cls: 0x8001, ttl: TTL, rdata: Uint8Array.from(n.ip.split('.').map(Number)) })),
        ]
    }

    // 组播发到所有接口（RFC 6762：每个接口都要能收到我们的通告/响应）。
    // 不指定接口时 Windows 只从默认路由接口发，手机所在网卡可能收不到。
    const announce = () => {
        const resp = buildResponse(0, records())
        for (const net of lanNets) {
            setMulticastIf(s, net.ip)
            sock.sendto(s, resp.buffer as ArrayBuffer, 0, MDNS_GROUP, MDNS_PORT)
        }
        fileLog('[mdns] announce', resp.length + 'B', 'A=' + lanIps.join(','))
    }

    const onQuery = (msg: Uint8Array, addr: string, port: number) => {
        try {
            if (msg.length < 12) return
            const dv = new DataView(msg.buffer, msg.byteOffset, msg.byteLength)
            if (dv.getUint16(2) & 0x8000) return   // 响应包忽略
            const qd = dv.getUint16(4)
            let off = 12
            let unicast = false
            let hit = false
            let names = ''
            const qs: Q[] = []
            for (let i = 0; i < qd; i++) {
                const d = decodeName(msg, off)
                off = d.next
                if (off + 4 > msg.length) return
                const qtype = dv.getUint16(off); off += 2
                const qclass = dv.getUint16(off); off += 2
                if (qclass & 0x8000) unicast = true   // QU：请求单播响应
                if (relevant.includes(d.name)) hit = true
                qs.push({ name: d.name, type: qtype, cls: qclass })
                if (names) names += ','
                names += d.name
            }
            if (!hit) return   // 无关查询（_lyra-mdns/bogon 等）不落盘，避免日志被网络噪音淹没
            fileLog('[mdns] 查询', `${addr}:${port}`, 'qd=' + qd, 'QU=' + unicast, names)
            // 命中 → 回应全部记录；A 记录只含与查询来源同子网的（避免广告虚拟网卡地址让客户端选错）
            const sameNets = lanNets.filter((n) => sameSubnet(addr, n))
            const answers = records(sameNets)
            const id = unicast ? dv.getUint16(0) : 0
            const resp = buildResponse(id, answers, qs)   // 响应复制查询问题（RFC 6762 §6）
            const aDesc = sameNets.map((x) => x.ip).join(',')
            if (unicast) {
                // QU：单播响应到查询者（路由按目标选对网卡）
                sock.sendto(s, resp.buffer as ArrayBuffer, 0, addr, port)
                fileLog('[mdns] 响应单播 →', `${addr}:${port}`, resp.length + 'B', 'A=' + aDesc)
            } else {
                // 非 QU：组播响应须从收到查询的接口发（RFC 6762 §5.1），否则默认路由接口可能不在手机网卡。
                // 从同子网接口发组播 + 补一份单播到查询者（监听 5353 能收），双保险确保到达。
                if (sameNets.length) setMulticastIf(s, sameNets[0].ip)
                sock.sendto(s, resp.buffer as ArrayBuffer, 0, MDNS_GROUP, MDNS_PORT)
                sock.sendto(s, resp.buffer as ArrayBuffer, 0, addr, port)
                fileLog('[mdns] 响应组播+单播 →', `${addr}:${port}`, resp.length + 'B', 'A=' + aDesc)
            }
        } catch { /* 坏包忽略 */ }
    }

    sock.set_on_event(s, (ev) => {
        if (!(ev.lNetworkEvents & FdEvent.FD_READ)) return
        const buf = new Uint8Array(1500)
        while (true) {
            const r = sock.recvfrom(s, buf.buffer as ArrayBuffer, 0)
            if (!r || r.bytes <= 0) break
            onQuery(buf.subarray(0, r.bytes), r.addr, r.port)
        }
    })

    // 启动 announce + 周期 re-announce（TTL 120s → 每 60s；无 setInterval，用 setTimeout 递归）
    announce()
    const reannounce = () => setTimeout(() => { announce(); reannounce() }, 60_000)
    reannounce()

    print(`[mdns] 广告 ${instance} → ${host}(${lanIps.join(',')}):${port}`)
    fileLog('[mdns] 启动完成', `lanIps=${lanIps.join(',')}`, `加组=${joined.join(' ')}`, `reuse=${reuse}`)
    return {
        ok: true,
        detail: `bind 0.0.0.0:${MDNS_PORT} ok（加组 ${MDNS_GROUP} ×${lanIps.length}，按源过滤 A）reuse=${reuse}`,
        announce,
    }
}

function srvRdata(port: number, host: string): Uint8Array {
    const name = encodeName(host)
    const b = new Uint8Array(6 + name.length)
    const dv = new DataView(b.buffer)
    // priority(0) + weight(0) 已是 0
    dv.setUint16(4, port)
    b.set(name, 6)
    return b
}
