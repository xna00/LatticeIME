package com.dianming.phoneapp

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 微信反无障碍白名单兼容服务（no-op，备选）。
 *
 * 类名与微信硬编码白名单 `com.dianming.phoneapp.MyAccessibilityService` 一致，
 * 与 SelectToSpeakService 互为冗余（防微信轮换白名单条目）。同样只做字符串匹配，no-op。
 */
class MyAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
