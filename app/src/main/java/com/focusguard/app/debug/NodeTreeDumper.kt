@file:Suppress("DEPRECATION")

package com.focusguard.app.debug

import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Writes the accessibility node tree to Logcat with tag "FocusGuardDump".
 *
 * This is debug-only and locally scoped. It logs visible on-screen text, so turn it off
 * when you are done inspecting an app.
 */
object NodeTreeDumper {
    const val TAG = "FocusGuardDump"
    private const val MAX_NODES = 1200
    private const val MAX_DEPTH = 50
    private const val MAX_FIELD_LENGTH = 200

    /**
     * Logs [root] and its descendants. [root] remains owned by the caller and is not recycled;
     * every other node is recycled before this function returns.
     */
    fun dump(root: AccessibilityNodeInfo, packageName: String, eventType: Int) {
        Log.d(
            TAG,
            "===== $packageName | ${AccessibilityEvent.eventTypeToString(eventType)} =====",
        )

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var logged = 0

        while (stack.isNotEmpty() && logged < MAX_NODES) {
            val (node, depth) = stack.removeLast()
            try {
                val indent = "  ".repeat(depth.coerceAtMost(20))
                Log.d(
                    TAG,
                    "$indent[$logged] class=${node.className ?: "-"}" +
                        " id=${node.viewIdResourceName ?: "-"}" +
                        " desc=${oneLine(node.contentDescription)}" +
                        " text=${oneLine(node.text)}" +
                        " visible=${node.isVisibleToUser}",
                )
                logged++

                if (depth < MAX_DEPTH) {
                    for (index in node.childCount - 1 downTo 0) {
                        node.getChild(index)?.let { child ->
                            stack.addLast(child to (depth + 1))
                        }
                    }
                }
            } finally {
                if (node !== root) node.recycle()
            }
        }

        if (stack.isNotEmpty()) {
            Log.d(TAG, "===== truncated at $MAX_NODES nodes =====")
            while (stack.isNotEmpty()) {
                val (node, _) = stack.removeLast()
                if (node !== root) node.recycle()
            }
        }
    }

    private fun oneLine(value: CharSequence?): String {
        if (value.isNullOrEmpty()) return "-"
        val cleaned = value.toString()
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        return if (cleaned.length <= MAX_FIELD_LENGTH) {
            cleaned
        } else {
            cleaned.take(MAX_FIELD_LENGTH) + "…"
        }
    }
}
