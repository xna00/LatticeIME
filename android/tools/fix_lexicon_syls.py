#!/usr/bin/env python3
"""fix_lexicon_syls.py — 修复 data/lexicon.tsv 中 code 与 syls 不一致的行（一次性数据维修）。

背景（数据 bug 的根因）：
  lexicon.tsv 每行 code\\tsyls\\tword\\tweight。分析发现 7,577 行 syls 列与 code 段不一致：
  syls 列取自「字/词默认（首选）读音」字典，而 code 列取自该行实际读音——多音字/词的
  非首选读音行，syls 被固定成了默认读音，与 code 不符（如 35\\tzhang\\t长\\t790 应为
  35\\tchang\\t长\\t790；85\\tzhang\\t长\\t802 正确）。

修复策略（按词长分两类，code 与 syls 以「行含义」为准）：
  * 多字词（len>1）：词的读音（syls 列）是权威——词只有一个读音；code 是按字默认读音
    拼出来的，多音字在非首选读音时 code 错。修复 = 把 code 重写为 sc(每个 syls)。
    结果与已存在的合法行重复 → 去重（保留该行原权重，不累加——坏行是同一次数被误编码，
    累加会翻倍）。
  * 单字（len==1）：行 code 是该读音（逐读音词条）；syls 被默认读音覆盖。修复 = 用外部
    读音字典（pinyin-data / CC-CEDICT / Unihan）求「该字读音 ∩ code 段允许音节」：
      - 唯一命中 → syls = 该读音；
      - 多命中（九键码同音歧义）→ 取读音字典序最靠前（频率序）的命中；
      - 无命中且 stored 是该字读音 → code 是误编码 → 改 code = sc(stored)（去重）；
      - 无命中且 stored 也不是读音 → 行彻底损坏 → 改 code/syls = 该字第一个读音（去重）；
      - 无任何读音 → 无法修复 → 丢弃并报告。
  极少数读音字典缺了罕见读音（如 乐@97=yao 仁者乐山、齐@94=zi 齐衰、糁@72=sa 糁汤）→
  OVERRIDES 显式补上。

外部读音字典（缺则自动下载到 --cache）：
  * mozillazg/pinyin-data 的 pinyin.txt（U+XXXX: pinyin  # 字）
  * mdbg CC-CEDICT（cedict_1_0_ts_utf-8_mdbg.txt.gz）
  * unicode.org Unihan_Readings.txt

产物：修复后的 data/lexicon.tsv（原地，先写临时文件再替换）+ 控制台报告。
"""
import argparse
import collections
import gzip
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unicodedata
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "data", "lexicon.tsv")
SYL = os.path.join(ROOT, "data", "syllables.json")

# 读音字典缺的罕见读音：word → code → 音节（权威依据见注释）。
OVERRIDES = {
    ("乐", "97"): "yao",   # 仁者乐山（yào），code 97 = yao
    ("齐", "94"): "zi",    # 齐衰（zī cuī），code 94 = zi
    ("糁", "72"): "sa",    # 糁汤（sá，鲁菜），code 72 = sa
}


def norm(p):
    p = p.strip().lower()
    if not p:
        return None
    p = p.replace("ü", "v").replace("u:", "v")
    p = unicodedata.normalize("NFD", p).replace("u\u0308", "v")
    p = "".join(c for c in p if unicodedata.category(c) != "Mn")
    p = re.sub(r"[^a-zv]", "", p)
    # 音系用 ue 表示 üe（lue/nue/jue/…），而拼音数据有时给 ve（lve/nve）→ 归一到 ue。
    if p.endswith("ve"):
        p = p[:-2] + "ue"
    return p or None


def load_readings(cache):
    """字 → 读音列表（去重，按来源顺序：pinyin-data → cedict → unihan）。"""
    rd = collections.defaultdict(list)

    def add(ch, b):
        if b and b not in rd[ch]:
            rd[ch].append(b)

    pinyin_txt = os.path.join(cache, "pinyin.txt")
    if not os.path.exists(pinyin_txt):
        url = "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/pinyin.txt"
        print("download", url)
        urllib.request.urlretrieve(url, pinyin_txt)
    for ln in open(pinyin_txt, encoding="utf-8"):
        m = re.match(r"^U\+([0-9A-F]+):\s*(.*?)\s*(?:#.*)?$", ln)
        if not m:
            continue
        ch = chr(int(m.group(1), 16))
        for r in m.group(2).split(","):
            add(ch, norm(r))

    cedict_gz = os.path.join(cache, "cedict.txt.gz")
    if not os.path.exists(cedict_gz):
        url = "https://www.mdbg.net/chinese/export/cedict/cedict_1_0_ts_utf-8_mdbg.txt.gz"
        print("download", url)
        urllib.request.urlretrieve(url, cedict_gz)
    pat = re.compile(r"^\S+\s+(\S+)\s+\[([^\]]+)\]\s+/")
    with gzip.open(cedict_gz, "rt", encoding="utf-8") as f:
        for ln in f:
            m = pat.match(ln)
            if not m:
                continue
            word, py = m.group(1), m.group(2).split()
            if len(word) != len(py):
                continue
            for ch, p in zip(word, py):
                add(ch, norm(p))

    unihan_txt = os.path.join(cache, "Unihan_Readings.txt")
    if not os.path.exists(unihan_txt):
        url = "https://www.unicode.org/Public/UCD/latest/ucd/Unihan.zip"
        print("download", url)
        zip_path = os.path.join(cache, "Unihan.zip")
        urllib.request.urlretrieve(url, zip_path)
        with zipfile.ZipFile(zip_path) as z:
            z.extract("Unihan_Readings.txt", cache)
    for ln in open(unihan_txt, encoding="utf-8"):
        if not ln.startswith("U+"):
            continue
        p = ln.rstrip("\n").split("\t")
        if len(p) < 3:
            continue
        ch = chr(int(p[0][2:], 16))
        key, val = p[1], p[2]
        if key == "kMandarin":
            for tok in val.split():
                add(ch, norm(tok))
        elif key in ("kHanyuPinyin", "kTGHZ2013", "kXHC1983"):
            for part in val.split():
                for tok in part.split(":")[-1].split(","):
                    add(ch, norm(tok))
        elif key == "kSMSZD2003Readings":
            for part in val.split():
                add(ch, norm(part.split("粵")[0]))
    return rd


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default="/tmp/opencode")
    ap.add_argument("--out", default=SRC)
    args = ap.parse_args()

    d = json.load(open(SYL, encoding="utf-8"))
    ini, fin = d["initials"], d["finals"]

    def sc(s):
        for k in ini:
            if s.startswith(k):
                return ini[k] + fin.get(s[len(k):], "?")
        return "?"

    code2syl = collections.defaultdict(list)
    for s in d["syllables"]:
        code2syl[sc(s)].append(s)

    rd = load_readings(args.cache)

    rows = []   # (code, syls, word, weight, ok, orig_line)
    for line in open(SRC, encoding="utf-8"):
        raw = line.rstrip("\n")
        p = raw.split("\t")
        if len(p) < 4:
            continue
        code, syls, word, wt_s = p[0], p[1], p[2], p[3]
        try:
            weight = int(wt_s)
        except ValueError:
            continue
        if not word:
            continue
        ss = syls.split(" ") if syls else []
        ok = len(code) == 2 * len(word) and len(ss) == len(word) and \
            all(sc(ss[i]) == code[2 * i:2 * i + 2] for i in range(len(word)))
        rows.append((code, syls, word, weight, ok, raw))

    # 每个「最终键 (code, syls, word)」→ 权重（取最大，不累加）。按首次出现序输出。
    final = collections.OrderedDict()   # key -> weight
    for code, syls, word, weight, ok, raw in rows:
        key = (code, syls, word)
        if ok:
            if key not in final:
                final[key] = weight
            else:
                final[key] = max(final[key], weight)

    stats = collections.Counter()
    dropped = []
    for code, syls, word, weight, ok, raw in rows:
        if ok:
            continue
        if len(word) > 1:
            # 多字词：syls 权威，code 按读音重写
            ss = syls.split(" ")
            new_code = "".join(sc(s) for s in ss)
            assert len(new_code) == 2 * len(word), (code, syls, word)
            key = (new_code, syls, word)
            stats["multi_fix_code"] += 1
        else:
            ch = word
            if (ch, code) in OVERRIDES:
                new_syls = OVERRIDES[(ch, code)]
                assert new_syls in code2syl[code], (ch, code, new_syls)
                key = (code, new_syls, word)
                stats["single_override"] += 1
            else:
                valid = [r for r in rd.get(ch, []) if r in code2syl[code]]
                if valid:
                    new_syls = valid[0]
                    key = (code, new_syls, word)
                    stats["single_unique" if len(valid) == 1 else "single_multi"] += 1
                elif syls in rd.get(ch, []):
                    # code 不是读音 → code 误编码，改回 sc(stored)
                    new_code = sc(syls)
                    assert new_code in code2syl, (code, syls, word)
                    key = (new_code, syls, word)
                    stats["single_code_miscode"] += 1
                elif rd.get(ch):
                    # 彻底损坏：code/syls 都不是读音 → 移到该字第一个读音
                    r0 = rd[ch][0]
                    new_code = sc(r0)
                    assert new_code in code2syl, (code, syls, word)
                    key = (new_code, r0, word)
                    stats["single_both_broken"] += 1
                else:
                    # 无读音可依（词典没有该字读音）：保留字，按 stored 读音归位（唯一线索），
                    # 仅当 stored 不是有效音节才丢弃。
                    new_code = sc(syls)
                    if new_code in code2syl:
                        key = (new_code, syls, word)
                        stats["single_no_reading"] += 1
                    else:
                        dropped.append((code, syls, word, weight))
                        stats["single_drop"] += 1
                        continue
        if key in final:
            final[key] = max(final[key], weight)
        else:
            final[key] = weight

    with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=os.path.dirname(args.out),
                                     delete=False, newline="") as tf:
        for (code, syls, word), weight in final.items():
            tf.write("%s\t%s\t%s\t%d\n" % (code, syls, word, weight))
        tmp = tf.name
    shutil.move(tmp, args.out)

    # 校验：全部一致
    bad = 0
    for line in open(args.out, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) < 4:
            continue
        code, syls, word = p[0], p[1], p[2]
        ss = syls.split(" ")
        if len(code) != 2 * len(word) or len(ss) != len(word) or \
                any(sc(ss[i]) != code[2 * i:2 * i + 2] for i in range(len(word))):
            bad += 1
    print("wrote", args.out, "rows", len(final))
    print("stats", dict(stats))
    print("dropped", len(dropped))
    for x in dropped[:20]:
        print("  drop", x)
    print("residual_bad_rows", bad)
    assert bad == 0, "仍有不一致行"


if __name__ == "__main__":
    main()
