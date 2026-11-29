# 米旮旯3 九键方案记录

> 用户方案存档（2026-11）。键位概览 + 声母表 + 韵母表。
> 与现有实现 `migala3_keys.ini`（自动生成自 `migala3.schema.yaml`）核对结果见文末。

## 键位概览（9 键 + 0 键）

> ⚠️ 初版概览注释与声母表矛盾（p/m/t/w/x/y 键位写错），此处为按声母表+韵母表
> 推导的正确版（与现有实现 `migala3_keys.ini` 一致）。

```
1  —            ong,ou,ing
2  b,c,零声母    iang,ai
3  ch,d,f       ue,er,en
4  r,g,h,j      ia,uang,ie
5  j,k,l        ang,an
6  m,n          in,uo,iong,ui
7  p,q,s        ao,uan
8  sh,t,zh      un,iu,eng
9  w,x,y,z      ian,ua,uai,iao
0  —            ü,u,ei
```

## 声母

```
c=2   d=3   b=2   f=3   g=4   h=4   ch=3   j=5   k=5   l=5
m=6   n=6   零声母=2   p=7   q=7   r=4   s=7   t=8   sh=8   zh=8
w=9   x=9   y=9   z=9
```

## 韵母

```
uang=4   iang=2   iong=6   ang=5   eng=8   ian=9   iao=9
ing=1    ong=1    uai=9   uan=7   ai=2    an=5    ao=7
ei=0     en=3     er=3    ua=9    ie=4    in=6    iu=8
ou=1     ia=4     ue=3    ui=6    un=8    uo=6
a=2      e=3      i=4     o=6     u=0     v=0
```

## 与现有实现的差异：已采纳 iong=6

原实现 `iong=41`（2 位韵母码，经 `[oi]ng$/Y/` 规则先把 iong 结尾 ong 吃掉成
`iY`=41），导致 jiong=541/qiong=741/xiong=941 是 3 位码。2026-11 已按用户
方案采纳 `iong=6`（`iong$/M/` 规则移到 `[oi]ng$` 之前）：

| 音节 | 原实现 | 现实现（用户方案） |
|---|---|---|
| jiong | 541 | **56**（j=5 + iong=6） |
| qiong | 741 | **76**（q=7 + iong=6） |
| xiong | 941 | **96**（x=9 + iong=6） |
| jin | 56 | 56（与 jiong 同码歧义，九键正常） |

所有音节均 2 位码（除特殊 `hng=464`、`hm=46`、`m/n=6`、`ng=64`）。
`56` 音节集 = jin/jiong/kui/kuo/lin/lo/luo，靠候选/左列消歧区分。

## 原则：所有音节必须在 声母+韵母 范围内（2026-11 采纳）

用户要求：**416 个音节里每一个都必须能用方案的 声母+韵母 拼出**，不能有
"拼不出来"的特殊音节（鼻音/叹词）。

### 拼不出来的 5 个鼻音音节 → 归位处理

| 音节 | 码 | 原字 | 归位 |
|---|---|---|---|
| m | 6 | 呒(ḿ)、呣(m̀/ḿ) | → **mu(60)** |
| n | 6 | 嗯(ǹ/ń/ň)、㕶(ň)、𠮾(ǹ) | → **en(23)** |
| ng | 64 | 嗯(ng) | → **en(23)** |
| hm | 46 | 呣(hm 音) | → **mu(60)** |
| hng | 464 | 哼(叹词) | 无字，空码 |

统一规则：**m 音→mu、n/ng 音→en**（声母+韵母可拼）。改 `zi.dict.yaml` 拼音列
（保留正常读音：呒的 fǔ 保留在 fu；呣的 móu 音也并入 mu 由用户拍板）。

### 归位后状态

- 5 个鼻音音节 m/n/ng/hm/hng 从**音节表**移除（gen_migala3_keys.py 的
  `EXCLUDE_NASAL` 过滤；`data/syllables.json` 同）→ 411 音节，
  `6` 左列不再显示 m/n（只剩前缀候选），码 6/464 空码
- 所有有字的音节均可用 声母+韵母 拼出，全部 2 位码（无 1/3 位码）
- 生僻字（呣/呒/㕶/𠮾，freq=1）在码 60/23 被**词库 top-64 截断**挤出候选
  （码 60/23 各有 64 词）——词库既有行为，非归位失败；嗯（freq 898）保留
- **修复**：web `lexicon.prefixWords` 潜伏 bug——码表按 pack 序（长度组
  [8,10,12,14,2,4,6]），原二分用 `len+1` 找上界，len=4 时 len+1=5 不存在→回退
  `codes.length` 把 len-6 块混进二分范围，跨长度字典序交错致漏词（如 644 的
  你好）。改为按 lengthStart 的 start 下标升序遍历块、用下一块 start 作上界。
- web 数据 version：`577e7dcca2b7`（归位 + 移除鼻音音节 + prefixWords 修复）

