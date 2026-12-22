package com.arena.assistantia

import android.accessibilityservice.AccessibilityService
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PhoneAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    fun performNavigation(action: NavigationAction): Boolean {
        val globalAction = when (action) {
            NavigationAction.BACK -> GLOBAL_ACTION_BACK
            NavigationAction.HOME -> GLOBAL_ACTION_HOME
            NavigationAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            NavigationAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
        }
        return performGlobalAction(globalAction)
    }

    fun clickVisibleText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val normalizedTarget = normalize(target)
        if (normalizedTarget.isBlank()) return false
        return findAndClick(root, normalizedTarget, NodeBudget(MAX_NODES_TO_INSPECT))
    }

    private fun findAndClick(
        node: AccessibilityNodeInfo,
        target: String,
        budget: NodeBudget
    ): Boolean {
        if (!budget.consume()) return false
        if (node.isPassword || node.isEditable) return false

        if (node.isClickable && node.text?.toString()?.let(::normalize) == target) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (node.isClickable && node.contentDescription?.toString()?.let(::normalize) == target) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            if (findAndClick(child, target, budget)) return true
        }
        return false
    }

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")

    private class NodeBudget(private var remaining: Int) {
        fun consume(): Boolean {
            if (remaining <= 0) return false
            remaining--
            return true
        }
    }

    companion object {
        private const val MAX_NODES_TO_INSPECT = 600
        @Volatile
        private var activeService: PhoneAccessibilityService? = null

        fun isEnabled(context: android.content.Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = android.content.ComponentName(context, PhoneAccessibilityService::class.java)
            enabledServices.split(':').forEach { flattened ->
                if (android.content.ComponentName.unflattenFromString(flattened) == expected) return true
            }
            return false
        }

        fun performNavigation(action: NavigationAction): Boolean =
            activeService?.performNavigation(action) ?: false

        fun clickVisibleText(text: String): Boolean =
            activeService?.clickVisibleText(text) ?: false
    }
}
