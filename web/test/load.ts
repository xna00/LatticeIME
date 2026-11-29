// test/load.ts — 从 data/ 加载真实方案/词库（单测用，Node fs，不走 fetch）
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { createLexicon, type Lexicon } from "../src/lexicon.js";
import { createScheme, type Scheme } from "../src/scheme.js";

const dataDir = fileURLToPath(new URL("../data/", import.meta.url));

let scheme: Scheme | null = null;
let lexicon: Lexicon | null = null;

export function getScheme(): Scheme {
  if (scheme === null) {
    scheme = createScheme(JSON.parse(readFileSync(`${dataDir}syllables.json`, "utf8")));
  }
  return scheme;
}

export function getLexicon(): Lexicon {
  if (lexicon === null) {
    const lx = createLexicon(readFileSync(`${dataDir}lexicon.tsv`, "utf8"));
    lexicon = lx;
  }
  return lexicon;
}
