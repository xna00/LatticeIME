#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
gen_migala3_keys.py — 从 migala3.schema.yaml 的 speller.algebra 生成九键键位表。

用途：
  1. 把 54 条 xform/xlit 规则"翻译"成一张可读的 音节→数字码 键位表（mgl3_9.ini 风格）。
  2. 生成反查表（数字码→音节集），供层 A 引擎测试 A02 用。
  3. 校验移植正确性（与已知码对照：ni→64, fang→35 等）。

用法：
  python3 tools/gen_migala3_keys.py
  输出：tools/migala3_keys.ini（键位表） + tools/migala3_reverse.yaml（反查表）
"""
import re, sys, os

# 非「声母+韵母」可拼的鼻音/叹词音节（AOSP 416 表里的特殊项），不纳入方案。
# 这些音节的字已归位到 mu/en（见 migala3_layout.md「所有音节必须在声母+韵母范围内」）。
EXCLUDE_NASAL = {"m", "n", "ng", "hm", "hng"}

# 标准普通话音节表（取自 AOSP rawdict_utf16_65105_freq.txt，416 个）
SYLLABLES = [
    "a",
    "ai",
    "an",
    "ang",
    "ao",
    "ba",
    "bai",
    "ban",
    "bang",
    "bao",
    "bei",
    "ben",
    "beng",
    "bi",
    "bian",
    "biao",
    "bie",
    "bin",
    "bing",
    "bo",
    "bu",
    "ca",
    "cai",
    "can",
    "cang",
    "cao",
    "ce",
    "cen",
    "ceng",
    "cha",
    "chai",
    "chan",
    "chang",
    "chao",
    "che",
    "chen",
    "cheng",
    "chi",
    "chong",
    "chou",
    "chu",
    "chua",
    "chuai",
    "chuan",
    "chuang",
    "chui",
    "chun",
    "chuo",
    "ci",
    "cong",
    "cou",
    "cu",
    "cuan",
    "cui",
    "cun",
    "cuo",
    "da",
    "dai",
    "dan",
    "dang",
    "dao",
    "de",
    "dei",
    "den",
    "deng",
    "di",
    "dia",
    "dian",
    "diao",
    "die",
    "ding",
    "diu",
    "dong",
    "dou",
    "du",
    "duan",
    "dui",
    "dun",
    "duo",
    "e",
    "ei",
    "en",
    "eng",
    "er",
    "fa",
    "fan",
    "fang",
    "fei",
    "fen",
    "feng",
    "fiao",
    "fo",
    "fou",
    "fu",
    "ga",
    "gai",
    "gan",
    "gang",
    "gao",
    "ge",
    "gei",
    "gen",
    "geng",
    "gong",
    "gou",
    "gu",
    "gua",
    "guai",
    "guan",
    "guang",
    "gui",
    "gun",
    "guo",
    "ha",
    "hai",
    "han",
    "hang",
    "hao",
    "he",
    "hei",
    "hen",
    "heng",
    "hm",
    "hng",
    "hong",
    "hou",
    "hu",
    "hua",
    "huai",
    "huan",
    "huang",
    "hui",
    "hun",
    "huo",
    "ji",
    "jia",
    "jian",
    "jiang",
    "jiao",
    "jie",
    "jin",
    "jing",
    "jiong",
    "jiu",
    "ju",
    "juan",
    "jue",
    "jun",
    "ka",
    "kai",
    "kan",
    "kang",
    "kao",
    "ke",
    "kei",
    "ken",
    "keng",
    "kong",
    "kou",
    "ku",
    "kua",
    "kuai",
    "kuan",
    "kuang",
    "kui",
    "kun",
    "kuo",
    "la",
    "lai",
    "lan",
    "lang",
    "lao",
    "le",
    "lei",
    "leng",
    "li",
    "lia",
    "lian",
    "liang",
    "liao",
    "lie",
    "lin",
    "ling",
    "liu",
    "lo",
    "long",
    "lou",
    "lu",
    "luan",
    "lue",
    "lun",
    "luo",
    "lv",
    "m",
    "ma",
    "mai",
    "man",
    "mang",
    "mao",
    "me",
    "mei",
    "men",
    "meng",
    "mi",
    "mian",
    "miao",
    "mie",
    "min",
    "ming",
    "miu",
    "mo",
    "mou",
    "mu",
    "n",
    "na",
    "nai",
    "nan",
    "nang",
    "nao",
    "ne",
    "nei",
    "nen",
    "neng",
    "ng",
    "ni",
    "nian",
    "niang",
    "niao",
    "nie",
    "nin",
    "ning",
    "niu",
    "nong",
    "nou",
    "nu",
    "nuan",
    "nue",
    "nuo",
    "nv",
    "o",
    "ou",
    "pa",
    "pai",
    "pan",
    "pang",
    "pao",
    "pei",
    "pen",
    "peng",
    "pi",
    "pian",
    "piao",
    "pie",
    "pin",
    "ping",
    "po",
    "pou",
    "pu",
    "qi",
    "qia",
    "qian",
    "qiang",
    "qiao",
    "qie",
    "qin",
    "qing",
    "qiong",
    "qiu",
    "qu",
    "quan",
    "que",
    "qun",
    "ran",
    "rang",
    "rao",
    "re",
    "ren",
    "reng",
    "ri",
    "rong",
    "rou",
    "ru",
    "ruan",
    "rui",
    "run",
    "ruo",
    "sa",
    "sai",
    "san",
    "sang",
    "sao",
    "se",
    "sen",
    "seng",
    "sha",
    "shai",
    "shan",
    "shang",
    "shao",
    "she",
    "shei",
    "shen",
    "sheng",
    "shi",
    "shou",
    "shu",
    "shua",
    "shuai",
    "shuan",
    "shuang",
    "shui",
    "shun",
    "shuo",
    "si",
    "song",
    "sou",
    "su",
    "suan",
    "sui",
    "sun",
    "suo",
    "ta",
    "tai",
    "tan",
    "tang",
    "tao",
    "te",
    "tei",
    "teng",
    "ti",
    "tian",
    "tiao",
    "tie",
    "ting",
    "tong",
    "tou",
    "tu",
    "tuan",
    "tui",
    "tun",
    "tuo",
    "wa",
    "wai",
    "wan",
    "wang",
    "wei",
    "wen",
    "weng",
    "wo",
    "wu",
    "xi",
    "xia",
    "xian",
    "xiang",
    "xiao",
    "xie",
    "xin",
    "xing",
    "xiong",
    "xiu",
    "xu",
    "xuan",
    "xue",
    "xun",
    "ya",
    "yan",
    "yang",
    "yao",
    "ye",
    "yi",
    "yin",
    "ying",
    "yo",
    "yong",
    "you",
    "yu",
    "yuan",
    "yue",
    "yun",
    "za",
    "zai",
    "zan",
    "zang",
    "zao",
    "ze",
    "zei",
    "zen",
    "zeng",
    "zha",
    "zhai",
    "zhan",
    "zhang",
    "zhao",
    "zhe",
    "zhei",
    "zhen",
    "zheng",
    "zhi",
    "zhong",
    "zhou",
    "zhu",
    "zhua",
    "zhuai",
    "zhuan",
    "zhuang",
    "zhui",
    "zhun",
    "zhuo",
    "zi",
    "zong",
    "zou",
    "zu",
    "zuan",
    "zui",
    "zun",
    "zuo",

]

SCHEMA = os.path.join(os.path.dirname(__file__), '..', 'app/src/main/assets/rime/migala3.schema.yaml')

# ---------- 极简 rime algebra 引擎（xlit / xform / erase） ----------
def parse_algebra(rules):
    """解析 ['xform/a/b/', 'xlit/a/b/', 'erase/a/'] -> 规则对象列表"""
    parsed = []
    for r in rules:
        r = r.strip()
        m = re.match(r'^(xlit|xform|erase)/(.*)$', r)
        if not m:
            raise ValueError("无法解析规则: %r" % r)
        kind, rest = m.group(1), m.group(2)
        if not rest.endswith('/'):
            raise ValueError("规则不以 / 结尾: %r" % r)
        rest = rest[:-1]
        if kind == 'erase':
            parsed.append((kind, rest, ''))
        else:
            if '/' not in rest:
                raise ValueError("xlit/xform 需两段: %r" % r)
            a, b = rest.split('/', 1)
            parsed.append((kind, a, b))
    return parsed

def apply_algebra(parsed, s):
    """按顺序应用规则到字符串 s（rime algebra 语义：整串匹配/替换）"""
    for kind, a, b in parsed:
        if kind == 'erase':
            s = re.sub(a, '', s)
        elif kind == 'xlit':
            s = s.translate(str.maketrans(a, b))
        elif kind == 'xform':
            # rime 用 $1 反向引用，Python 用 \1；转换
            repl = re.sub(r'\$(\d)', r'\\\1', b)
            s = re.sub(a, repl, s)
    return s

# ---------- 从 schema 读 algebra ----------
def load_algebra(path=SCHEMA):
    with open(path, encoding='utf-8') as f:
        text = f.read()
    m = re.search(r'^speller:\s*\n(.*?)(?=^\S|\Z)', text, re.S | re.M)
    if not m:
        raise RuntimeError("找不到 speller 段")
    rules = re.findall(r'^\s*-\s*([^\s#]+)', m.group(1), re.M)
    return [r for r in rules if re.match(r'^(xlit|xform|erase)/', r)]

# ---------- 生成键位表 ----------
def main():
    rules = load_algebra()
    parsed = parse_algebra(rules)
    print("加载 %d 条 algebra 规则" % len(parsed))

    syl2code = {}
    for syl in SYLLABLES:
        if syl in EXCLUDE_NASAL:
            continue
        code = apply_algebra(parsed, syl)
        if code and not code.startswith('x'):
            syl2code[syl] = code

    known = {'ni':'64','mi':'64','fang':'35','dan':'35','hao':'47',
             'wo':'96','men':'63','zhong':'81','guo':'46','ga':'42','la':'52'}
    print("=== 校验（与已知码对照）===")
    ok = True
    for s, expect in known.items():
        got = syl2code.get(s, '?')
        mark = 'OK ' if got == expect else 'XX '
        if got != expect: ok = False
        print("  %s %-6s -> %s (期望 %s)" % (mark, s, got, expect))

    rev = {}
    for s, c in syl2code.items():
        rev.setdefault(c, []).append(s)

    out_dir = os.path.dirname(os.path.abspath(__file__))
    ini = os.path.join(out_dir, 'migala3_keys.ini')
    with open(ini, 'w', encoding='utf-8') as f:
        f.write("# 米旮旯3 九键键位表（自动生成，勿手改）\n")
        f.write("# 格式：音节=数字码（每音节2键）\n")
        for s in sorted(syl2code):
            f.write("%s=%s\n" % (s, syl2code[s]))
    print("\n键位表已写: %s (%d 音节)" % (ini, len(syl2code)))

    revy = os.path.join(out_dir, 'migala3_reverse.yaml')
    with open(revy, 'w', encoding='utf-8') as f:
        f.write("# 数字码->音节集（反查，A02 测试数据源）\n")
        for c in sorted(rev):
            f.write("%s: %s\n" % (c, ','.join(sorted(rev[c]))))
    print("反查表已写: %s (%d 个码)" % (revy, len(rev)))

    if not ok:
        sys.exit(1)
    print("\n全部校验通过")

if __name__ == '__main__':
    main()
