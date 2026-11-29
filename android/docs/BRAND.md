# 晶格输入法 · 品牌

## 命名

| 项 | 值 |
|---|---|
| 中文名 | **晶格输入法**（桌面显示「晶格」，系统列表「晶格输入法」） |
| 英文名 | **lattice**（2026-11-24 用户确认） |
| applicationId | `com.xna.ime`（语燕品牌化，历史）；**自研用 `com.xna.lattice`**（debug 加 `.debug` → `com.xna.lattice.debug`，与语燕并存可同时装） |
| 图标 | 三套晶格图标（语燕品牌化时已做） |
| 定位 | 单人自用、离线优先、隐私门禁默认关闭（不做商业全家桶：无云/语音/通讯录收集） |
| 语种 | **仅简体中文**（2026-11-24 用户确认：只要简体中文。不搞繁体/粤语/五笔/仓颉等，schema 只保留简体拼音相关） |

## 自研（librime）命名建议

- 自研引擎 native 产物：`jingge/native/librime_jni.so`（晶格 native 底座）
- 自研工程英文名统一用 **lattice**（模块/包名可含 lattice）
- **applicationId = `com.xna.lattice`**（debug `.debug`）——用户已确认，与语燕（com.xna.ime）并存
- Java 包名建议 `com.xna.lattice.*`（自研全新代码，不复用语燕混淆包）
