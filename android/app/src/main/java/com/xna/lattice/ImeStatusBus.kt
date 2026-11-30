// ImeStatusBus.kt — IME 引擎状态总线：九键引擎发布 statusText，MainActivity（app 状态栏）Compose 订阅显示。
//   同进程内共享（IME 与 app 同 APK）；Compose 状态读写，双方均主线程。
package com.xna.lattice

import androidx.compose.runtime.mutableStateOf

object ImeStatusBus {
    /** 当前状态栏文本（九键引擎状态；空 = 无输入/非九键/键盘收起）。 */
    val text = mutableStateOf("")

    /** 重置用户词信号（计数器；MainActivity「清用户词」→ 九键清空 userCounts 并持久化）。 */
    val resetUser = mutableStateOf(0)

    /** 「切换输入法」按钮开关（app 主界面设置 ↔ IME 窗口 nav 空白区；持久化见 ImeSettings）。 */
    val showImeSwitch = mutableStateOf(false)

    /** 气泡区当前高度（dp；九键=BUBBLE_ZONE、其它面板=0）。LatticeImeRoot 按 panel 更新，
     *  LatticeImeService.onComputeInsets 读它返回对应 insets（气泡区透明不遮挡 → App 压缩到其下）。 */
    val bubbleZoneDp = mutableStateOf(0f)
}
