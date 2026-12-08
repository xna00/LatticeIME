package com.google.android.accessibility.selecttospeak

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 微信反无障碍白名单兼容服务（no-op）。
 *
 * 类名刻意与微信硬编码白名单 `com.google.android.accessibility.selecttospeak.SelectToSpeakService` 一致。
 * 微信读 `Settings.Secure.enabled_accessibility_services` 用 contains() 匹配白名单，
 * 看到本类名即认为"白名单服务已启用"，从而**不执行清空 a11y 树的防御**
 * （否则微信聊天页树为空，QuickActionService 读不到输入框/发送节点）。
 *
 * 仅自用（借用 Google 类名满足字符串匹配，不进 Play）；proguard-rules.pro 已 keep 防 R8 混淆类名。
 */
class SelectToSpeakService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
