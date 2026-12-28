package com.fengshen.assistant.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 只用于执行返回键和监听前台窗口切换的无障碍服务。
 * 不读取窗口内容、不读取屏幕文本，仅通过 performGlobalAction 执行系统返回。
 */
class AssistantAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val eventPackage = event.packageName?.toString() ?: return
        if (eventPackage == packageName) return
        externalWindowChangedListener?.invoke()
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: AssistantAccessibilityService? = null

        @Volatile
        private var externalWindowChangedListener: (() -> Unit)? = null

        /** 由悬浮球模块注册，其他应用窗口显示时用于收起菜单 */
        fun setExternalWindowChangedListener(listener: (() -> Unit)?) {
            externalWindowChangedListener = listener
        }

        /** 返回键由无障碍服务注入；服务未开启时返回 false，由调用方引导开启 */
        fun performBack(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_BACK) == true
    }
}
