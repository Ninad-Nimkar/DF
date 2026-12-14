@file:Suppress("DEPRECATION")

package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.focusguard.app.data.FocusPreferences
import com.focusguard.app.data.FocusSettings
import com.focusguard.app.debug.NodeTreeDumper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class FocusAccessibilityService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val handlers: Map<String, AppHandler> =
        listOf(YouTubeHandler(), InstagramHandler()).associateBy { it.packageName }

    @Volatile
    private var settings = FocusSettings()

    private var lastDumpAt = 0L
    private var lastBackAt = 0L
    private var waitingForShortsToClose = false
    private var consecutiveBacks = 0
    private var backLimitLogged = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope.launch {
            FocusPreferences.settings(this@FocusAccessibilityService).collect { updated ->
                settings = updated
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        val handler = handlers[packageName] ?: return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != packageName) return

            val current = settings
            val now = SystemClock.uptimeMillis()

            if (current.debugMode && now - lastDumpAt >= DEBUG_DUMP_INTERVAL_MS) {
                lastDumpAt = now
                NodeTreeDumper.dump(root, packageName, event.eventType)
            }

            if (!current.blockYoutubeShorts || current.isPaused()) {
                waitingForShortsToClose = false
                return
            }

            // A real pause between Shorts episodes clears the burst counter. This is a
            // time-based reset, not a timer, so it needs no background work.
            if (lastBackAt != 0L && now - lastBackAt >= BACK_BURST_RESET_MS) {
                consecutiveBacks = 0
                backLimitLogged = false
            }

            if (!handler.shouldBlock(root)) {
                // Seeing any non-Shorts screen (or Instagram) re-arms blocking.
                waitingForShortsToClose = false
                return
            }

            val cooldownElapsed = lastBackAt == 0L || now - lastBackAt >= BACK_COOLDOWN_MS
            if (waitingForShortsToClose || !cooldownElapsed) return

            // V1's episode latch can still be defeated if the previous screen is also a
            // Shorts screen and a non-Shorts frame is observed between Backs. Cap the
            // burst so a misdetected navigation stack cannot receive Back indefinitely.
            if (consecutiveBacks >= MAX_CONSECUTIVE_BACKS) {
                waitingForShortsToClose = true
                return
            }

            // One Back per Shorts episode. Do not retry while the player is still on screen,
            // otherwise a slow transition or a failed back press could walk the user out of YouTube.
            waitingForShortsToClose = true
            lastBackAt = now
            val wentBack = performGlobalAction(GLOBAL_ACTION_BACK)
            Log.i(TAG, "Shorts detected in $packageName; GLOBAL_ACTION_BACK=$wentBack")
            if (wentBack) {
                consecutiveBacks++
                if (consecutiveBacks >= MAX_CONSECUTIVE_BACKS && !backLimitLogged) {
                    backLimitLogged = true
                    Log.w(
                        TAG,
                        "Consecutive Back limit ($MAX_CONSECUTIVE_BACKS) reached; " +
                            "suppressing further Back actions for " +
                            "${BACK_BURST_RESET_MS / 1_000}s",
                    )
                }
                serviceScope.launch {
                    FocusPreferences.incrementBlockedToday(applicationContext)
                }
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Accessibility event could not be handled", error)
        } finally {
            recycle(root)
        }
    }

    override fun onInterrupt() {
        waitingForShortsToClose = false
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun recycle(node: AccessibilityNodeInfo) {
        node.recycle()
    }

    companion object {
        private const val TAG = "FocusGuard"
        private const val BACK_COOLDOWN_MS = 1_000L
        private const val BACK_BURST_RESET_MS = 15_000L
        private const val MAX_CONSECUTIVE_BACKS = 3
        private const val DEBUG_DUMP_INTERVAL_MS = 800L

        /**
         * True when Focus is enabled in the system's accessibility service list.
         * Settings.Secure is used so the UI can refresh after returning from Settings.
         */
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, FocusAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabledServices.split(':').any { entry ->
                ComponentName.unflattenFromString(entry) == expected
            }
        }
    }
}
