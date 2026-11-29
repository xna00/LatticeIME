# 晶格输入法 · IME 冒烟测试（真机）

> 2026-11-24 小米 11 Pro 真机。**IME 完整链路跑通**：启用 → 弹出 → 九键输入 → 候选 → 空格提交上屏。
> 默认方案为 **米旮旯3（migala3）**（用户百度习惯键位），flypy932 亦可部署切换。

## 验证结果

| 环节 | 结果 |
|---|---|
| IME 启用 | ✅ `ime enable/set com.xna.lattice.debug/...LatticeImeService` |
| IME 弹出 | ✅ `mInputShown=true`，`mServedView=EditText`（晶格 MainActivity 输入框） |
| 九键输入 | ✅ 数字键 `processRimeKey` handled=true（'1'=49, '3'=51, '5'=53） |
| 方案部署 | ✅ `finished updating schemas: 4 success, 0 failure`（migala3+flypy932+flypydzfor932+stroke） |
| **migala3 键位** | ✅ **候选[35]=放 但 产 常 当 单 方 长 反 房 场 返**（an/ang 组，与百度一致） |
| 空格提交 | ✅ `commit: 放`（上屏，EditText 有文字） |

## IME 结构（lattice 极简版）

- `LatticeImeService`（InputMethodService）：
  - `onCreateInputView()`：代码构建 UI（顶部候选横条 + 3×3 九键 + 0/空格/删除/回车功能行）
  - `onStartInput()`：首次 `initRime()`（copyAssets + startupRime + 等 engine ready + select migala3）
  - `processKey()`：Rime.processRimeKey → refresh()（上屏 commit + 刷新候选）
  - 候选 chip 点击 → `selectRimeCandidate` → refresh()
- `MainActivity`：加了 EditText（测试输入框，自动 requestFocus 弹键盘）
- 键盘布局为**临时简化版**（顶部候选横条 + 底部九键），尚未照百度「左候选+右九键+0键」精调。

## 已确认可用的完整链路

```
IME 启用 → onStartInput → initRime(copyAssets/startupRime/deploy/select flypy932)
  → 键盘显示 → 数字键 processRimeKey → flypy932 候选
  → 空格提交 → commit 上屏到 EditText
```

## 踩坑记录

1. **IME window 不被 uiautomator dump**（独立 window），用截图 + `dumpsys input_method` 确认键盘（`mServedView`/`mInputShown`）。
2. **MainActivity 的 action bar 挡住 EditText**（点不到）→ 用 `Theme.Material.Light.NoActionBar` + `EditText.requestFocus()` 自动聚焦。
3. **EditText 自动聚焦后 IME 才可靠弹出**（tap 聚焦在 status bar 区会被吞）。
4. **16KB 对齐对话框**每次启动弹（点「确定」继续，小米 11 Pro 4KB 内核不影响）。

## 下一步
- 照百度布局精调键盘：**左候选区 + 右九键 3×3 + 底部 0 键 + 右侧功能列**
- 候选翻页（page_size=500 大候选区，需支持滑动/翻页）
- 中英切换（ascii_mode）、删除/退格、回车提交
- 剪贴板历史（默认开）
- 完整 Rime 绑定换包名（RegisterNatives）或保持 com.osfans 适配层
- 设置页（schema 选择、主题）
