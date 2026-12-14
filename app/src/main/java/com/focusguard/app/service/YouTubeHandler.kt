@file:Suppress("DEPRECATION")

package com.focusguard.app.service

import android.view.accessibility.AccessibilityNodeInfo
import com.focusguard.app.rules.Rules

/**
 * Detects the YouTube Shorts player using the candidate selectors in [Rules].
 *
 * Only visible nodes count. Generic "Shorts" labels are never trusted on their own.
 */
class YouTubeHandler : AppHandler {
    override val packageName: String = Rules.YOUTUBE_PACKAGE

    override fun shouldBlock(root: AccessibilityNodeInfo): Boolean {
        if (root.isVisibleToUser && root.isStrongShortsSignal()) return true

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        root.addChildrenTo(pending)
        var supportingMatches = 0

        try {
            while (pending.isNotEmpty()) {
                val node = pending.removeLast()
                try {
                    if (node.isVisibleToUser) {
                        if (node.isStrongShortsSignal()) return true
                        if (node.isSupportingShortsSignal()) {
                            supportingMatches++
                            if (supportingMatches >= Rules.YOUTUBE_SHORTS_MIN_SUPPORTING_NODES) {
                                return true
                            }
                        }
                    }
                    node.addChildrenTo(pending)
                } finally {
                    node.recycle()
                }
            }
        } finally {
            while (pending.isNotEmpty()) {
                pending.removeLast().recycle()
            }
        }
        return false
    }

    private fun AccessibilityNodeInfo.isStrongShortsSignal(): Boolean =
        resourceIdName() in Rules.YOUTUBE_SHORTS_VIEW_IDS ||
            classNameMatches(Rules.YOUTUBE_SHORTS_CLASS_NAME_SIGNALS) ||
            descriptionMatches(Rules.YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS)

    private fun AccessibilityNodeInfo.isSupportingShortsSignal(): Boolean =
        resourceIdName() in Rules.YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS

    private fun AccessibilityNodeInfo.resourceIdName(): String? =
        viewIdResourceName?.substringAfterLast('/')

    private fun AccessibilityNodeInfo.classNameMatches(signals: Set<String>): Boolean =
        signals.isNotEmpty() && className?.toString() in signals

    private fun AccessibilityNodeInfo.descriptionMatches(signals: Set<String>): Boolean {
        if (signals.isEmpty()) return false
        val description = contentDescription?.toString()?.trim() ?: return false
        return signals.any { signal -> signal.equals(description, ignoreCase = true) }
    }
}

private fun AccessibilityNodeInfo.addChildrenTo(destination: ArrayDeque<AccessibilityNodeInfo>) {
    for (index in childCount - 1 downTo 0) {
        getChild(index)?.let { child -> destination.addLast(child) }
    }
}
