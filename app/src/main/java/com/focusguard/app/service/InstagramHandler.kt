package com.focusguard.app.service

import android.view.accessibility.AccessibilityNodeInfo
import com.focusguard.app.rules.Rules

/**
 * Instagram is monitored only for Debug mode in V1; there is no blocking logic yet.
 */
class InstagramHandler : AppHandler {
    override val packageName: String = Rules.INSTAGRAM_PACKAGE

    override fun shouldBlock(root: AccessibilityNodeInfo): Boolean = false
}
