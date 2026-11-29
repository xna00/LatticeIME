// assoc.ts — 上屏后联想表（离线生成：上词 → 常见下一词）。
//   数据来自 data/assoc.tsv（tools/gen_assoc.ts 生成），每行 `上词\t下一词1\t…`。
//   函数式：Assoc 是**不可变 Map**，解析/查询为纯函数；loadAssoc 是 IO 边界。

export type Assoc = ReadonlyMap<string, readonly string[]>;

/** 从 data/assoc.tsv 加载联想表（fetch 失败由调用方决定是否降级）。 */
export async function loadAssoc(url: string): Promise<Assoc> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`assoc load failed: ${res.status}`);
  return createAssoc(await res.text());
}

/**
 * 解析扁平 TSV：每行 `上词\t下一词1\t下一词2…`。
 * 跳过空行/注释（# 开头）/无下一词的行；同名上词取首行。
 */
export function createAssoc(text: string): Assoc {
  const m = new Map<string, readonly string[]>();
  for (const line of text.split("\n")) {
    if (line.length === 0 || line.startsWith("#")) continue;
    const parts = line.split("\t");
    const key = parts[0];
    if (key === undefined || key.length === 0) continue;
    const words = parts.slice(1).filter((w) => w.length > 0);
    if (words.length > 0 && !m.has(key)) m.set(key, words);
  }
  return m;
}

/** 查上词的联想词；无则空数组。 */
export function assocOf(a: Assoc, key: string): readonly string[] {
  return a.get(key) ?? [];
}

/** 上屏文本 → 联想键：只认纯汉字（空格/标点/字母/混合文本返回空串，不触发联想）。 */
export function assocKeyOf(text: string): string {
  return /^[\u4e00-\u9fff]+$/.test(text) ? text : "";
}
