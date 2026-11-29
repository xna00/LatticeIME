# lattice/tools — 米旮旯3 键位表参考存档

这些工具/表把 migala3 的**键位方案**整理为可读/可维护的表格（音节→数字码、数字码→音节集、
布局说明），用于对照与校验。

> **运行时键位源 = `../data/syllables.json`**（`initials`/`finals`/`syllables` 三原始量），
> `core/Scheme.kt` 由它推导 `sylToCode`/`codeToSyl`/`keyHints`/`digitInitials`。
> 本目录的 `migala3_keys.ini` 等是**参考存档**（历史生成物，供理解键位），不是运行时数据。

## 文件

- `gen_migala3_keys.py` — 从旧 `rime/migala3.schema.yaml` 的 `speller.algebra` 解析规则并应用到
  416 音节，生成 `migala3_keys.ini` / `migala3_reverse.yaml`。
  ⚠️ **librime 已废弃，`assets/rime/` 已删除**——该脚本依赖的 schema 不复存在，仅作历史参考；
  当前键位一致性以 `../data/syllables.json` 为准（`core/SchemeTest` 校验 ni→64/fang→35/hao→47/zhong→81）。
- `migala3_keys.ini` — 音节→数字码 键位表（对照/理解用）。
- `migala3_reverse.yaml` — 数字码→音节集 反查表。
- `migala3_layout.md` — 键位布局说明。

## 校验

键位正确性由 JVM 单测保证：`core/SchemeTest` 用 `../data/syllables.json` 断言已知码
（ni→64, fang→35, hao→47, zhong→81…），与 web `test/scheme.test.ts` 一致。
