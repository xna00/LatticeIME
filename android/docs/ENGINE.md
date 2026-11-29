# 引擎设计（现状）

> 状态：**Compose 全量复刻**（web 九键双拼 → Android lattice），**纯 Kotlin**，零 native（librime 已废弃）。
> 数据（词库/音节/联想/AI 重排模型）以 **web `data/` 为唯一源**，构建时复制进 `assets/`。
> UI 按参考稿 B 版式（候选行 + 3×3 字母键 + 左侧拼音列 + 右功能列 + 底行）。

## 架构

```
app/src/main/java/com/xna/lattice/
  core/                           # 纯 Kotlin 引擎（无 Android 依赖，JVM 可测）
    Composer.kt                   # 音节选择状态机（El 转移）
    Decoder.kt                    # 状态 → 候选（按音节数分组 + slotsMatch 过滤）
    Engine.kt                     # 不可变引擎值（elts + 派生 cands + userCounts）
    Scheme.kt                     # 音节↔码 / keyHints（syllables.json 三原始量推导）
    Lexicon.kt                    # 词库 TSV 解析（码\t音节\t词\t词频）
    Assoc.kt                      # 上屏联想表（assoc.tsv）
    User.kt                       # 用户词频（不可变 Map + bump）
    Rerank.kt                     # AI 重排纯逻辑（contextInputs/stepInputs/computeRerankOrder）
    Reranker.kt                   # onnxruntime 张量封装（lm_step.ort）+ 单例 holder
  ui/
    NineKeyController.kt          # 九键状态闭环（引擎动作/撤销栈/上屏/联想/重排）
    NineKeyKeyboard.kt            # 九键 Compose 组件树
    AltKeyboards.kt               # QWERTY / 数字 / 符号 三面板
    Helpers.kt                    # 展示纯函数（displayCands/slotCount/statusText/restDisplay）
    Const.kt                      # 设计 token / 键位标签 / 符号分类
    Deps.kt                       # assets 加载 + LatticeImeRoot（面板切换 + 状态发布）
  LatticeImeService.kt            # IME 宿主（InputConnection 转发 + contextText 上文）
  MainActivity.kt                 # app 启动页（引导 + 测试输入框 + 状态栏 + 清用户词）
  ImeStatusBus.kt                 # 进程内状态总线（状态栏文本 / 重置用户词信号）
```

## 数据（共享真源）

| 数据 | 真源（`../data`） | lattice 用途 |
|---|---|---|
| `lexicon.tsv` | `LatticeIME/data/` | 词库（码/音节/词/词频），`core/Lexicon` |
| `syllables.json` | `LatticeIME/data/` | 音节表（initials/finals/syllables 三原始量）→ `Scheme` |
| `assoc.tsv` | `LatticeIME/data/` | 上屏联想（上词→下一词） |
| `lm_step.ort` + `model.json` + `vocab.json` | `LatticeIME/data/rerank/` | AI 重排（8M 字级 LM，逐键词级候选重排） |

构建经 `sourceSets.main.assets.srcDir("../../data")` 原地打包进 APK（AGP 多 assets 源目录）。
`tools/` 的 `migala3_keys.ini` 等是键位**参考存档**（运行时源是 `syllables.json` 推导，见 `tools/README.md`）。

## 九键交互

- **候选**：decoder 按「音节数 k = n, n-1, …, 1」逐级分组，词码 = derive 前 k 个音节槽拼接；
  有已定槽（ConfirmSyl/ConfirmDigit）按 `slotsMatch` 逐槽过滤。
- **上屏**：`pickWord` 全确认 → 自动上屏；点候选字/词 → commit。空格 = 首候选（重排时按重排首位）。
- **确认键**：提交原始拼音串 `pinyinRaw`（无分隔符，6447→`nihao`）。
- **退格**：组合级撤销（外部快照栈，长按连续删）；空栈 → 删已上屏字符。
- **0/1 键**：缓冲区空时直接上屏。
- **联想**：纯汉字上屏后由 `assoc.tsv` 推导，点词链式联想。
- **用户词**：上屏计数（`UserCounts`），SharedPreferences 持久化；候选排序含 `USER_W·ln(1+频)`。
- **面板切换**：符/123/中英 → 符号/数字/QWERTY 三面板（`AltKeyboards`）。
- **状态栏**：九键引擎状态经 `ImeStatusBus` 发布到 **app**（`MainActivity` 顶部，web 顶栏 status 线）；
  仅九键显示，离开九键/键盘收起清空。`editor` 恒 `(空)`（IME 不跟踪编辑框）。

## AI 重排（逐键词级）

- 模型 = `lm_step.ort`（msime pinyin-ime-keystroke-reranker-8M，Apache-2.0），onnxruntime-android 1.32。
- 逻辑移植自 `web/src/reranker.ts`：`contextInputs`（已上屏上文 → 空缓存）+ `stepInputs`（候选词逐键）
  + 两次 `session.run` → 候选分数（越高越顺），`computeRerankOrder` 挑最佳移到首位。
- **上文** = `InputConnection.getTextBeforeCursor(64)`（`NineKeyHost.contextText()`）。
- **门控**：③ 空上文不重排（BOS 先验未校准常用字）；① 只比较「覆盖整个输入」的候选
  （音节数 = 总槽位 n）；② 首位是用户词不重排（尊重既有选择）。
- **状态**：模块级单例加载（loading/ready/failed）；状态栏显示 `重排=ready/loading/failed`；
  AI 按钮（空态工具条）开关；重排结果异步返回，候选集已变则丢弃（过期 key 检查）。
- 重排生效时：候选按 `displayCands` 渲染、点击映射真实索引、空格/确认拼音/顶栏读音按重排首位。

## 测试

- **JVM 单测**（`testDebugUnitTest`，90 例）：core 各模块 + ui 层（controller/helpers），
  读 assets 真实数据；`RerankerScoreTest` 用 onnxruntime（JVM）加载真模型打真分（上文影响得分/顺序）。
- **真机 E2E**（`test/e2e.sh`，B01-B09）：UI 观测（app 状态栏 statusText + uiautomator EditText），
  自愈式（蓝色确认键定位 + 坐标推算）；B09 验证 AI 重排（模型就绪 + 空上文原序 vs 上文重排）。

## 决策

- **D1 不做简拼（保留）**：双拼 2 键/音节，简拼歧义爆炸（两字词简拼码上千候选）且破坏排序兜底。
  索引只存完整双拼码；「一键出声母」只做显式手势，不进主码流。
- **D3 整句暂缓**：`dp` 最优切分 + unigram/bigram 后续评估；不引入重型 LM 进内核。
- **D4 AI 重排**：onxx 作为可插拔最外层（`core/Reranker`），不硬绑内核；模型加载失败降级（原序）。
- **状态栏移 app**：非输入法（IME 窗口 UI 自绘，状态线放 app 更接近 web 蓝本）。

## 与 web 的关系

web（`web/`）是蓝本与数据源；android（`android/`）逐模块移植（composer/decoder/engine/scheme/lexicon/
assoc/user/reranker + UI helpers/const），行为语义保持一致（候选顺序/上屏/联想/撤销/重排）。
引擎逻辑以 web 测试为准（JVM 单测对齐 web `test/`）；数据（词库/音节/联想/重排模型）以
web `data/` 为唯一源。
