# 浏览器交互验证（真实 GUI Chrome + chrome-devtools MCP）

> 这些是 chrome-devtools MCP 的 `evaluate_script` 加载脚本（`sourcePath` 参数），
> 依赖真实 Chrome（Wayland，debug profile 端口 9222）。单测固化纯逻辑
> （`npm test`），这里固化**端到端交互**（点键/点选/退格），供真机或桌面复现。

## 前置

1. 启动服务器：`npm run serve`（`http-server . -p 8123 -a :: -c-1`，IPv6 双栈禁缓存）。
2. 启动真实 Chrome（debug profile，端口 9222）并打开 `http://localhost:8123/`：
   ```bash
   XDG_RUNTIME_DIR=/run/user/1000 WAYLAND_DISPLAY=wayland-0 nohup google-chrome \
     --user-data-dir=<home>/.config/google-chrome-debug \
     --remote-debugging-port=9222 --remote-debugging-allowed-origins=* &
   ```
3. 用 `chrome-devtools` MCP `navigate_page` + `wait_for "词="`（等词库加载）到对应页面，
   再 `evaluate_script({ sourcePath: "e2e/xxx.js" })`。

## 脚本

| 脚本 | 验证 |
|---|---|
| `verify_syllable_filter.js` | 打 `6447` → 候选含 mi 系；左列点 `ni` → 候选只剩 ni*（你好/你管/泥蒿…，迷幻/米高消失） |
| `verify_composer_undo.js` | 打 `6447` → 选 `ni` → 选 `hao` → `⌫` 撤销 hao → `⌫` 撤销 ni（顶栏/左列逐级回退） |

## 单测（纯逻辑，无浏览器）

```bash
npm test   # vitest run：composer（音节选择状态机/动作栈退格）+ decoder（B 行为/词频/音节过滤）+ engine（集成）
```
