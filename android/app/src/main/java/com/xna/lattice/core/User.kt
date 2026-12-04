// User.kt — 用户词频（移植自 web/src/user.ts）。纯函数式：不可变 Map。
//   持久化（SharedPreferences 读写）是副作用，由调用方（UI 层）在 IO 边界执行。

package com.xna.lattice.core

/** 用户词频权重（与 web 一致 USER_W=0.5）。 */
const val USER_W = 0.5

/** 用户词库（学过的词组）基础权重：进词典的基准；词频叠加 +1 后通常位于其音节组前列。 */
const val USER_WORD_W = 200L

/** 用户词频表（不可变）。 */
typealias UserCounts = Map<String, Int>

/** 词频查询（纯）。 */
fun count(counts: UserCounts, text: String): Int = counts[text] ?: 0

/** 用户词 +1（纯，返回新表；不写存储）。 */
fun bumpCounts(counts: UserCounts, text: String): UserCounts {
    val m = LinkedHashMap(counts)
    m[text] = (m[text] ?: 0) + 1
    return m
}
