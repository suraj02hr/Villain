package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * Opt-in Accessibility Bridge for executing global system gestures (Back, Home, Recents,
 * Notifications, Quick Settings) and user-initiated cross-app screen navigation.
 */
class NexusAccessibilityService : AccessibilityService() {

    enum class GlobalAction(val actionId: Int) {
        BACK(GLOBAL_ACTION_BACK),
        HOME(GLOBAL_ACTION_HOME),
        RECENTS(GLOBAL_ACTION_RECENTS),
        NOTIFICATIONS(GLOBAL_ACTION_NOTIFICATIONS),
        QUICK_SETTINGS(GLOBAL_ACTION_QUICK_SETTINGS)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pending = pendingAction ?: return
        val pkg = event?.packageName?.toString() ?: return
        if (pending == "WHATSAPP_SEND" && pkg == "com.whatsapp") {
            val root = rootInActiveWindow ?: return
            val sendNodes = root.findAccessibilityNodeInfosByText("Send")
            val sendBtn = sendNodes.firstOrNull { it.isClickable }
                ?: findSendButtonByDesc(root)
            if (sendBtn != null) {
                sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                pendingAction = null
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instanceRef = null
        super.onDestroy()
    }

    private fun findSendButtonByDesc(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString()?.lowercase()
        if (node.isClickable && desc != null && (desc == "send" || desc.contains("send"))) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findSendButtonByDesc(child)?.let { return it }
        }
        return null
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<NexusAccessibilityService>? = null

        @Volatile
        private var pendingAction: String? = null

        fun isRunning(): Boolean = instanceRef?.get() != null

        fun queuePendingAction(action: String) {
            pendingAction = action
        }

        fun performAction(action: GlobalAction): Boolean {
            val service = instanceRef?.get() ?: return false
            return service.performGlobalAction(action.actionId)
        }
    }
}
