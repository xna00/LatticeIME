// mDNS 广告（RFC 6762 子集）：监听 224.0.0.251:5353，响应 _lattice-clip._tcp.local 查询，
// 启动 + 每 60s 周期 announce。quickwin 3.7 给 sock 加了 setsockopt/sendto/recvfrom，这里全用它。
// DNS 包编解码走 ./dns.ts（quickwin 无 DNS 封装）。
// 注：setsockopt 是 winsock 原形薄封装（透传 optname），故选项用 winsock 标准值写死；
// SocketOpt.REUSEADDR=4 非 winsock 原值（0x0204），不采用。
import * as sock from 'sock'
import { AddrFamily, SockType, Protocol, FdEvent, SocketLevel } from 'quickwin/constants'
import { PtrArrayBuffer } from 'quickwin/lib/ffi/ctype.js'
import { U32 } from 'quickwin/lib/ffi/scalar.js'
import { encodeName, decodeName, buildResponse, type Rec } from './dns.ts'

// winsock 原值（winsock2.h）：SO_REUSEADDR=0x0204, IP_MULTICAST_TTL=10, IP_MULTICAST_LOOP=11, IP_ADD_MEMBERSHIP=12
const SO_REUSEADDR = 0x0204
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
    lanIp: string         // 本机 LAN IPv4（A 记录 + 组播成员接口）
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

/** 启动 mDNS 广告。成功监听返回 true（组播加组失败只告警不致命）。 */
export function startMdns(opts: MdnsOpts): boolean {
    const { serviceType, instance, host, port, lanIp } = opts

    const s = sock.socket(AddrFamily.AF_INET, SockType.SOCK_DGRAM, Protocol.IPPROTO_UDP)
    if (!s) return false
    setIntOpt(s, SocketLevel.SOL_SOCKET, SO_REUSEADDR, 1)
    if (sock.bind(s, '0.0.0.0', MDNS_PORT) !== 0) return false

    // 加组播成员（绑定 LAN 接口收组播）；失败不致命（单播查询仍可响应）
    if (sock.setsockopt(s, SocketLevel.IPPROTO_IP, IP_ADD_MEMBERSHIP, ipMreq(MDNS_GROUP, lanIp).ptr as unknown as number, 8) !== 0) {
        print('[mdns] IP_ADD_MEMBERSHIP failed')
    }
    setIntOpt(s, SocketLevel.IPPROTO_IP, IP_MULTICAST_TTL, 255)
    setIntOpt(s, SocketLevel.IPPROTO_IP, IP_MULTICAST_LOOP, 1)

    const relevant = [serviceType, instance, host]
    const records = (): Rec[] => [
        { name: serviceType, type: 12, cls: 1, ttl: TTL, rdata: encodeName(instance) },          // PTR
        { name: instance, type: 33, cls: 0x8001, ttl: TTL, rdata: srvRdata(port, host) },        // SRV
        { name: instance, type: 16, cls: 0x8001, ttl: TTL, rdata: Uint8Array.of(0) },           // TXT（空）
        { name: host, type: 1, cls: 0x8001, ttl: TTL, rdata: Uint8Array.from(lanIp.split('.').map(Number)) },  // A
    ]

    const announce = () => {
        const resp = buildResponse(0, records())
        sock.sendto(s, resp.buffer as ArrayBuffer, 0, MDNS_GROUP, MDNS_PORT)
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
            for (let i = 0; i < qd; i++) {
                const d = decodeName(msg, off)
                off = d.next
                if (off + 4 > msg.length) return
                const qtype = dv.getUint16(off); off += 2
                const qclass = dv.getUint16(off); off += 2
                if (qclass & 0x8000) unicast = true   // QU：请求单播响应
                if (relevant.includes(d.name)) hit = true
            }
            if (!hit) return
            // 命中任一名字 → 回应全部记录（客户端按需取用，一次拿全）
            const answers = records()
            const id = unicast ? dv.getUint16(0) : 0
            const resp = buildResponse(id, answers)
            if (unicast) sock.sendto(s, resp.buffer as ArrayBuffer, 0, addr, port)
            else sock.sendto(s, resp.buffer as ArrayBuffer, 0, MDNS_GROUP, MDNS_PORT)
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

    print(`[mdns] 广告 ${instance} → ${host}(${lanIp}):${port}`)
    return true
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
