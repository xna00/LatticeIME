// lexicon.ts — 「双拼码 → 词 + 词频」索引（共享 data/lexicon.tsv 唯一真源）
//   TSV 每行 code\tsyls\tword\tweight；syls = "syl1 syl2"（该行读音，候选过滤/读音用）。
//
// 函数式：Lexicon 是**不可变数据**，全部操作是模块级纯函数。createLexicon/loadLexicon 为工厂。
//
// 读音一律以「行」为单位（Word.syls）：多音词同词不同码各有独立读音（长@35=chang / 长@85=zhang），
// 解码器按行严格匹配，不再维护全局「词 → 音节」表（wordSyls 已随数据修复移除）。

export type Word = {
  readonly text: string;
  readonly weight: number;
  /** 该行读音（"syl1 syl2 …"，空格分隔）；同词不同码的行各自独立。 */
  readonly syls: string;
}

/** 不可变词库数据（按码聚合的词表 + 码→索引）。 */
export type Lexicon = {
  readonly words: readonly (readonly Word[])[];
  readonly codeIndex: ReadonlyMap<string, number>;
}

export async function loadLexicon(url: string): Promise<Lexicon> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`lexicon load failed: ${res.status}`);
  return createLexicon(await res.text());
}

/**
 * 解析扁平 TSV：每行 `code\tsyls\tword\tweight`（同码连续成组，与 lexicon.bin 顺序一致）。
 * - 按码聚合为词表 + codeIndex；每行 Word 带该行 syls（行级读音，解码按码严格匹配）；
 * - 坏行（缺字段/权重非数）跳过。
 */
export function createLexicon(text: string): Lexicon {
  const byCode = new Map<string, Word[]>();
  for (const line of text.split("\n")) {
    if (line.length === 0) continue;
    const t1 = line.indexOf("\t");
    if (t1 <= 0) continue;
    const t2 = line.indexOf("\t", t1 + 1);
    if (t2 < 0) continue;
    const t3 = line.indexOf("\t", t2 + 1);
    if (t3 < 0) continue;
    const code = line.slice(0, t1);
    const syls = line.slice(t1 + 1, t2);
    const word = line.slice(t2 + 1, t3);
    const weight = Number.parseInt(line.slice(t3 + 1), 10);
    if (word.length === 0 || Number.isNaN(weight)) continue;
    let bucket = byCode.get(code);
    if (bucket === undefined) {
      bucket = [];
      byCode.set(code, bucket);
    }
    bucket.push({ text: word, weight, syls });
  }
  const words = [...byCode.values()];
  const codeIndex = new Map<string, number>();
  let i = 0;
  for (const code of byCode.keys()) codeIndex.set(code, i++);
  return { words, codeIndex };
}

export function codeCount(lex: Lexicon): number {
  return lex.words.length;
}

export function wordCount(lex: Lexicon): number {
  return lex.words.reduce((a, wl) => a + wl.length, 0);
}

export function wordsOf(lex: Lexicon, code: string): readonly Word[] {
  const i = lex.codeIndex.get(code);
  return i === undefined ? [] : lex.words[i] ?? [];
}

/**
 * 合并词库：base 在前，extra 追加（同码词追加到该码组尾；新码追加新组）。
 * 用户词库（学过的词组）并入静态词典后供解码查询。extra 空 → 返回 base（同一引用，免拷贝）。
 */
export function mergeLexicon(base: Lexicon, extra: Lexicon): Lexicon {
  if (extra.words.length === 0) return base;
  const words = [...base.words];
  const codeIndex = new Map(base.codeIndex);
  for (const [code, idx] of extra.codeIndex) {
    const extraWords = extra.words[idx];
    if (extraWords === undefined) continue;
    const baseIdx = codeIndex.get(code);
    if (baseIdx !== undefined) {
      const baseWords = words[baseIdx];
      if (baseWords !== undefined) words[baseIdx] = [...baseWords, ...extraWords];
    } else {
      codeIndex.set(code, words.length);
      words.push(extraWords);
    }
  }
  return { words, codeIndex };
}
