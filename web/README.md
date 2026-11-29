# 晶格输入法 · 网页版原型

在浏览器里验证「九键双拼」引擎逻辑的网页版原型，与 Android 版（`../android`）
共用**同一份词库索引**，用于快速迭代引擎（码前缀兜底、部分音节、词频学习等），
验证通过后再移植回 Kotlin。

## 参考稿

- **workbuddy 链接**（B 版式九键 + qwerty SVG 源）：
  `https://a6b98b787d09300ec.app.workbuddy.host/?sharecode=72H5EPP2I3`
- 已存档 SVG：`reference/nine-key.svg`（九键，1080 宽像素级还原）、`reference/qwerty.svg`。
- 版式规格（自 SVG 提取）：候选行 5 个大字（首候选蓝）+ `>` 翻页；拼音列左灰容器；
  网格键数字小号**顶部居中** + 字母大号**底部居中**（键 1 = 分词）；功能列 ⌫/重输/0；
  底行 符 | 123 | 空格(麦克风图标) | 中/英 | 确认(蓝)；底部图标行（键盘/剪贴板）。
  Token：背景 `#EEEFF4` 白键 `#FFF` 灰键 `#DFE2E9` 蓝 `#1280FF` 主字 `#25272B` 角标 `#9E9EA6` 候选蓝 `#3C7BD9`。

## 运行

```bash
npm install          # typescript + vite + tailwind + onnxruntime-web（国内可用 npmmirror 镜像）
npm run build        # tsc 类型检查（noEmit）+ vite build → dist/（含 data/ 复制）
npm run gen:assoc     # 重新生成联想表 assoc.tsv（用共享 data/ 的 lm_step.ort 离线打分）
npm run dev           # vite dev（HMR）：http://localhost:8123/
npm run serve         # vite preview：http://localhost:8123/（构建产物 dist/）
# 打开 http://localhost:8123/（真机 http://<HOST_IP>:8123/）
```

- `npm run dev` = `vite`（HMR 开发服务器，监听 `::` 双栈 + 8123；`data/` 由 Vite 从项目根服务）。
  - 数据/模型变更：dev 直接生效；**词库变更**需重新 `npm run gen` → `version.json` 变 → URL `?v=` 变，
    浏览器自动拉新（不命中长缓存）。
- `npm run build` = `tsc && vite build`（tsc 类型检查严格 + Vite 打包 → `dist/`，closeBundle 复制 `data/` →
  `dist/data/`）；`npm run serve` = `vite preview` 预览产物。
- 大文件（`lexicon.tsv` 13MB、`lm_step.ort`、`ort-wasm*.wasm`）经 HTTP 缓存；Vite dev 下开发时改动即生效。
- `npm run typecheck` 仅 tsc 类型检查（strict，禁 `as`/`any`/非空断言，用类型守卫 + 边界检查）。
- 数据 `data/lexicon.tsv`（扁平 TSV：`码\t音节\t词\t词频` 每行一条，188,720 码 / 404,677 词；
  音节列 = 词读音，候选按已选音节过滤/读音用）、`data/syllables.json`（三个原始量：
  `initials` 声母→数字、`finals` 韵母→数字、`syllables` 411 有效音节数组；`sylToCode`/
  `codeToSyl`/`keyHints`/`digitInitials` 均由 `scheme.ts` 加载时推导——改键位只改原始量，
  派生结构不会漂移）
  `data/lexicon.tsv` / `data/syllables.json` / `data/assoc.tsv` 为共享真源（`../data`，web 运行时经
  `data/` 读）；`data/version.json`（词库版本号）由 `tools/gen_assoc.ts` 生成。
  `data/assoc.tsv`（`上词\t下一词1\t…`，上屏后联想用）由 `tools/gen_assoc.ts`
  用 `data/rerank/lm_step.ort` 离线打分生成（`npm run gen:assoc`，默认 top 1000 上词 × 6 个；
  缺 rerank 模型时跳过，不影响词库/音节生成）；
  `version.json` 同时纳入它的 hash，改联想表后自动失效长缓存。

> 真机 Chrome 踩坑：域名若被 Chrome 按站点记忆了「放大 N 倍/桌面版」状态，布局会错乱
> （`dpr>5`/`innerWidth<300`）。状态栏会显示 ⚠️ 提示；地址栏缩放图标重置 100% 或清该站点数据即可。
> 页面侧已加 `maximum-scale=1, user-scalable=no` + `text-size-adjust:none`（防 font boosting）。

## 功能

- **九键输入**（米旮旯3）：数字键 1-9 + 角标 ABC…；候选行点击上屏。
- **码前缀兜底（B 行为）**：精确码命中（如 `35` → 放 但 产…）不掺前缀；
  无精确命中（如 `644` → ni/mi + h/g/r）收集所有以该码开头的码的词，
  按 `ln(1+词频) + 0.5·ln(1+用户词频)` 排序。
- **拼音列**：部分音节反查（`644` → `mi'g mi'h mi'r…`，T9 歧义如实列出）。
- **符 / 123 面板**：3×3 键格按模式重建（标点 4 页可翻页 + 数字 1-9），
  功能列 返回/⌫/翻页(或 0)；激活按钮高亮。
- **中英切换**：`ascii` 态数字直上屏输入框。
- **用户词频学习**：上屏词频 +1，localStorage 持久化（`lattice.user.counts`）。
- **上屏后联想**：上屏一个纯汉字词后，候选条显示该词的常见下一词（离线 `data/assoc.tsv`，
  点词直接上屏并链式联想；`×` 收起回工具条）。联想状态在九键内维护，切到其他键盘即清空
  （九键重挂载后重新开始）；无联想数据时静默回退到原工具条。
- **键位声母/韵母小字提示**：底部图标行「声韵」开关（默认关，localStorage `lattice.keyHints` 持久化）；
  开时字母格数字下显示该键声母行+韵母行（如 `6` → `m n` / `in iong o ui uo`，替换原 ABC 字母角标），
  功能列 `0` 键标 `ei u v`。数据 = `syllables.json` 原始量推导的 `keyHints`（scheme 内置）。

## 架构

```
src/
  scheme.ts   音节 ↔ 码 + 部分音节反查（partialDisplay）
  composer.ts 音节选择状态机（El[] sum type + 动作栈退格：
              digit/confirmDigit/syl/semiSyl/confirmSyl/confirmChar）
  lexicon.ts  码 → 词+词频 索引 + 码前缀查找（prefixWords，有界 <1ms/击）
  decoder.ts  状态(El[]) → 候选（confirmSyl 参与推导 + 前缀兜底 + 词频学习）+ 拼音列
  engine.ts   输入引擎（Composer 驱动：key/pick/退格/上屏/清空 + 全 confirmChar 自动上屏）
  user.ts     用户词频（localStorage）
  assoc.ts    上屏联想表（data/assoc.tsv 加载 + 查表）
  guard.ts    类型守卫（isRecord）
  main.ts     UI（B 版式：拼音串顶栏 + 候选行 + 3×3 + 功能列 + 底部功能行 + 拼音列）
```

## 状态与消歧概念模型

### 三级歧义

音节码对应多个音节、音节又对应多个汉字（用户确认的概念模型）：

```
音节码 64 ──确认拼音──> 音节 ni ──确认汉字──> 汉字 你
   [mi/mie/ni/nie]      [你/尼/呢/泥/拟…]
```

| 动作 | 消除的歧义 | 状态元素 |
|---|---|---|
| **确认拼音**（左列点音节） | 码→音节（`64` 选 `ni`，消掉 mi/mie/nie） | `confirmSyl`（拼音已定、字/词未定） |
| **确认汉字**（点候选字） | 音节→汉字（`ni` 选 `你`，消掉 尼/呢/泥） | `confirmChar`（字已定） |
| **从音节直接确认汉字**（点候选词「你」/「你好」） | **一步消两个**（码→音节 + 音节→汉字） | 直接 `confirmChar` |

### 状态数组（`El[]`，确认度递增）

```ts
type El =
  | { kind: "digit"; d }                          // 待配对 / 无效尾 / 不完整尾数字（半个音节）
  | { kind: "confirmDigit"; d; init }             // 半个音节，声母已确认（左列点声母，如 6→n）
  | { kind: "syl"; code }                         // 未确认完整 2 位音节（2 位优先分组）
  | { kind: "semiSyl"; code; init }               // 完整 2 位码，声母已确认、音节未定（如 64+n→ni/nie）
  | { kind: "confirmSyl"; code; syl }             // 左列已选音节（消码→音节歧义，字未定）
  | { kind: "confirmChar"; code; syl; hanzi };    // 字已定（消音节→汉字歧义）
```

**不变式**：`confirmed(confirmSyl|confirmChar)` 码拼接 = 输入前缀；未确认段 = `[syl|semiSyl…, digit|confirmDigit…]`。
`confirmSyl` 只出现在「最后一个 confirmChar 之后」的 derive 段边界（参与词推导）。
`confirmDigit` 只在未确认段尾部（唯一的半个音节）；`semiSyl` 由 `confirmDigit+下一位` 合并而来。

### 声母 pin（消「码→首字母」歧义）

半个音节（单数字，如 `6`）对应多个声母（`6`→`m/n`，`2`→`a/b/c/e/o` 含零声母）。左列点声母即可 pin：

```
digit(6) --pinInit(n)--> confirmDigit(6,n) --key(4)--> semiSyl(64,n) --pick(ni)--> confirmSyl(64,ni)
```

- `pinInit`：`digit ↔ confirmDigit`（同 init 再点取消，换 init 改 pin），走动作栈快照退格。
- `confirmDigit` 收窄候选到该声母词（`6`+`n` → 有「你」无「米」）；合成 `semiSyl` 后左列只列该声母音节（`64`+`n` → `ni/nie`，无 `mi/mie`）。
- 推导侧：`confirmDigit`/`semiSyl` 的 `init` 约束对应音节槽首字母（`seq[i][0]===init`）。

### 词推导（`decoder.candidates`）

- **derive 段** = 最后一个 `confirmChar` 之后的所有元素（`confirmChar` 封口，derive 独立成词）。
- derive 开头可含连续 `confirmSyl` = **已选音节前缀**（参与推导，不封口）。
- derive 码 `rest` = 已确认码 + 未确认码。
- **候选按音节数分组**（用户规则）：`rest` 拆成 n 个音节槽（完整 2 位音节 + 可能的不完整尾），
  候选按 **k = n, n-1, …, 1** 分组，第 k 组 = **词码 = 前 k 个音节槽拼接**的词：
  - 槽 k **完整**（如 6447 的 47）→ 词码精确 = 前 k 槽拼接，**可确认**（有 syls，`pickWord`）
  - 尾槽**不完整**（如 644 的 4）→ 第 n 组 = **词码 = rest+后缀、恰好 n 音节**的词（直接上屏兜底，
    限量小；候选词长度 ≤ n，故 n 音节词码长 = 2n、后缀长 = 2n-rest.length，逐后缀枚举）
  - `6447` 选 `ni` → `[你好 你管 泥蒿 你搞…]`(k=2) + `[你 尼 拟…]`(k=1)，无 米糕/好
  - `64` 选 `ni` → ni 单字（k=1，无更长）；`644` → `[你好…(兜底), 你 米 尼…]`（你好仍居首）
  - **full/prefix 统一**为「可确认」（有 syls），无 kind 区分；仅「可确认 vs 直接上屏」
    （更长/儿化）由 syls 有无体现。每组上限 = limit 均分（保证短音节组也有词）。
- **槽级约束 `slotsMatch`**：逐槽过滤候选词音节序列——`confirmSyl` 槽要求 `seq[i]===syl`
  （如 `6447` 选 `ni` → 你好/你管… + 你/尼…），`confirmDigit`/`semiSyl` 槽要求 `seq[i][0]===init`
  （如 `64`+`n` → 只出 `ni/nie` 声母词）。

### 确认动作（`composer.pickWord`）

`pickWord(syls, hanzi)` 确认 derive 段前 `syls.length` 个元素（逐音节码段直接从 derive 元素读取，候选保证匹配）：
`confirmSyl` 补汉字转 `confirmChar`、`syl`/`semiSyl` 转 `confirmChar`。
**状态全为 `confirmChar` → 自动上屏**（`engine` 的 `setCommitSink` 回调）。

- 点 2 音节组「你好」→ 一次确认 `6447→ni,hao→你,好`（消 4 个歧义）
- 点 1 音节组「你」→ 一次确认 `64→ni→你`（消 2 个歧义），`47` 留待定

### 三种路径（`6447` 出「你好」）

| 路径 | 步骤 | 状态变化 |
|---|---|---|
| ① 分步 | 左列 `ni` → 点 `你` → 点 `好` | `[S64:ni s47]` → `[C64:ni:你 s47]` → 上屏「你好」 |
| ② 一步（2 音节组） | 直接点「你好」 | `[s64 s47]` → 上屏「你好」 |
| ③ 一步（1 音节组） | 直接点「你」，再点「好」 | `[s64 s47]` → `[C64:ni:你 s47]` → 上屏「你好」 |

> 候选区出现的任何词（你/你好/你管…），点它 = **从音节直接确认汉字**（一步消两歧义），
> 不需要先左列选音节；左列选音节是**可选**前置步骤（先消音节歧义，让候选收窄成该音节开头的词）。

## 音节选择交互（composer 状态机）

- **顶栏拼音串**：已确认字/音节**蓝色**（`confirmChar` 显示汉字、`confirmSyl` 显示拼音），
  未确认部分显示默认读音。如 `6447` 选 `ni` 后 → `ni'hao`。
- **左列可点选（音节）**：当前（首个未确认）完整音节码的歧义读音（如 `64` → `ni mi mie nie`），
  点选 = **选定该码的音节**（消歧），候选收窄成该音节开头的词；左列推进到下一音节歧义（`47` → `hao gao…`）。
- **左列可点选（声母）**：当前是半个音节（单数字，如 `6`）时，左列显示该数字的声母（`6` → `m n`），
  点选 = **确认声母**（`digit→confirmDigit`，消「码→首字母」歧义，再点同一声母取消）；
  候选收窄成该声母开头的词（`6`+`n` → 有「你」无「米」）；再按一位合成完整码成 `semiSyl`，
  左列只列该声母的音节（`64`+`n` → `ni nie`，无 `mi mie`）。
- **退格 = 撤销最后动作**（key、pick/pickWord 或 pinInit，动作栈快照）：打完 `64` 选 `ni` 再打 `4`，退格撤销 `4`；
  再退格撤销 `ni`。栈深 = 当前组合内动作数（有界，commit/clear 清空）。
- **候选按已选音节推导**（见上「状态与消歧概念模型」）：`confirmSyl` 参与推导——候选词以选定音节为前缀，
  词读音来自 `data/lexicon.tsv` 音节列（共享 `../data/lexicon.tsv`，404,677 词全覆盖）。
  例：`6447` 选 `ni` 后
  候选从 `[你好 迷幻 你管 米高 米糕]` 变为 `[你好 你管 泥蒿 你搞 拟好]`（mi 系全消失）。

## 浏览器 E2E（chrome-devtools MCP，均通过）

干净态（清 `lattice.user.counts` 后 reload）完整流程：

| 步骤 | 操作 | 结果 |
|---|---|---|
| 1 | 点 6 4 4 | 候选 200，**你好居首**，你哥 index=114（可见） |
| 2 | 点「你好」 | 上屏 `你好`，用户词=1 |
| 3 | 点「符」+「，」 | 上屏 `你好，` |
| 4 | 点「›」 | 翻页 → 「」『』《》【】～ |
| 5 | 点「返回」→「123」+「5」 | 上屏 `你好，5` |
| 6 | 点「中英」+「8」 | ascii 态直输 → `你好，58` |
| 7 | 点「⌫」 | 删尾 → `你好，5` |
| 8 | 点「英」回中文 + 3 5 | 候选 = 放 但 产 常 当 单 方 长 反 房 场 返（**与 Android 真机一致**） |
| 9 | 重输 + 6 4 4 7 + 左列点「ni」 | 候选 `[你好 你管 泥蒿 你搞 拟好]`（迷幻/米高/米糕 mi 系消失） |
| 10 | 左列点「hao」 | 顶栏 `ni'hao` 全蓝，候选只剩 ni'hao 词 |
| 11 | 「⌫」 | 撤销 hao → 顶栏 `ni'gao`，左列回 `[gao guan hao huan]` |
| 12 | 重输 + 6 + 左列点「n」 | `arr=[D6:n]`，候选有「你」无「米」（声母 pin） |
| 13 | 按 4 | `arr=[Y64:n]`（semiSyl），左列只列 `ni nie`（无 mi/mie） |
| 14 | 左列点「ni」 | `arr=[S64:ni]`，候选 你/尼/拟… |

## 已知限制 / 待办

- 拼音列显示 T9 歧义（`644` → mi 系在前），未做「ni 优先」的整句消歧。
- 候选 limit 200（`你哥` rank 115 可见）；候选行横向滚动。
- 未做整句 DP、llama rerank、剪贴板历史（与 Android 版同一批待办）。
