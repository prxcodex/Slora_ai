package com.slora.ai
import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

class SloraAccessibility : AccessibilityService() {
    companion object { @Volatile var instance: SloraAccessibility? = null; private set }
    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* Never inspect events or screen data. */ }
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }
    private fun sensitive(root: AccessibilityNodeInfo): Boolean {
        val pkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        return listOf("bank", "wallet", "systemui", "permissioncontroller", "settings", "packageinstaller", "keyguard", "incallui", "dialer", "contacts", "mms", "messaging").any { pkg.contains(it) }
    }
    private fun find(root: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (label.isBlank() || label.length > 60) return null
        val target = label.trim()
        val found = root.findAccessibilityNodeInfosByText(target).filter { n ->
            n.isVisibleToUser && n.isClickable && !n.isPassword &&
            (n.text?.toString()?.equals(target, true) == true || n.contentDescription?.toString()?.equals(target, true) == true)
        }
        return found.singleOrNull()
    }
    fun clickLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (sensitive(root)) return false
        return find(root, label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }
    fun scroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        if (sensitive(root)) return false
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            if (nodes.size > 200) return
            nodes.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return nodes.firstOrNull { it.isVisibleToUser && it.isScrollable }?.performAction(action) == true
    }
    fun typeText(label: String, value: String): Boolean {
        if (value.isBlank() || value.length > 500) return false
        val root = rootInActiveWindow ?: return false
        if (sensitive(root)) return false
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            if (nodes.size >= 200) return
            nodes.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        val matches = nodes.filter { n ->
            n.isVisibleToUser && n.isEditable && !n.isPassword &&
                (n.hintText?.toString()?.equals(label, true) == true || n.contentDescription?.toString()?.equals(label, true) == true)
        }
        val field = matches.singleOrNull() ?: return false
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        })
    }
    fun safeAction(action: Int): Boolean {
        if (action !in setOf(GLOBAL_ACTION_HOME, GLOBAL_ACTION_BACK, GLOBAL_ACTION_NOTIFICATIONS, GLOBAL_ACTION_RECENTS, GLOBAL_ACTION_QUICK_SETTINGS)) return false
        return performGlobalAction(action)
    }
}
