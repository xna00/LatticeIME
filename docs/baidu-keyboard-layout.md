# 百度输入法键布局逆向记录

> 目的：为让晶格（LatticeIME）英文 QWERTY 键盘的键尺寸/间隙节奏对齐百度输入法，
> 逆向分析了百度 APK（`com.baidu.input_mi`）的布局代码与资源，记录方法论与结论。
> 逆向时间：2026-11-30。设备：小米 11 Ultra（mars），Android 16 / SDK 36，密度 3.5x。

## 1. 为什么逆向

用户观察：百度 26 键具备标准 QWERTY 阶梯错位（z 对齐 s、s 落在 w/e 中线），且键的**间隙节奏**是
「横向挤、纵向空」。晶格当时是均匀间隙（8dp）、无错位，需对齐百度。

先做了像素级对比（截图 + 垂直/水平投影测键），再逆向代码确认机制。

## 2. 逆向工具链

直连 `github.com` release 下载大文件会被截断（apktool.jar / jadx.zip 均损坏）。用
**ghproxy 镜像**（`https://gh-proxy.com/https://github.com/...`）下载成功。

```bash
# 拉 APK（设备路径来自 pm path）
adb pull "/data/app/~~.../com.baidu.input_mi-.../base.apk" base.apk   # 88MB
# 反编译代码（jadx-1.5.0-all.jar，需 java 17；输出 26855 个 .java）
java -jar jadx/bin/jadx --no-res -d jadx_out base.apk
# 解码资源（apktool 2.9.3；资源文件名被混淆，apktool 恢复原名）
java -jar apktool.jar d -f -o decoded base.apk
```

运行环境：本机无 java/逆向工具，用既有容器镜像跑（`podman run ... lattice-build`，含 JDK17）。

## 3. 键布局机制（核心结论）

百度键盘为**自绘单 View**（`com.android.inputmethod.keyboard` 包，AOSP 风格，Canvas 绘制），
accessibility 无单键节点。键尺寸用**弹性分数（fraction）布局**：间隙/行高是键盘尺寸的百分比，随设备自适应。

### 3.1 代码路径（`jadx_out/sources/com/android/inputmethod/keyboard/internal/KeyboardBuilder.java`）

```java
// 键盘键区初始化（约 700-750 行）
kp2.mHorizontalGap = (int) obtainStyledAttributes.getFraction(
        getResourceIndex(kp2.mId, KeyboardGap.HORIZONTAL), i13, i13, 0.0f);   // i13 = 键盘宽
kp2.mVerticalGap = (int) obtainStyledAttributes.getFraction(
        getResourceIndex(kp2.mId, KeyboardGap.VERTICAL), i12, i12, 0.0f);     // i12 = 键盘高
kp2.mDefaultRowHeight = Math.round(ResourceUtils.getDimensionOrFraction(
        obtainStyledAttributes, R.styleable.Keyboard_rowHeight, ...));
```

- `getResourceIndex(id, KeyboardGap)`（约 274 行）：映射间隙到 styleable 属性——
  `HORIZONTAL → R.styleable.Keyboard_horizontalGap`（数字行时 `horizontalGapWithNumber`），
  `VERTICAL → R.styleable.Keyboard_verticalGap`（`verticalGapWithNumber`）。
- `KeyboardGap` 枚举：`LEFT, TOP, RIGHT, BOTTOM, HORIZONTAL, VERTICAL`。
- **横向间隙基准 = 键盘宽，纵向间隙基准 = 键盘高**——横纵用不同基准，所以横纵间隙不同（横挤纵空）。
- 行高/键高 = `rowHeight`（`dimension|fraction` 属性）。

### 3.2 实际分数值（`decoded/res/values/fractions.xml` + `styles.xml` 主题 `R.style.Keyboard`）

```xml
<fraction name="config_simeji_key_horizontal_gap">1.3888001%p</fraction>   <!-- × 键盘宽 -->
<fraction name="config_simeji_key_vertical_gap">4.3200016%p</fraction>     <!-- × 键盘高 -->
<fraction name="config_simeji_keyboard_row_height">25.0%p</fraction>       <!-- 行高/键高 -->
```

`styles.xml` 主题把 `horizontalGap` / `verticalGap` / `rowHeight` 属性指到上述分数资源。

### 3.3 纵向间隙的决定链（键盘高本身是动态的）

纵向 = `4.32% × 键盘高`（`mVerticalGap = getFraction(VERTICAL, mHeight, mHeight, 0)`，
`mHeight = keyboardId.mHeight = params.mKeyboardHeight`）。**键盘高不是固定值**，由
`InputViewSizeUtil.computeInputViewSize`（`com/baidu/simeji/inputview/InputViewSizeUtil.java`，约 540-630 行）按屏算：

```java
mInputHeightPortraitDefault = min(屏宽,屏高) × PORT_RATIO[0];   // 输入区高
CANDIDATE_HEIGHT            = max(屏宽,屏高) × ~0.0594;          // 候选区高
KEYBOARD_HEIGHT             = mInputHeightPortrait − CANDIDATE_HEIGHT;  // 键盘高
// 用户可拖动改高：KEY_KEYBOARD_INPUT_HEIGHT_PORTRAIT（覆盖 mInputHeightPortrait）
```

- `PORT_RATIO` 按分辨率档取：高分辨率（如 mars）走 `getDynamicRatio` → `{0.7333, 0.8333, 0.5944, 0.1225}`；
  低分辨率/默认档 `DEFAULT_PORT_KEYBOARD_HEIGHT_RATIO = {0.3896, 0.4427, 0.315798, 0.059375}`。
  另受 A/B（`getPortKeyboardHeight()`）、数字行 `NUMBER_ROW_KEYBOARD_RADIO`、悬浮模式 `FLOAT_KEYBOARD_HEIGHT` 影响。
- 纵隙基准 `mHeight` **动态**（随屏高/设置），故纵向间隙 = `4.32% × (屏比例×屏尺寸 − 候选区高)`，也动态。

mars 核对：`1440×0.7333 − 3200×0.0594 ≈ 866px` → `4.32%×866 ≈ 37px` ≈ 实测 36px ✓。

**对晶格的意义**：晶格键盘高固定（`KB_TOTAL_H_DP`），套同一 4.32% 会因键盘更高而把纵隙放大
（`4.32%×300dp = 12.96dp = 45px` ≠ 百度 36px）。要匹配百度视觉应取**实测绝对值**（10dp）而非百分比；
横隙则因宽度动态、用 % 等比（`1.3888%×宽`）。

### 3.4 候选栏（百度有，且动态）

百度**有候选栏**（前文 3.3 的 `CANDIDATE_HEIGHT` 即其高度）：

```java
// InputViewSizeUtil.computeInputViewSize：
CANDIDATE_HEIGHT = max(屏宽,屏高) × DEFAULT_PORT_KEYBOARD_HEIGHT_RATIO[3];  // ≈ 屏长边 × 0.0594
// 或 A/B 变体 _AB[3]=0.055375；悬浮模式 FLOAT_CANDIDATE_HEIGHT
```

mars：`3200 × 0.0594 ≈ 190px ≈ 54dp`，**动态**（随屏长边缩放）。候选词即在此栏**点按上屏**。

### 3.5 九键（数字键盘）间隙——与字母不同

`KeyboardBuilder.getResourceIndex` 按键盘类型分派间隙（约 331-354 行）：

```java
case HORIZONTAL: 字母 → horizontalGap(WithNumber)  // 1.3888%
                 数字 → digitalKeyboardHorizontalGap  // 1.6667%
case VERTICAL:   字母 → verticalGap(WithNumber)    // 4.32%
                 数字 → digitalKeyboardVerticalGap    // 2.3649%
```

`isAlphabetAndSymbolsKeyboard()` 为 false 的**数字/九键键盘**用另一套分数（`fractions.xml`，均为 `%`，基准仍=宽/高）：

| 键盘 | 横隙分数 | 纵隙分数 |
|---|---|---|
| 字母 QWERTY | `1.3888% × 宽` | `4.32% × 高` |
| 数字/九键 | `1.6667% × 宽` | `2.3649% × 高` |

**实测（mars 1440px）**：

| 键盘 | 横隙 | 纵隙 | 节奏 |
|---|---|---|---|
| QWERTY | 17px | 36px | 横挤纵空 |
| 九键 | **17px** | **20px** | **近均匀**（差 3px） |

即九键（数字键盘）H/V 间隙接近相等（`1.6667%×宽≈17px`、`2.3649%×高≈20px`），**不同于** QWERTY 的「横挤纵空」。
九键键高 191px、键宽 301px。

### 3.6 键图标（百度 PNG drawable，直接复用）

百度键图标不是 Canvas/矢量，而是**主题皮肤 PNG**。规范名（`ThemeConfigurations.Icon.NAME_*`）如
`shift_key`/`delete_key`/`space_key` 等，经主题配置解析到具体 drawable。默认皮肤图标 `skin_default_keyboard_icon_*`
全是 **1×1 占位**（空），实际渲染用的是 `db_sym_keyboard_*` 与 `ic_input_voice_t` 等真实 PNG：

| 键 | 百度 drawable | 实际形状 | 主色 |
|---|---|---|---|
| shift off | `db_sym_keyboard_shift.png` | 空心↑ + 底杠 + 两短竖脚 | #8898B0 |
| shift once/lock | `db_sym_keyboard_shift2.png` | 实心↑ + 底杠 | #8898B0（渲染 tint） |
| 退格 | `db_sym_keyboard_delete.png` | 圆角左指五边形 + 内 ×（空心） | #8898B0 |
| 空格/语音 | `ic_input_voice_t.png` | 深色麦克风 + 浅灰圆角括弧 | 黑 + 半透明灰 |
| 回车 | `db_sym_keyboard_done.png` | 弯箭头 ↩（右上→下→左下） | #8898B0（蓝底键 tint 白） |
| 切换输入法 | `intl_keymap_select_icon_earth.png` | 实心经纬地球 | 灰 |

实测 PNG 主色（非透明像素众数）：`db_sym_*` 均为 `#8898B0`（蓝灰）；`ic_input_voice_t` 黑（alpha 全 255，
括弧为半透明灰）；`intl_keymap_select_icon_earth` 灰。alpha 基本全 255，无需 tint，原样复用即可。

**实测渲染**（百度 QWERTY 实拍）：shift off=灰空心↑、退格=圆角五边形×、空格=麦+括弧、回车=蓝底白弯箭头↩、
导航栏 ⌄ 收起、无独立地球（地球仅语言/键位切换处）。

### 3.7 空态工具条（九键功能条）——图标集

九键中文**空态**（无候选）时，候选栏位置显示一条功能工具条（有候选时被候选行替换，见 3.4）。
实拍（mars 1440px）：7 个图标 `SpaceBetween` 横排，图标中心距 ≈198px（56.5dp）、左右边距 ≈36dp、
图标 ≈73px（20.8dp）、主色 **#5C5C5C**：

| # | 形状 | 判定 |
|---|---|---|
| 1 | 2×2 圆角空心方块 | 更多/工具箱 |
| 2 | 8 实心方点 + 圆角底杠 | 键盘（布局切换） |
| 3 | 笑脸 | 表情 |
| 4 | ⟨I⟩（带尖括号 I） | 光标/编辑 |
| 5 | 麦克风 | 语音 |
| 6 | 耳形 | 朗读 |
| 7 | ⌄ | 收起键盘 |

- 第 3/5/6/7 图标在 APK 有同形 PNG（`drawable-xhdpi/icon_hard_keyboard_emotion.png`、
  `drawable-xhdpi/icon_hard_keyboard_voice.png`、`drawable/icon_ai_cand_entrance.png`、
  `drawable-xhdpi/language_changed_arrow_down.png`；掩码 IoU ≈0.86-0.88）。
- 第 1/2/4 图标在 APK `res/drawable*`（含矢量）与皮肤 atlas（`assets/1080/res/*.png`、`assets/720/*.png`）
  **未找到同形源**：`menu.png`/`14.png` 为实心方点变体、`40.png` 为带外框键盘、`36.png` 为粗体⟨I⟩，
  判定工具条图标来自运行时皮肤/服务端资源。故本轮**从实拍截图抠图**（背景 `#E5E6E7` 作 alpha 键）统一取 7 枚。

### 3.8 配色与圆角（皮肤逆向）

键盘配色由皮肤配置链驱动（非代码硬编码，`jadx` 中搜不到色值）：

```
assets/1080/port/py_9.ini      # 键布局：KEY 段 BACK_STYLE/FORE_STYLE 引用样式编号
      ↓
assets/1080/port/default.css   # [STYLExxx]：NM_COLOR 纯色 / NM_IMG 引用切图（如 btn,1）
      ↓
assets/1080/res/*.png          # 九宫格切图（btn/main/enter1/ybtn… 含圆角/渐变，非纯色）
```

- **文字色是纯色，逆向自 `default.css`**（实拍逐像素吻合）：

| 角色 | STYLE | 色值 | 实拍（白键上） |
|---|---|---|---|
| 网格数字（小字上） | STYLE191 | `40000000`（25%黑） | `#BFBFBF` |
| 网格字母（大字下） | STYLE69 | `000000`（FONT_SIZE 49 大） | `#000000` |
| 主候选 | STYLE210 | `3482FF` | `#3482FF`（cand1.cnd FIRST_FORE=210） |
| 普通候选 | STYLE160 | `000000`（HL 3482FF） | `#000000` |
| 候选栏背景 | STYLE117 | `E5E6E7` | `#E5E6E7` |

- **背景/键色来自切图，非纯色**（btn.png 白带 255 + 235 带、enter1.png 蓝 ~`#0D71FF`、ybtn.png 灰带
  `#C4CAD3`），最终以**实拍大面积中值**为准：背景 `#E5E6E7`、灰键（拼音列/功能列/底行灰键）`#CDCFD1`、
  确认键 `#0D78FF`、普通键 `#FFFFFF`。26 键实测同配色（背景/灰键一致）。
- **圆角**：实拍键左上角 `dy=0` 白色缩进 20px（radius_end_dy≈16）→ 键圆角 ≈20px（≈5.7dp @3.5x）。
  Compose `RoundedCornerShape` 抗锯齿使同值实测偏小，晶格调 `KEY_RADIUS_DP=7.14dp` 后实测 dy0≈21px 对齐。

### 3.9 候选栏文字与展开箭头（字体/字重/大小逆向）

候选栏由皮肤 `.cnd` 布局 + `default.css` 样式驱动（非代码硬编码）：

```
assets/1080/port/cand1.cnd / cand2.cnd   # [CAND]：BACK_STYLE=117（背景 E5E6E7）、FORE_STYLE=160（候选文字）、
                                         # FIRST_FORE=210（首候选高亮）、CELL_W=60、PADDING=13,0,97,0、FIRST_GAP=30
      ↓
assets/1080/port/default.css             # [STYLE160]/[STYLE210]：FONT_SIZE/颜色/字重
assets/1080/port/font.json               # 静态文字样式（如 中/英、符、123、重输 fontSize=44）
```

- **候选文字样式**（`default.css`）：
  - `[STYLE160]`（普通候选）：`FONT_SIZE=57`、`FONT_WEIGHT=300`（Light）、`NM_COLOR=000000`、`HL_COLOR=3482FF`。
  - `[STYLE210]`（首候选，cand1.cnd `FIRST_FORE=210`）：`FONT_SIZE=57`、`NM_COLOR=3482FF`（无字重→默认 400）。
- **字号缩放（关键发现）**：皮肤 `FONT_SIZE`（px）→ 设备 sp 的换算**不是**几何缩放（键宽实测皮肤 352 →
  设备 301px ≈ 0.85；而字体约 ×1.31）。字体有**独立缩放**。以底行已标定值锚定：底行「符/123/中英/重输」
  `fontSize=44`（font.json）对应晶格 16.5sp（实拍吻合）→ 缩放 ≈ 16.5/44 = **0.375 sp / FONT_SIZE 单位**。
  故候选 `57` → **57 × 0.375 ≈ 21.4sp**（晶格原 16.5sp 偏小 ≈30%）。
- **展开箭头**：候选栏最右是**右向 `›`**（查看更多/展开候选），**非向下 `⌄`**。`res/arrow.png`（173×50）
  实为 `< > × × ✧` 图标集，**不是**候选箭头；候选箭头无专用 PNG（皮肤运行时绘制）。实拍 33×60px
  （≈9.4×17dp）、描边≈9px（≈2.4dp）、圆头、核心色 ≈`#5C5C5C`（与工具条图标同灰）。点按展开候选面板
  （左侧拼音列+返回、右侧「拼音/笔画/英文/表情」标签 + 候选网格）。

## 4. 设备实测（1440px / 3.5x，与分数互证）

| 项 | 实测 | 分数推算 |
|---|---|---|
| 键高 | 181px（≈52dp） | 25% × 键区高 |
| 字母键宽 | 141px（≈40dp） | 键区宽 / 键数 |
| 横向间隙 | 17px（≈5dp） | 1.3888% × 1440 ≈ 20px（测量含圆角略小） |
| 纵向间隙 | 36px（≈10dp） | 4.32% × 键区高 ≈ 36px ✓ |

**无阴影**：键缘为白→背景直接跳变（仅 1-2px 抗锯齿），无暗于背景的投影像素。

## 5. 对晶格的启示（已实现：动态高，对齐百度）

晶格原用统一 `GAP_DP = 8dp`（横纵同值），与百度「横挤纵空」不符。已按百度分数链**整体**改造（见 3.3-3.5），
键盘高/键尺寸**随屏动态**，mars 上像素对齐百度：

- **动态公式**（竖屏 W=屏宽dp、H=屏高dp）：`KB_TOTAL=0.7333×W`、`CAND_H=0.0594×H`、
  `KB_H=KB_TOTAL−CAND_H`、`GAP_Y=0.0432×KB_H`、`KEY_H=0.2068×KB_H`（=行距25%−纵隙）、`GAP_X=1.3888%×W`。
- **九键近均匀**：`GAP_X9=1.6667%×网格宽(0.7W)`、`GAP_Y9=2.3649%×KB_H`（横纵≈4.8/5.7dp，对齐百度 T9 17/20px）。
- **QWERTY 重校**：行2 缩进 `3.5503×横隙`、行3 Shift/⌫ weight `1.582`，保持 z/s 对齐、s=(w+e)/2。
- **布局**：`PanelShell` 垂直 padding→0（对齐百度 301.7dp 总高）；候选栏 32dp→`CAND_H`（mars 54.3dp）；
  九键键区改 `weight(1f)` 撑满（网格键略高于字母行，同百度数字键偏高）。

mars 实测（1440px/3.5x，kdump + 像素投影）：键宽 122px / 键高 179-180px / 横隙 20px / 纵隙 37px /
候选栏 190px / 键盘内容高 1055px（301.4dp）；z↔s 同左缘对齐、s=(w+e)/2；九键横隙 16px / 纵隙 19px（近均匀）。

**键图标**（本轮）：shift/退格/空格/回车/地球改用百度 PNG（见 3.6），
mars 实测 QWERTY + 九键图标形状对齐百度；shift 三态 off/once/lock 渲染正确（灰空心 / 蓝实心 / 白实心蓝底）。

**空态工具条**（本轮）：九键空态工具条复刻百度（见 3.7）——7 枚图标（含收起键，收起功能保留），
声韵/AI 开关从键盘迁到 MainActivity（`ImeStatusBus`/`ImeSettings` 总线持久化，键盘即时生效）。
另修复：本屏纯黑背景下个别 `Text` 取到默认黑 `LocalContentColor`，`CompositionLocalProvider(LocalContentColor→White)` 兜底。

**九键/26 键同高**（本轮）：此前九键键区高 844px ≠ 26 键 827px（九键用 `gapY9` 作候选栏→键区间距，
比 26 键 `gapY` 小 → 键区 `weight(1f)` 撑得更高）。改为：候选栏→键区间距用 `gapY`（同 26 键），键区内
3 网格行 + 底行用 `gapY9` 排布、底行高 `rowH9=0.2217×KB_H`（百度数字行高）→ 键区上下缘与 26 键对齐
（mars 首行 2204 = 26 键 2204，底行 3031，行高 191）。新增 `Const.ROW_H9_FRAC`。

**配色与圆角**（本轮）：`KbColors` 全部对齐百度（见 3.8）——背景 `E5E6E7`、灰键 `CDCFD1`、确认键 `0D78FF`、
网格数字 `40000000`（25%黑，白键上≈BFBFBF）、网格字母/候选/底行文字 `000000`、主候选 `3482FF`；
`KEY_RADIUS_DP` 6.375→7.14dp（Compose 抗锯齿使同值偏小，实测 dy0≈21px 对齐百度 20px）。
mars 逐像素验证：背景/灰键/普通键/确认键/字母/数字全部与百度一致。

**候选栏文字与展开箭头**（本轮，见 3.9）：候选行文字 `16.5sp/SemiBold+Normal` → **`21.4sp/Normal+Light`**
（百度 STYLE160/210 FONT_SIZE=57、首候选无字重=400、其余 300）；展开箭头由文本 `⌄` 改为 Canvas 右向 `›`
（9.4×17dp、描边 2.4dp、圆头、`#5C5C5C`），右侧留白 `8.5dp`。mars 实测：候选字形 68–71px（百度 69–71px）、
箭头 bbox x1324–1356/w33 中心 x=1340（与百度重合）、核心色 #5C5C5C（百度 #5E5E5F）。
web 同步：`CandRow` `text-[21.4px]`/`font-normal`+`font-light`、`CHEVRON_RIGHT` SVG、`--color-chevron:#5C5C5C`。

**拼音串展开仍显示**（本轮）：`PinyinBubble` 原在 `candExpanded` 时隐藏；百度展开候选面板顶部仍显示拼音串
（实拍 bd_c10 顶部「wo」），故移除该条件（仅 `hasPinyin` 时渲染）。web 侧本就始终显示。

**右下确认键随态切换**（本轮）：百度九键右下键**无输入=回车箭头、有拼音=「确认」**（实拍 bd_c8 ↔ bd_c9）。
晶格原恒为「确认」；改为 `hasPinyin ? 确认 : bd_enter 箭头`（`bd_enter.png` 即百度 `db_sym_keyboard_done`，
Qwerty 已复用）。`confirmPinyin()` 已两态：有拼音提交、无拼音 `commit("\n")`。

**系统字体缩放**（本轮）：百度键盘文字**不随系统字体缩放**（实测 `font_scale=1.0→1.3`，候选字形恒 70px、
键字母恒 50px；`setTextSize` 虽默认 SP，但实测不缩放）；晶格原全用 `sp` → 随系统缩放（同场景候选 69→79px）。
为对齐百度：新增 `fixedSp(v)`（`ui/Const.kt`，`with(LocalDensity.current){ v.dp.toSp() }`，dp 锚定→不随字体缩放），
替换 IME 键盘（`NineKeyKeyboard.kt` 23 处 + `AltKeyboards.kt` 18 处）所有 `X.sp`。mars 实测 1.3 下候选字形仍
67–71px（与 1.0 一致）。`MainActivity.kt`（app 启动页，非 IME）保留 `sp` 正常缩放；web 端本就 `px`（不缩放）。

**中/英切换键**（本轮）：百度九键/字母「中/英」键标签**激活语言字大/黑、未激活字小/灰**，切换时角色互换
（实测：中文态「中」大黑 h48 +「英」小灰 h17；英文态反之；灰 `#666768`、激活黑 `#000000`、激活≈14.7sp、未激活≈5.2sp）。
晶格原为均匀字号 `Text("中/英", …)`；改为 `LangToggleLabel(activeCn)`（`ui/NineKeyKeyboard.kt`，单 Text +
AnnotatedString 多字号 span 同一基线——Row 底对齐对不同字号盒度量不可靠，会把小字下推被键底裁掉；mars 实测
大「中」h49/小「英」h18，对齐百度 48/17）。九键 `activeCn=true`、Qwerty `activeCn=false`；web 同步（`NineKeys.tsx`/
`Qwerty.tsx` 双 span：`text-[14.7px]`/`text-[5.2px]`、`#666768`）。

**横向 padding 下放键区**（本轮）：原晶格根容器统一 `padding(horizontal)`（九键 `gapX9`≈16.8px、Qwerty/Num/Symbol
`PanelShell` 用 `gapX`≈20px），导致共享的**全宽空态工具条**随面板切换横移 3.2px（首图标 Nine x101 ↔ Qwerty x104，
肉眼可见抖动）；百度两态工具条首图标恒 x≈96px。修复：根容器去横向 padding，各**键区行/底行自设**
`padding(horizontal = gapX/gapX9)`（含 Qwerty 行2 缩进叠加、Num/Symbol 各行），候选行/联想行保留 `gapX9` 缩进；
`ToolButtons` 改全宽、内边距 `22dp→25.2dp`（mars 实测两态首图标恒 x95，对齐百度 96）。web 端 `.kb-shell`
`padding-inline` 本就两态共用，无此问题，未改。

**触控区扩大**（本轮，仅 android）：词间 `spacedBy` 消除，改为**词对称内边距**（相邻词各出一半合成 gap，
容器零 padding），视觉不变、整行/整格可点——候选行 `CollapsedCand`（词 `padding(horizontal=5)`，5+5=10 等价
原 spacedBy10）、联想行 `AssocRow`（词 `horizontal=4`，4+4=8；`×` 包满高 Box+h8）、符号面板格子（clickable
从 `Text` 移到整格 `Box`，空格不挂）。mars 实测：候选行/联想行间隙点击上屏左侧词，符号格边角点击上屏；
改动前后候选行截图 diff 仅 696px（抗锯齿级）。

**展开面板方格化**（本轮）：`ExpandedPanel` 候选区由 FlowRow 流式改为**符号面板同款方格**——4 列白底格 +
共享 1px 细灰线（`#E4E4E4`）+ 整格可点 + 长词 `Ellipsis`，格高 48dp；拼音列/返回不变。mars 实测格边缘
点击正确上屏。

**面板方格圆角**（本轮）：百度符号面板为**整张网格卡片圆角、内部细线直角**。mars 实测左上圆弧
(282,2105)→(252,2135)，水平/竖直位移均 30px → `r≈30px≈11dp`（density 2.75）。晶格符号网格与展开面板
网格均改为 `clip(RoundedCornerShape(11.dp)).border(lineW, line, cardShape)`——`clip` 使格底/滚动内容不溢出
圆角，`border` 走同 shape 使描边随圆角。mars 实拍两面板圆角与百度一致（均落 11dp 阈值误差内）。

**符号面板运行时生成**（本轮）：符号数据改为运行时从 `data/symbols.rules.json` 生成，不再在代码里枚举。
规则声明 Unicode 范围 + General_Category 属性（`props`）+ exclude/include + 成对表（`pairs`）+ 精选排序
（`priority`）；`Symbols.kt` `buildSymbolCats()` 用 `Character.getType` 判类别、`Paint.hasGlyph` 滤字体缺字。
`SymbolKeyboard` 列数/条目跟随 `cols`/`SymItem`（`cursorBack>0` 为成对键）。mars 实测：中文 20 / 英文 29 /
数学 119 / 序号 94 项，无豆腐块，分类滚动正常；成对键（`《》`/`()` 等）点击插入整对且**光标居中**——
IME `commitText(text, cursorBack)` 先提交整对，再 `setSelection` 回退（失败 fallback `DPAD_LEFT`×n）。

**符号面板分类扩充**（本轮，接上）：左列 6 类等分（1/6 视高可滚）——「最近」置首（SharedPreferences 持久化，
LRU 上限 24，空回退默认常用 12 项）+ 中文/英文/数学/序号 +「表情」（颜文字 `kaomoji` 手写清单，2 列、
长条目 Ellipsis、整条上屏、不过滤字形——组合串含生僻字符会误杀）。mars 实测：6 类渲染、表情点击上屏
（如 `(●—●)`）、最近 LRU 置顶且杀 IME 进程后仍在（prefs `recent=["(●—●)"]`）。

**emoji 面板**（本轮）：独立 `KbPanel.Emoji`，入口 = 工具条第 3 图标笑脸（`bd_toolbar_emoji` 已有、接
`onEmoji`；仅九键/QWERTY 接入，数字面板不接）。左列 9 类（最近 + 常用/笑脸/手势/动物/食物/活动/物品/
符号），右列 8 列白底圆角卡片（无细线）、格高 44dp、整格可点、emoji 22sp。数据 `data/emoji.rules.json`
（分类 = Unicode 范围表 + 顶层 exclude 肤色修饰/ZWJ/变体选择符/区域指示/旗帜 + 常用 priority 前插）；
`Symbols.kt` `buildEmojiCats()` 遍历生成，**不做字形过滤**（彩色 emoji 在 NotoColorEmoji，`Paint.hasGlyph`
恒 false，Compose `Text` 渲染系统自动 fallback；minSdk 29 内置）。「最近」独立 key `emoji_recent`（LRU 24，
空回退常用）。mars 实测：笑脸图标进面板、8 类 + 最近渲染、`😀` 点击上屏、`emoji_recent=["😀"]` 持久化、
动物分类切换正常。

**web 同步符号/emoji 面板**（本轮）：`web/src/ui/symbolData.ts` 新增（`buildSymbolCats`/`buildEmojiCats` 与
android `Symbols.kt` 同构；`\p{...}` 属性正则替代 `Character.getType`；web 不做字形过滤——浏览器字体齐全、
tofu 极少；最近 localStorage LRU 24 + 快照）。`SymbolKeyboard.tsx` 重写为运行时生成 + 最近快照 + 表情 2 列 +
圆角细线网格 + 左列 1/4 滚动；新增 `EmojiKeyboard.tsx`（9 分类、8 列彩色、最近快照）；`const.ts` 删
`SYMBOL_CATEGORIES` 枚举、`Keyboard` 加 `"emoji"`、加 `SMILE_ICON`；`ToolButtons` 加 `onEmoji`（数字面板
不接）；`AppRoot` 加 emoji 分支 + 工具条入口。无头 chrome 实测：九键工具条笑脸图标、符号面板（最近 12 项/
成对整对/细线圆角）、emoji 8 列彩色、表情 2 列颜文字均正常；生成数量与 android 一致（中文 20/英文 29/
数学 119/序号 94/表情 69）。web 端成对键仅上屏整对（编辑器无选区，无光标回退）。

**设置面板 + setPanel 重构**（本轮）：工具条第 1 菜单图标（`bd_toolbar_menu`，原只展示）接 `onSettings` →
新增 `KbPanel.Settings` + `SettingsPanel`（`AltKeyboards.kt`）：标题 + 三开关行（声韵提示/AI 重排/显示键盘
切换按钮），读写 `ImeStatusBus` + `ImeSettings`（即时生效并持久化，同 MainActivity）；开关为自定义 toggle
（IME 窗口未包 MaterialTheme，不用 material3 Switch）。同时面板切换改为**集中式 `openPanel(p)`**（`Deps.kt`）：
各键盘（九键/英文/数字）接收单个 `setPanel: (KbPanel) -> Unit` 替代逐个 onNum/onToggleKb/onSymbols/onEmoji
回调（加面板不再加 prop）；覆盖面板（数字/符号/emoji/设置）记 `panelFrom`，emoji 从 123 进不改来源（返回
回 123 的来源）；九键切走的 `clearAll` 移入 `NineKeyKeyboard` 内部（九键的事九键管）。mars + kdump 实测：
设置面板三开关落盘（`keyHints`/`aiRerank`/`showImeSwitch` 均 true）、九键/英文/123 各面板进设置返回回原面板、
setPanel 后面板切换回归正常。

## 6. 相关文件（晶格侧）

- `android/app/src/main/java/com/xna/lattice/ui/Const.kt`：分数系数 `INPUT_H_FRAC`/`CAND_H_FRAC`/`GAP_Y_FRAC`/
  `KEY_H_FRAC`/`GAP_X_FRAC`/`GAP_X9_FRAC`/`GAP_Y9_FRAC`/`ROW_H9_FRAC`，`kbMetrics()`（动态尺寸）、`kbGapX()`；
  `KbColors`（百度配色，见 3.8）、`KEY_RADIUS_DP`（7.14dp 对齐百度圆角）。
- `android/app/src/main/java/com/xna/lattice/ui/AltKeyboards.kt`：`PanelShell`（垂直 padding 0、动态总高）、
  `QwertyKeyboard`/`NumKeyboard`/`SymbolKeyboard`（候选栏/键区/底行用 `kbMetrics()`）。
- `android/app/src/main/java/com/xna/lattice/ui/NineKeyKeyboard.kt`：九键用 `gapX9`/`gapY9`（近均匀），键区 `weight(1f)`。
- `android/app/src/main/res/drawable-xxhdpi/bd_{shift_unshifted,shift_active,delete,enter,voice,globe}.png`：
  百度键图标 PNG（`db_sym_keyboard_{shift,shift2,delete,done}`、`ic_input_voice_t`、`intl_keymap_select_icon_earth`）。
- `android/app/src/main/res/drawable-xxhdpi/bd_toolbar_*.png`：空态工具条 7 枚图标（3/5/6/7 来自 APK PNG，
  1/2/4 从实拍抠图，见 3.7）。
- `android/app/src/main/java/com/xna/lattice/ui/NineKeyKeyboard.kt`：`ToolButtons`（百度工具条复刻，收起键保留功能）。
- `android/app/src/main/java/com/xna/lattice/ui/NineKeyController.kt`：`keyHints`/`aiRerank` 改读总线
  （开关迁 MainActivity）；`clearRerank()`。
- `android/app/src/main/java/com/xna/lattice/{ImeStatusBus,ImeSettings}.kt`：`keyHints`/`aiRerank` 总线 + 持久化。
- `android/app/src/main/java/com/xna/lattice/MainActivity.kt`：声韵/AI 开关 + nav 高度调试输入框。
- `web/src/input.css`：`--gap-x`/`--gap-y`/`--key-h`（web 蓝本，**本次未改**——先 app，web 后同步）。
