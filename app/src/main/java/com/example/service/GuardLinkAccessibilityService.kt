package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Optional owner-enabled Accessibility Service strictly for consented remote-assist gestures.
 * Never collects screen content (canRetrieveWindowContent = false in XML).
 */
class GuardLinkAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally does not collect or transmit background window content.
    }

    override fun onInterrupt() {
        // Required override.
    }

    override fun onDestroy() {
        isConnected = false
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
