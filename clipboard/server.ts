// server.ts — 电脑端剪贴板同步接收服务（零依赖）：node server.ts 直接跑（node 24 type-strip，仅内置模块）。
//   1) HTTP：POST /clipboard 接收晶格 IME 剪贴板文本（JSON {"type":"text","text":"…"}），打印 + 追加 ~/.lattice/clipboard.log。
//   2) mDNS 广告（自实现，RFC 6762）：_lattice-clip._tcp.local → 本机:8977，供手机 NsdManager 发现。
//      裸 node:dgram 编解码 DNS 包（PTR/SRV/TXT/A + 响应查询 + 启动/周期 announce），零 npm 依赖，替代 avahi-publish-service。
//   监听 HTTP 0.0.0.0:8977；mDNS 224.0.0.251:5353；GET / 健康检查。
//   多网卡（Docker/VPN）选错网卡时，用 LATTICE_IP=192.168.x.y 指定广告/组播用的本机 IPv4。
import http from "node:http";
import dgram from "node:dgram";
import os from "node:os";
import fs from "node:fs";
import path from "node:path";

const PORT = 8977;
const LOG = path.join(os.homedir(), ".lattice", "clipboard.log");
fs.mkdirSync(path.dirname(LOG), { recursive: true });
const MAX_BODY = 1 << 20; // 1MB 防滥用

// ---- mDNS 常量 ----
const MDNS_PORT = 5353;
const MDNS_GROUP = "224.0.0.251";
const SERVICE_TYPE = "_lattice-clip._tcp.local";
const INSTANCE_NAME = os.hostname();                // 实例名 = 计算机名（每台唯一，多机不冲突）
const INSTANCE = INSTANCE_NAME + "." + SERVICE_TYPE; // fedora._lattice-clip._tcp.local
const HOST = INSTANCE_NAME + "-lattice-clip.local"; // A 记录主机名：加后缀避开 avahi 的 <机器名>.local（防冲突改名）
const TTL = 120;

type Rec = { name: string; type: number; cls: number; ttl: number; rdata: Buffer };

function getLanIPv4(): string {
  for (const ifaces of Object.values(os.networkInterfaces())) {
    for (const info of ifaces ?? []) {
      if (info.family === "IPv4" && !info.internal) return info.address;
    }
  }
  return "127.0.0.1";
}
const LAN_IP = process.env.LATTICE_IP || getLanIPv4(); // 可用 LATTICE_IP 覆盖（多网卡/容器环境）

// ---- DNS 名字编解码（编码不压缩；解码支持指针压缩，防查询里带 0xC0 指针）----
function encodeName(name: string): Buffer {
  const parts: Buffer[] = [];
  for (const label of name.split(".")) {
    const b = Buffer.from(label, "utf8");
    const l = Buffer.alloc(1);
    l[0] = b.length;
    parts.push(l, b);
  }
  parts.push(Buffer.from([0]));
  return Buffer.concat(parts);
}

function decodeName(buf: Buffer, start: number, seen = new Set<number>()): { name: string; next: number } {
  const labels: string[] = [];
  let offset = start;
  let jumped = false;
  let next = start;
  while (true) {
    if (offset >= buf.length) throw new Error("name overrun");
    const len = buf[offset];
    if (len === 0) { if (!jumped) next = offset + 1; break; }
    if ((len & 0xc0) === 0xc0) {
      const ptr = ((len & 0x3f) << 8) | buf[offset + 1];
      if (seen.has(ptr)) throw new Error("compression loop");
      seen.add(ptr);
      if (!jumped) { next = offset + 2; jumped = true; }
      offset = ptr;
      continue;
    }
    labels.push(buf.subarray(offset + 1, offset + 1 + len).toString("utf8"));
    offset += 1 + len;
  }
  return { name: labels.join("."), next };
}

// ---- 4 条记录 RDATA ----
function rdataPtr(): Buffer { return encodeName(INSTANCE); }
function rdataSrv(): Buffer {
  const pri = Buffer.alloc(2);
  const wei = Buffer.alloc(2);
  const port = Buffer.alloc(2);
  port.writeUInt16BE(PORT);
  return Buffer.concat([pri, wei, port, encodeName(HOST)]);
}
function rdataTxt(): Buffer { return Buffer.from([0x00]); } // 一个空 TXT 串
function rdataA(): Buffer { return Buffer.from(LAN_IP.split(".").map(Number)); }

function allRecords(): Rec[] {
  return [
    { name: SERVICE_TYPE, type: 12, cls: 1, ttl: TTL, rdata: rdataPtr() },      // PTR（共享）
    { name: INSTANCE, type: 33, cls: 0x8001, ttl: TTL, rdata: rdataSrv() },     // SRV（唯一，cache-flush）
    { name: INSTANCE, type: 16, cls: 0x8001, ttl: TTL, rdata: rdataTxt() },     // TXT（唯一）
    { name: HOST, type: 1, cls: 0x8001, ttl: TTL, rdata: rdataA() },            // A（唯一）
  ];
}

// 查询命中我们的任一名字 → 返回全部记录（客户端按需取用，多余忽略；保证一次拿全）。
function answersFor(q: { name: string; qtype: number }): Rec[] {
  const relevant = [SERVICE_TYPE, INSTANCE, HOST].includes(q.name);
  if (!relevant) return [];
  return allRecords();
}

function buildResponse(id: number, answers: Rec[]): Buffer {
  const header = Buffer.alloc(12);
  header.writeUInt16BE(id, 0);
  header.writeUInt16BE(0x8400, 2); // QR=1, AA=1
  header.writeUInt16BE(0, 4);      // QDCOUNT=0（答案放 ANCOUNT）
  header.writeUInt16BE(answers.length, 6);
  const parts: Buffer[] = [header];
  for (const a of answers) {
    const name = encodeName(a.name);
    const rec = Buffer.alloc(name.length + 10 + a.rdata.length);
    let o = 0;
    name.copy(rec, o); o += name.length;
    rec.writeUInt16BE(a.type, o); o += 2;
    rec.writeUInt16BE(a.cls, o); o += 2;
    rec.writeUInt32BE(a.ttl, o); o += 4;
    rec.writeUInt16BE(a.rdata.length, o); o += 2;
    a.rdata.copy(rec, o);
    parts.push(rec);
  }
  return Buffer.concat(parts);
}

// ---- mDNS 广告：bind 5353 + 加组 + 响应查询 + 周期 announce ----
function startMdns() {
  const sock = dgram.createSocket({ type: "udp4", reuseAddr: true });
  sock.on("error", (e) => console.error("mdns 错误:", e.message));
  sock.on("message", (msg, rinfo) => {
    try {
      if (msg.length < 12) return;
      const flags = msg.readUInt16BE(2);
      if ((flags & 0x8000) !== 0) return; // 响应包忽略
      const qd = msg.readUInt16BE(4);
      let off = 12;
      let unicast = false;
      let hit = false;
      for (let i = 0; i < qd; i++) {
        const { name, next } = decodeName(msg, off);
        off = next;
        const qtype = msg.readUInt16BE(off); off += 2;
        const qclass = msg.readUInt16BE(off); off += 2;
        if (qclass & 0x8000) unicast = true; // QU 位：请求单播响应
        if (answersFor({ name, qtype }).length) hit = true;
      }
      if (!hit) return;
      const answers = allRecords();
      const id = unicast ? msg.readUInt16BE(0) : 0;
      const resp = buildResponse(id, answers);
      if (unicast) sock.send(resp, rinfo.port, rinfo.address);
      else sock.send(resp, MDNS_PORT, MDNS_GROUP);
      console.log(`mdns: 响应 ${answers.length} 条 ${unicast ? "单播" : "多播"} @${rinfo.address}`);
    } catch { /* 坏包忽略 */ }
  });
  sock.bind(MDNS_PORT, () => {
    try {
      sock.addMembership(MDNS_GROUP, LAN_IP); // 绑定 LAN 接口收多播
    } catch { try { sock.addMembership(MDNS_GROUP); } catch {} }
    sock.setMulticastTTL(255);
    sock.setMulticastLoopback(true);
    const resp = buildResponse(0, allRecords());
    sock.send(resp, MDNS_PORT, MDNS_GROUP); // 启动 announce
    console.log(`mdns: 广告 ${INSTANCE} → ${HOST}(${LAN_IP}):${PORT}`);
  });
  setInterval(() => { // 周期 re-announce（TTL 120s → 每 60s）
    const resp = buildResponse(0, allRecords());
    sock.send(resp, MDNS_PORT, MDNS_GROUP);
  }, 60_000);
}

// ---- HTTP ----
function send(res: http.ServerResponse, code: number, obj: unknown) {
  res.writeHead(code, { "content-type": "application/json; charset=utf-8" });
  res.end(JSON.stringify(obj));
}

const server = http.createServer((req, res) => {
  if (req.method === "GET" && req.url === "/") {
    send(res, 200, { ok: true, msg: "clipboard-sync listening" });
    return;
  }
  if (req.method === "POST" && req.url === "/clipboard") {
    let body = "";
    let tooBig = false;
    req.on("error", (e) => console.error("clipboard 请求错误:", e.message));
    req.on("data", (c) => {
      if (tooBig) return; // 超限后忽略后续分片（end 时回 413），避免撑爆内存
      body += c;
      if (body.length > MAX_BODY) tooBig = true;
    });
    req.on("end", () => {
      if (tooBig) { send(res, 413, { ok: false, msg: "too large" }); return; }
      let data: unknown;
      try { data = JSON.parse(body); } catch { send(res, 400, { ok: false, msg: "bad json" }); return; }
      if (typeof data !== "object" || data === null || (data as any).type !== "text" || typeof (data as any).text !== "string") {
        send(res, 400, { ok: false, msg: "unsupported type" });
        return;
      }
      const line = `${new Date().toISOString()}\t${(data as any).text}`;
      fs.appendFileSync(LOG, line + "\n");
      console.log("clip:", (data as any).text);
      send(res, 200, { ok: true });
    });
    return;
  }
  send(res, 404, { ok: false, msg: "not found" });
});

server.on("error", (e) => console.error("http 错误:", e.message));
startMdns();
server.listen(PORT, "0.0.0.0", () => {
  console.log(`clipboard-sync listening on http://0.0.0.0:${PORT}`);
  console.log(`log: ${LOG}`);
});
