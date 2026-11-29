// guard.ts — 类型守卫（避免 `as`/`any`）

export function isRecord(x: unknown): x is Record<string, unknown> {
  return typeof x === "object" && x !== null && !Array.isArray(x);
}
