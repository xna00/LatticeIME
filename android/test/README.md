# 晶格输入法（lattice）自动化测试

> 真机：小米 11 Pro（M2102K1AC，1440x3200），无线 adb `<DEVICE_IP>:5555`。

## 测试分层

| 层 | 工具 | 测什么 | 状态 |
|---|---|---|---|
| **A. 引擎逻辑** | Linux 主机直跑 librime（cmake 系统编译器 + `BUILD_TEST`） | schema/键位/候选/提交纯逻辑 | 规划中（最权威，可离线 CI） |
| **B. 真机 E2E** | `test/e2e.sh`（adb tap + uiautomator 断言） | IME 生命周期/九键输入/上屏/退格/0键/中英 | ✅ 已落地 |
| **C. 仪器化** | androidTest（JUnit4 + Espresso） | ImeService 生命周期/剪贴板 | 可选 |
| **D. 单元** | JVM test（JUnit4） | `CodePack`/`Lexicon`/`Scheme`/`Decoder`（引擎包，无 native 依赖） | ✅ 已落地（12 用例） |

## 层 B：真机 E2E 脚本

### 用法

```bash
./test/e2e.sh            # 设备已安装 + 启用晶格
./test/e2e.sh --install  # 先 podman 构建安装 APK + 启用 IME
ADB=adb DEVICE=<DEVICE_IP>:5555 ./test/e2e.sh
```

### 用例（B01-B08）

| # | 用例 | 断言 |
|---|---|---|
| B01 | IME 启用 | `ime list -s` 含晶格 |
| B02 | 键盘弹出 + 引擎就绪 | `mInputShown=true` + 状态栏 statusText 可读 |
| B03 | 九键输入 35 | 状态栏 `buffer=35` |
| B04 | 候选上屏 | uiautomator EditText 文本变长 |
| B05 | 退格删组合 | 状态栏 `buffer=35` 消失（组合回退） |
| B06 | 退格删输入框字 | uiautomator 读 EditText 文本前后对比 |
| B07 | 0 键（缓冲空时） | EditText 出现 `0`（直接上屏） |
| B08 | 中英切换 | 状态栏清空（离开九键） |
| B09 | AI 重排 | 模型就绪 `重排=ready`；开 AI 空上文原序 vs 上文「你好」候选词变化（门控①②③） |

> Compose 实现无任何 logcat 输出，断言 oracle = app 状态栏 statusText
> （`输入=...` 行，buffer/候选实时投影）+ uiautomator EditText 文本。

### 自愈设计（调试中定位的设备坑）

1. **IME 隔离**：设备上装了多个 IME（同文/百度/云拼音/拉丁…），晶格会被顶替。
   脚本启动时临时禁用其他 IME（**仅改启用标志，不动任何安装/数据**），退出
   `trap` 恢复。根因：`default_input_method` 反复回退到 trime，导致显示的键盘
   其实是同文而非晶格。
2. **16KB PageSizeMismatchDialog**：每次 app 启动弹出，挡住 IME 自动聚焦请求。
   需可靠解析 bounds（`[801,2331][1025,2520]`）后点「确定」。
   ⚠️ 坑：`tr -d '[]'` 会把 `][` 间的数字拼起来（`23311025`），必须用
   `grep -oE '[0-9]+'` 按顺序取 4 个数再算中心。
3. **`ime set` 时机**：必须在 app 窗口已聚焦后执行，否则系统仍用 default 的 IME。
4. **坐标动态推算**：从截图找蓝色**确认键**中心（底行最右），按布局比例
   （列距 314 / 确认键列偏移 273 / 行距 ~173 / 0键=功能列第3格 / 中英=底行第4键 /
   候选行=确认键上方 699px）推算九键 3×3 + 功能列 3 格，每用例前刷新（键盘位置会漂移）。
5. **B06 用 uiautomator 读 EditText 文本**：截图像素法在键盘漂移时误判，改为
   `uiautomator dump` 读输入框 `text` 前后对比（输入框为空时返回 hint，需归一化为空）。
6. **EditText 位置随 IME 状态变化**：无 IME 时中心 (720,707)，有 IME+状态栏时 (720,862)，
   聚焦前必须 `uiautomator dump` 动态取（`find_edit`），不能硬编码。

### 层 B 补充：纯 Kotlin 引擎 A/B

`MainActivity` 勾选「使用纯 Kotlin 引擎」→ `SharedPreferences.engine_native`（默认 true），
重新进入输入框生效。native 模式不启动 librime，但 E2E 的 B02（`wait_ready` 兼容
`native engine ready`）与 B08（中英切换 `ascii_mode`）在 native 下均适用；
B03–B07 的 `候选[preedit]/commit` 日志格式一致，可直接复用。
引擎加载约 129ms，候选与 librime 一致（见 `docs/ENGINE.md`）。

### 层 A：Rime 引擎测试（规划）

Linux 主机构建 librime（系统编译器，不依赖安卓），加 `BUILD_TEST`，用例：

| # | 用例 | 输入 | 断言 |
|---|---|---|---|
| A01 | schema 部署 | startupRime | 4 schema success |
| A02 | 键位表 | 逐键位 | 对照 `mgl3_9.ini`：r→4、zh/sh→8、s→7 |
| A03 | 双拼→拼音 | `35` | 候选含 {chang,chan,dang,fang} |
| A04 | 单字候选 | `35` | 首候选=放 |
| A05 | 空格提交 | `35`+空格 | commit=放 |
| A06 | 候选选择 | `35`+select(2) | commit=第2候选 |
| A07 | 退格清组合 | `35`+退格 | preedit=3 |
| A08 | ascii_mode | toggle+字母 | 西文上屏 |
| A09 | flypy932 | `35` | 候选比 migala3 少 |

## 结果

```bash
$ ./test/e2e.sh
PASS=10 FAIL=0   # B01-B08 全绿
```
