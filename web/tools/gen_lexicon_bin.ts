// gen_lexicon_bin.ts — 从共享 data/lexicon.tsv 生成 data/lexicon.bin（Android mmap 只读后端）。
//   静态大词库解析进堆占 ~150MB（43.7 万 Word 对象 + String）。mmap 方案：把词库做成二进制文件，
//   Android 端 FileChannel.map 只读映射（file-backed，不占 Java heap），查询按码二分 → 按需解码该码
//   下的词（少量临时对象随即回收）。本脚本在构建侧跑一次产出 bin。
//   用法：node web/tools/gen_lexicon_bin.ts（或 npm run gen:lexbin，web/ 下）。
//
// 格式（全部大端 u32；字符串池记录 = u8 长度 + UTF-8 字节，offset 指向长度字节）：
//
//   0    magic "LXL1" (0x4C584C31)
//   4    u32 version = 1
//   8    u32 codeCount
//   12   u32 wordCount            （行数）
//   16   u32 offCodeOffs          u32[codeCount]：按 UTF-8 字节序升序的码 → 池内字符串 offset
//   20   u32 offCodeStarts        u32[codeCount+1]：每个码的词行区间 [start, next)；末项 = wordCount
//   24   u32 offWords             wordCount × {u32 textOff, u32 sylsOff, u32 weight}
//   28   u32 offPool
//   32   u32 totalLen
//   36   字符串池（共享：code/text/syls 全部指向这里；offset 为文件绝对位置）
//
// 说明：
//   * 无「词→读音」全局索引：数据已修干净（每行 syls 与 code 段一致），解码按行 Word.syls 严格匹配，
//     不再需要按词文本反查（见 fix_lexicon_syls.py / Lexicon.kt 注释）。
//   * 码按 UTF-8 字节升序排序 → 读取端二分 O(log n)；同码词行连续成组（offCodeStarts 区间）。
//   * 行记录固定 12 字节 → 第 r 行 = offWords + r*12，随机访问。

import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const DATA = join(HERE, "..", "..", "data"); // web/tools → web → LatticeIME → data
const SRC = join(DATA, "lexicon.tsv");
const OUT = join(DATA, "lexicon.bin");

const HEADER_SIZE = 36;
const MAGIC = 0x4c584c31; // "LXL1"
const VERSION = 1;

function main(): void {
  // code -> [(syls, word, weight)]（保持 TSV 行序）
  const rowsByCode = new Map<string, Array<[string, string, number]>>();
  for (const line of readFileSync(SRC, "utf-8").split("\n")) {
    if (line.length === 0) continue;
    const p = line.split("\t");
    if (p.length < 4) continue;
    const [code, syls, word, wt] = p;
    const weight = Number.parseInt(wt, 10);
    if (word === undefined || syls === undefined || code === undefined || word.length === 0 ||
        Number.isNaN(weight)) continue;
    let arr = rowsByCode.get(code);
    if (arr === undefined) { arr = []; rowsByCode.set(code, arr); }
    arr.push([syls, word, weight]);
  }

  const codes = [...rowsByCode.keys()].sort((a, b) =>
    Buffer.compare(Buffer.from(a, "utf-8"), Buffer.from(b, "utf-8")));
  const codeCount = codes.length;
  let wordCount = 0;
  for (const c of codes) wordCount += rowsByCode.get(c)!.length;

  // 区段绝对偏移（与读取端 ByteBuffer.getInt(off) 一致；池在文件尾，偏移须为文件绝对位置）
  const offCodeOffs = HEADER_SIZE;
  const offCodeStarts = offCodeOffs + 4 * codeCount;
  const offWords = offCodeStarts + 4 * (codeCount + 1);
  const offPool = offWords + 12 * wordCount;

  // 字符串池（去重；offset = 文件绝对位置 = 池基址 + 池内偏移）
  const pool: Buffer[] = [];
  let poolLen = 0;
  const poolOff = new Map<string, number>();
  const put = (s: string): number => {
    const existing = poolOff.get(s);
    if (existing !== undefined) return existing;
    const b = Buffer.from(s, "utf-8");
    if (b.length > 255) throw new Error(`字符串超长: ${s}`);
    const off = offPool + poolLen;
    const rec = Buffer.alloc(1 + b.length);
    rec[0] = b.length;
    b.copy(rec, 1);
    pool.push(rec);
    poolLen += rec.length;
    poolOff.set(s, off);
    return off;
  };

  const codeOffs = codes.map((c) => put(c));
  const codeStarts: number[] = [0];
  const wordRecords: Array<[number, number, number]> = [];
  for (const c of codes) {
    for (const [syls, word, weight] of rowsByCode.get(c)!) {
      wordRecords.push([put(word), put(syls), weight]);
    }
    codeStarts.push(wordRecords.length);
  }
  if (codeStarts[codeStarts.length - 1] !== wordCount) throw new Error("wordCount 不一致");

  const totalLen = offPool + poolLen;
  const out = Buffer.alloc(totalLen);
  let o = 0;
  const u32 = (v: number): void => { out.writeUInt32BE(v >>> 0, o); o += 4; };
  u32(MAGIC); u32(VERSION); u32(codeCount); u32(wordCount);
  u32(offCodeOffs); u32(offCodeStarts); u32(offWords); u32(offPool); u32(totalLen);
  if (o !== HEADER_SIZE) throw new Error("header 长度不一致");
  for (const v of codeOffs) u32(v);
  for (const v of codeStarts) u32(v);
  for (const [toff, soff, w] of wordRecords) { u32(toff); u32(soff); u32(w); }
  if (o !== offPool) throw new Error("区段长度不一致");
  for (const rec of pool) { rec.copy(out, o); o += rec.length; }
  if (o !== totalLen) throw new Error("totalLen 不一致");

  writeFileSync(OUT, out);
  console.log(`wrote ${OUT} (${totalLen} bytes)`);
  console.log(`codes=${codeCount} words=${wordCount} pool=${poolLen}`);
}

main();
