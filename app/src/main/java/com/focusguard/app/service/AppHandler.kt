package com.focusguard.app.service

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Per-app screen detection. V1 has YouTube blocking and an Instagram placeholder.
 */
interface AppHandler {
    val packageName: String

    /**
     * Returns true when [root] is a screen Focus should leave with a single Back action.
     * Implementations must not recycle [root]; the service recycles it.
     */
    fun shouldBlock(root: AccessibilityNodeInfo): Boolean
}
