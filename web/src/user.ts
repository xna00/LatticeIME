// user.ts — 用户词频（localStorage 持久化，与 app 的 user.tsv 语义一致）
//
// 函数式：词频是**不可变 Map**（UserCounts）。纯函数 bumpCounts/count 不改原数据；
// 持久化（localStorage 读写）是副作用，独立成 persistCounts/loadCounts/clearUser，
// 由调用方在 IO 边界执行。状态更新与副作用分离，便于测试/回放。

const KEY = "lattice.user.counts";
const KEY_USER_LEXICON = "lattice.user.lexicon";
const USER_W = 0.5;
/** 用户词库（学过的词组）基础权重：进词典的基准；词频叠加 +1 后通常位于其音节组前列。 */
export const USER_WORD_W = 200;

/** 用户词频表（不可变）。 */
export type UserCounts = ReadonlyMap<string, number>;

/** 从 localStorage 读取用户词频（IO 副作用；不可用/坏数据 → 空表）。 */
export function loadCounts(): UserCounts {
  try {
    const raw = localStorage.getItem(KEY);
    if (raw === null) return new Map();
    const obj: unknown = JSON.parse(raw);
    if (typeof obj !== "object" || obj === null || Array.isArray(obj)) {
      return new Map();
    }
    const m = new Map<string, number>();
    for (const [k, v] of Object.entries(obj)) {
      if (typeof v === "number" && v > 0) m.set(k, v);
    }
    return m;
  } catch {
    return new Map();
  }
}

/** 词频查询（纯）。 */
export function count(counts: UserCounts, text: string): number {
  return counts.get(text) ?? 0;
}

/** 用户词 +1（纯，返回新表；不写存储）。 */
export function bumpCounts(counts: UserCounts, text: string): UserCounts {
  const m = new Map(counts);
  m.set(text, (m.get(text) ?? 0) + 1);
  return m;
}

/** 持久化词频到 localStorage（副作用）。 */
export function persistCounts(counts: UserCounts): void {
  try {
    localStorage.setItem(KEY, JSON.stringify(Object.fromEntries(counts)));
  } catch {
    // localStorage 不可用（隐私模式等）：仅内存
  }
}

/** 清空用户词记录（副作用；重置按钮用）。 */
export function clearUser(): void {
  try {
    localStorage.removeItem(KEY);
  } catch {
    // 仅内存
  }
}

// ---- 用户词库（学过的词组）：lexicon 同格式 TSV（code\tsyls\tword\tweight），持久化到 localStorage ----

/** 读取用户词库 TSV（副作用；不可用 → 空串）。 */
export function loadUserLexicon(): string {
  try {
    return localStorage.getItem(KEY_USER_LEXICON) ?? "";
  } catch {
    return "";
  }
}

/** 持久化用户词库 TSV（副作用；学词组上屏时调用）。 */
export function persistUserLexicon(tsv: string): void {
  try {
    localStorage.setItem(KEY_USER_LEXICON, tsv);
  } catch {
    // localStorage 不可用（隐私模式等）：仅内存
  }
}

/** 清空用户词库（副作用；重置按钮用）。 */
export function clearUserLexicon(): void {
  try {
    localStorage.removeItem(KEY_USER_LEXICON);
  } catch {
    // 仅内存
  }
}

export { USER_W };
