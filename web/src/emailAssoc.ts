// emailAssoc.ts — 邮箱域名候选（上屏 `@` 后顶栏联想）。
//   列表很小且固定，直接硬编码；与 android ui/Const.kt 的 EMAIL_SUFFIXES 保持同步。

/** 常用邮箱域名（小写；点按补全到光标处）。 */
export const EMAIL_SUFFIXES: readonly string[] = [
  "gmail.com",
  "outlook.com",
  "qq.com",
  "163.com",
  "126.com",
  "sina.com",
  "foxmail.com",
  "hotmail.com",
  "yahoo.com",
  "icloud.com",
  "139.com",
  "189.com",
];
