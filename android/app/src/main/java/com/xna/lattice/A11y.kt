// A11y.kt — 无障碍授权辅助：快捷回复服务是否被系统授权 + 跳系统授权页 + 授权状态可观察。
//   系统授权只能由用户在系统设置里开（enabled_accessibility_services 仅系统可写），
//   应用只能「读状态」和「跳转引导」；功能开关本体见 ImeSettings.quickActionsEnabled。
package com.xna.lattice

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** QuickActionService 的组件名（与 enabled_accessibility_services 里的 pkg/cls 同格式）。 */
private fun quickActionComponent(context: Context): String =
    ComponentName(context, QuickActionService::class.java).flattenToString()

/** 快捷回复无障碍服务是否已被系统授权（读 enabled_accessibility_services，无需写权限）。 */
fun isQuickActionServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ) ?: return false
    val target = quickActionComponent(context)
    return enabled.split(':').any { it.equals(target, ignoreCase = true) }
}

/** 跳系统无障碍授权页（通用列表：微信兼容的三个服务都在里面）。 */
fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // 无 Activity 处理（罕见）：忽略，用户仍可手动去系统设置。
    }
}

/** 系统授权状态（可观察）：监听无障碍服务集合变化，从系统设置页回来自动刷新。 */
@Composable
fun rememberQuickActionGranted(): State<Boolean> {
    val context = LocalContext.current
    val granted = remember { mutableStateOf(isQuickActionServiceEnabled(context)) }
    DisposableEffect(Unit) {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val listener = AccessibilityManager.AccessibilityServicesStateChangeListener {
            granted.value = isQuickActionServiceEnabled(context)
        }
        am?.addAccessibilityServicesStateChangeListener(listener)
        onDispose { am?.removeAccessibilityServicesStateChangeListener(listener) }
    }
    return granted
}
