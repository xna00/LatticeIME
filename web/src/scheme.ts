// scheme.ts — 米旮旯3 方案表：音节 ↔ 数字码（及部分音节反查）
//
// 数据（data/syllables.json）只存三个原始量：initials（声母→数字）、finals（韵母→数字）、
// syllables（有效音节数组，全部可 声母+韵母 拼出）。其余（sylToCode/codeToSyl/keyHints/
// digitInitials）都在 createScheme 时一次性推导——改键位只改原始量，派生结构不会漂移。
//
// 函数式：Scheme 是**不可变数据**（构造后只读），全部操作是模块级纯函数（输入→输出，
// 无 this 状态）。createScheme/loadScheme 为工厂。
import { isRecord } from "./guard.js";

export type SyllablesJson = {
  /** 声母 → 数字键。键序 = 拆分顺序（长→短、同长字母序，如 ch/sh/zh 在前）；零声母 = ""。
   * 值可能 undefined（按需索引），调用方须守卫。 */
  readonly initials: Record<string, string | undefined>;
  /** 韵母 → 数字键（ü 拼作 ue/v）；值可能 undefined，调用方须守卫。 */
  readonly finals: Record<string, string | undefined>;
  /** 有效音节（按 migala3_keys.ini 顺序；推导保序 → codeToSyl 组序稳定）。 */
  readonly syllables: string[];
}

/** 不可变方案数据（构造后只读；字段公开仅供纯函数读取）。 */
export type Scheme = {
  readonly initials: Readonly<Record<string, string | undefined>>;
  readonly sylToCode: Readonly<Record<string, string | undefined>>;
  readonly codeToSyl: Readonly<Record<string, readonly string[]>>;
  readonly keyHints: Readonly<Record<string, string>>;
  /** 每个数字键 → 该键的声母（initials 翻转，含 "" 零声母；供 pin/部分音节反查）。 */
  readonly digitInitials: Readonly<Record<string, readonly string[]>>;
}

function isSyllablesJson(x: unknown): x is SyllablesJson {
  if (!isRecord(x)) return false;
  const a = x["initials"];
  const b = x["finals"];
  const c = x["syllables"];
  if (!isRecord(a) || !isRecord(b) || !Array.isArray(c)) return false;
  for (const v of Object.values(a)) if (typeof v !== "string") return false;
  for (const v of Object.values(b)) if (typeof v !== "string") return false;
  if (!c.every((s) => typeof s === "string")) return false;
  return true;
}

/** 拆音节 → (声母, 韵母)：按 initials 键序（长→短）取第一个前缀匹配。
 * 末位 "" 的 startsWith("") 恒真，天然兜底为零声母（无需特判）。 */
function splitSyl(s: string, initials: Readonly<Record<string, string | undefined>>): [string, string] {
  for (const ini of Object.keys(initials)) {
    if (s.startsWith(ini)) return [ini, s.slice(ini.length)];
  }
  return ["", s]; // 理论不可达（"" 键恒匹配），防御性兜底
}

/** 从 SyllablesJson 推导不可变 Scheme。 */
export function createScheme(raw: SyllablesJson): Scheme {
  if (!isSyllablesJson(raw)) throw new Error("bad syllables json");
  // ① 推导 sylToCode/codeToSyl：每个音节按 声母+韵母 拼码（gen 已断言与 ground truth 一致）
  const sylToCode: Record<string, string> = {};
  const codeToSyl: Record<string, string[]> = {};
  for (const s of raw.syllables) {
    const [ini, fin] = splitSyl(s, raw.initials);
    const ci = raw.initials[ini];
    const cf = raw.finals[fin];
    if (ci === undefined || cf === undefined) throw new Error(`bad syllable: ${s}`);
    const code = ci + cf;
    sylToCode[s] = code;
    (codeToSyl[code] ??= []).push(s);
  }
  // ② digitInitials：数字键 → 该键的声母（initials 翻转，含 "" 零声母）。
  //    键序即 initials 键序（长→短），如 8 → [sh, zh, t]、2 → [b, c, ""]。
  const digitInitials = Object.entries(raw.initials).reduce<Record<string, string[]>>(
    (m, [ini, d]) => {
      if (d === undefined) return m; // 守卫：值类型 string|undefined
      (m[d] ??= []).push(ini);
      return m;
    },
    {},
  );
  // ③ 推导 keyHints（每键 "声母行|韵母行"，键序）——键位小字显示
  const keyHints: Record<string, string> = {};
  for (let d = 0; d <= 9; d++) {
    const ds = String(d);
    const inis = Object.keys(raw.initials)
      .filter((i) => raw.initials[i] === ds)
      .map((i) => (i === "" ? "零" : i));
    const fins = Object.keys(raw.finals).filter((f) => raw.finals[f] === ds);
    keyHints[ds] = `${inis.join(" ")}|${fins.join(" ")}`;
  }
  return { initials: raw.initials, sylToCode, codeToSyl, keyHints, digitInitials };
}

/** 加载 SyllablesJson 并推导 Scheme（数据文件 URL）。 */
export async function loadScheme(url: string): Promise<Scheme> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`scheme load failed: ${res.status}`);
  const raw: unknown = await res.json();
  if (!isSyllablesJson(raw)) throw new Error("bad syllables json");
  return createScheme(raw);
}

/** 某码的完整音节（前 [limit] 条）。 */
export function syllablesOf(s: Scheme, code: string, limit: number): string[] {
  return s.codeToSyl[code]?.slice(0, limit) ?? [];
}

/** 单个数字键（不完整声母位）→ 该键的声母（如 "6" → m/n；"8" → sh/zh/t；"2" → b/c/"" 零声母）。 */
export function initialsOf(s: Scheme, d: string): readonly string[] {
  return s.digitInitials[d] ?? [];
}

/** 音节的声母（zh/ch/sh 为 2 字母；零声母返回 ""）。 */
export function initialOf(s: Scheme, syl: string): string {
  return splitSyl(syl, s.initials)[0];
}

/** 键位声母/韵母提示："声母行|韵母行"（键位小字显示用）；无数据返回 undefined。 */
export function keyHint(s: Scheme, d: string): string | undefined {
  return s.keyHints[d];
}

/** 一串音节 → 码；任一首节未知返回 null。 */
export function codeOf(s: Scheme, syllables: readonly string[]): string | null {
  let out = "";
  for (const syl of syllables) {
    const c = s.sylToCode[syl];
    if (c === undefined) return null;
    out += c;
  }
  return out;
}

/**
 * 码 → 音节码段序列（每段 2 位；2 位优先）。所有音节均 2 位码（声母键+韵母键，
 * gen 构造保证），故按 2 位块切、遇无效块停（如 6447 → ["64","47"]；643361948 → ["64","33","61","94"]，尾 8 不完整丢弃）。
 */
export function splitCodes(s: Scheme, code: string): string[] {
  const out: string[] = [];
  for (let i = 0; i + 2 <= code.length; i += 2) {
    const c = code.slice(i, i + 2);
    if (s.codeToSyl[c] === undefined) break; // 判码有效（不取音节，不分配）
    out.push(c);
  }
  return out;
}

/**
 * 部分音节反查（米旮旯3 每音节 = 2 位码）→ 音节部件数组（调用方自行 join 分隔）：
 * - 完整块部分（偶数位）→ 每 2 位块取首音节；奇数长度再追加末位不完整声母
 *   "6447" → ["mi","hao"]；"644" → ["mi","g"]（零声母 "" 恒在声母列表末位，首个不可能是它）
 * 返回 null 表示无部件（如尾位无声母）。
 */
export function partialDisplay(s: Scheme, code: string): readonly string[] | null {
  const head = code.length % 2 === 0 ? code : code.slice(0, -1); // 偶数位，完整音节串
  const parts: string[] = [];
  for (let i = 0; i + 2 <= head.length; i += 2) {
    const b = head.slice(i, i + 2);
    parts.push(syllablesOf(s, b, 1)[0] ?? b);
  }
  if (code.length % 2 === 1) {
    const ini = initialsOf(s, code.slice(-1))[0];
    if (ini === undefined) return null;
    return [...parts, ini];
  }
  return parts;
}
