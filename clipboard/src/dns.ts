// mDNS DNS 包编解码（RFC 1035/6762）。quickwin 无 DNS 封装，这里用 Uint8Array/DataView
// 手写最小子集：名字编码（不压缩）、名字解码（支持查询里的 0xC0 指针压缩）、响应打包。
// 只做本服务需要的 PTR(12)/SRV(33)/TXT(16)/A(1) 四类，其余不涉及。

export interface Rec {
    name: string
    type: number
    cls: number
    ttl: number
    rdata: Uint8Array
}

/** 响应里复制的查询问题（RFC 6762 §6：响应应携带查询的 Question 副本，严格解析器据此校验）。 */
export interface Q {
    name: string
    type: number
    cls: number
}

/** "a.b" → 长度前缀标签序列 + 结尾 0。域名标签只含 ASCII，逐字节够用。 */
export function encodeName(name: string): Uint8Array {
    const parts: Uint8Array[] = []
    for (const label of name.split('.')) {
        const b = new Uint8Array(1 + label.length)
        b[0] = label.length
        for (let i = 0; i < label.length; i++) b[1 + i] = label.charCodeAt(i) & 0xff
        parts.push(b)
    }
    parts.push(new Uint8Array(1))   // 根标签 0
    return concat(parts)
}

/** 从 start 解码名字（支持指针压缩、循环检测）。返回名字与下一个未消费偏移。 */
export function decodeName(buf: Uint8Array, start: number, seen = new Set<number>()): { name: string; next: number } {
    const labels: string[] = []
    let offset = start
    let jumped = false
    let next = start
    while (true) {
        if (offset >= buf.length) throw new Error('name overrun')
        const len = buf[offset]
        if (len === 0) { if (!jumped) next = offset + 1; break }
        if ((len & 0xc0) === 0xc0) {
            const ptr = ((len & 0x3f) << 8) | buf[offset + 1]
            if (seen.has(ptr)) throw new Error('compression loop')
            seen.add(ptr)
            if (!jumped) { next = offset + 2; jumped = true }
            offset = ptr
            continue
        }
        let label = ''
        for (let i = 0; i < len; i++) label += String.fromCharCode(buf[offset + 1 + i])
        labels.push(label)
        offset += 1 + len
    }
    return { name: labels.join('.'), next }
}

/** 组装响应包：12 字节头（QR=1,AA=1）+ 查询问题副本（QDCOUNT=questions.length）+ 各答案记录。 */
export function buildResponse(id: number, answers: Rec[], questions: Q[] = []): Uint8Array {
    const header = new Uint8Array(12)
    const dv = new DataView(header.buffer)
    dv.setUint16(0, id)
    dv.setUint16(2, 0x8400)          // QR=1, AA=1
    dv.setUint16(4, questions.length)  // QDCOUNT（复制查询的问题，严格解析器按此校验）
    dv.setUint16(6, answers.length)  // ANCOUNT
    dv.setUint16(8, 0)               // NSCOUNT
    dv.setUint16(10, 0)              // ARCOUNT

    const parts: Uint8Array[] = [header]
    for (const q of questions) {
        const name = encodeName(q.name)
        const rec = new Uint8Array(name.length + 4)
        const qdv = new DataView(rec.buffer)
        rec.set(name, 0)
        qdv.setUint16(name.length, q.type)
        qdv.setUint16(name.length + 2, q.cls)
        parts.push(rec)
    }
    for (const a of answers) {
        const name = encodeName(a.name)
        const rec = new Uint8Array(name.length + 10 + a.rdata.length)
        const rdv = new DataView(rec.buffer)
        rec.set(name, 0)
        rdv.setUint16(name.length, a.type)
        rdv.setUint16(name.length + 2, a.cls)
        rdv.setUint32(name.length + 4, a.ttl)
        rdv.setUint16(name.length + 8, a.rdata.length)
        rec.set(a.rdata, name.length + 10)
        parts.push(rec)
    }
    return concat(parts)
}

function concat(parts: Uint8Array[]): Uint8Array {
    let total = 0
    for (const p of parts) total += p.length
    const out = new Uint8Array(total)
    let o = 0
    for (const p of parts) { out.set(p, o); o += p.length }
    return out
}
