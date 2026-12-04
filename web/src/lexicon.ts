// lexicon.ts — 「双拼码 → 词 + 词频」索引（共享 data/lexicon.tsv 唯一真源）
//   TSV 每行 code\tsyls\tword\tweight；syls = "syl1 syl2"（词音节，候选过滤/读音用）。
//
// 函数式：Lexicon 是**不可变数据**，全部操作是模块级纯函数。createLexicon/loadLexicon 为工厂。

export type Word = {
  readonly text: string;
  readonly weight: number;
}

/** 不可变词库数据（按码聚合的词表 + 码→索引 + 词→音节表）。 */
export type Lexicon = {
  readonly words: readonly (readonly Word[])[];
  readonly codeIndex: ReadonlyMap<string, number>;
  readonly wordSyls: ReadonlyMap<string, string>;
}

export async function loadLexicon(url: string): Promise<Lexicon> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`lexicon load failed: ${res.status}`);
  return createLexicon(await res.text());
}

/**
 * 解析扁平 TSV：每行 `code\tsyls\tword\tweight`（同码连续成组，与 lexicon.bin 顺序一致）。
 * - 按码聚合为词表 + codeIndex；
 * - syls 建「词 → 音节」表（同名多音词在不同码下值相同，取首个即可）；
 * - 坏行（缺字段/权重非数）跳过。
 */
export function createLexicon(text: string): Lexicon {
  const byCode = new Map<string, Word[]>();
  const wordSyls = new Map<string, string>();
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
    bucket.push({ text: word, weight });
    if (syls.length > 0 && !wordSyls.has(word)) wordSyls.set(word, syls);
  }
  const words = [...byCode.values()];
  const codeIndex = new Map<string, number>();
  let i = 0;
  for (const code of byCode.keys()) codeIndex.set(code, i++);
  return { words, codeIndex, wordSyls };
}

export function codeCount(lex: Lexicon): number {
  return lex.words.length;
}

export function wordCount(lex: Lexicon): number {
  return lex.words.reduce((a, wl) => a + wl.length, 0);
}

/** 词 → "syl1 syl2 …"（Rime 拼音，按最高频读音）。无则 undefined。 */
export function wordSylsOf(lex: Lexicon, text: string): string | undefined {
  return lex.wordSyls.get(text);
}

export function wordsOf(lex: Lexicon, code: string): readonly Word[] {
  const i = lex.codeIndex.get(code);
  return i === undefined ? [] : lex.words[i] ?? [];
}

/**
 * 合并词库：base 在前，extra 追加（同码词追加到该码组尾；新码追加新组；词→音节表补缺）。
 * 用户词库（学过的词组）并入静态词典后供解码查询。extra 空 → 返回 base（同一引用，免拷贝）。
 */
export function mergeLexicon(base: Lexicon, extra: Lexicon): Lexicon {
  if (extra.words.length === 0) return base;
  const words = [...base.words];
  const codeIndex = new Map(base.codeIndex);
  const wordSyls = new Map(base.wordSyls);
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
  for (const [w, s] of extra.wordSyls) if (!wordSyls.has(w)) wordSyls.set(w, s);
  return { words, codeIndex, wordSyls };
}
