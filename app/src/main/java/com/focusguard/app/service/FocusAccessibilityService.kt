@file:Suppress("DEPRECATION")

package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.focusguard.app.data.FocusPreferences
import com.focusguard.app.data.FocusSettings
import com.focusguard.app.debug.NodeTreeDumper
import com.focusguard.app.rules.Rules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class FocusAccessibilityService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val youtubeHandler = YouTubeHandler()
    private val instagramHandler = InstagramHandler()
    private val handlers: Map<String, AppHandler> = mapOf(
        youtubeHandler.packageName to youtubeHandler,
        instagramHandler.packageName to instagramHandler,
    )
    private val shelfOverlay by lazy { ShortsShelfOverlay(this) }

    @Volatile
    private var settings = FocusSettings()

    // Main-thread event-loop state.
    private var scanScheduled = false
    private var pendingPackage: String? = null
    private var pendingEventType = 0
    private var lastScanAt = 0L
    private var lastBackAt = 0L
    private var waitingForShortsToClose = false
    private var consecutiveBacks = 0
    private var backLimitLogged = false
    private var lastDumpAt = 0L
    private var lastPlayerLogKey: String? = null
    private var lastTabLogKey: String? = null
    private var lastShelfLogKey: String? = null
    private var overlayWatchdogScheduled = false

    private val scanRunnable = Runnable { runScheduledScan() }
    private val overlayWatchdogRunnable = Runnable { runOverlayWatchdog() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope.launch {
            FocusPreferences.settings(this@FocusAccessibilityService).collect { updated ->
                settings = updated
                if (!updated.coverShortsShelf || updated.isPaused()) {
                    val reason = if (!updated.coverShortsShelf) {
                        "cover toggle is off"
                    } else {
                        "blocking is paused"
                    }
                    mainHandler.post {
                        hideOverlayIfShowing(reason, updated.debugMode)
                    }
                }
                if (!updated.debugMode) {
                    mainHandler.post { resetRuleMatchLogState() }
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName !in handlers) return
        if (!isSupportedEventType(event.eventType)) return

        val current = settings
        if (!current.debugMode && !current.blockYoutubeShorts && !current.coverShortsShelf) {
            return
        }

        pendingPackage = packageName
        pendingEventType = event.eventType
        scheduleScan()
    }

    private fun isSupportedEventType(eventType: Int): Boolean =
        eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED

    /**
     * Coalesces bursts of scroll/content events to one scan per [SCAN_INTERVAL_MS].
     * The last event is always processed because every event reschedules the trailing work.
     * This keeps overlay movement (and tree walks) bounded while remaining responsive.
     */
    private fun scheduleScan() {
        if (scanScheduled) return
        val delayMs = (SCAN_INTERVAL_MS - (SystemClock.uptimeMillis() - lastScanAt))
            .coerceAtLeast(0L)
        scanScheduled = true
        mainHandler.postDelayed(scanRunnable, delayMs)
    }

    private fun runScheduledScan() {
        scanScheduled = false
        lastScanAt = SystemClock.uptimeMillis()
        val packageName = pendingPackage ?: return
        pendingPackage = null
        handleScan(packageName, pendingEventType)
    }

    private fun handleScan(packageName: String, eventType: Int) {
        val current = settings
        val root = rootInActiveWindow
        if (root == null) {
            hideOverlayIfShowing("active window unavailable", current.debugMode)
            return
        }

        try {
            if (root.packageName?.toString() != packageName) {
                hideOverlayIfShowing(
                    "active window is not $packageName",
                    current.debugMode,
                )
                return
            }

            val now = SystemClock.uptimeMillis()
            when (packageName) {
                Rules.INSTAGRAM_PACKAGE -> handleInstagram(root, eventType, current, now)
                Rules.YOUTUBE_PACKAGE -> handleYouTube(root, eventType, current, now)
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Accessibility event could not be handled", error)
            hideOverlayIfShowing("accessibility handling error", current.debugMode)
        } finally {
            root.recycle()
        }
    }

    private fun handleInstagram(
        root: AccessibilityNodeInfo,
        eventType: Int,
        current: FocusSettings,
        now: Long,
    ) {
        if (current.debugMode) maybeDumpTree(root, Rules.INSTAGRAM_PACKAGE, eventType, now)
        waitingForShortsToClose = false
        hideOverlayIfShowing("Instagram is active", current.debugMode)
    }

    private fun handleYouTube(
        root: AccessibilityNodeInfo,
        eventType: Int,
        current: FocusSettings,
        now: Long,
    ) {
        val debug = current.debugMode
        val paused = current.isPaused()
        val blockingActive = current.blockYoutubeShorts && !paused
        val coverActive = current.coverShortsShelf && !paused

        if (debug) maybeDumpTree(root, Rules.YOUTUBE_PACKAGE, eventType, now)

        if (!debug && !blockingActive && !coverActive) {
            waitingForShortsToClose = false
            hideOverlayIfShowing("blocking and cover are inactive", debug = false)
            return
        }

        val detection = youtubeHandler.detect(
            root = root,
            detectShorts = debug || blockingActive || coverActive,
            detectShelf = debug || coverActive,
        )
        logRuleMatches(detection, debug)

        val onShorts = detection.isOnShorts
        if (!coverActive) {
            hideOverlayIfShowing("cover toggle is off", debug)
        } else if (onShorts) {
            hideOverlayIfShowing("Shorts player is on screen", debug)
        } else {
            val shelfMatch = detection.shortsShelf
            if (shelfMatch == null) {
                hideOverlayIfShowing("Shorts shelf not found", debug)
            } else {
                val overlayBounds = shelfOverlayBounds(
                    shelfMatch.bounds,
                    detection.bottomNavBounds,
                )
                if (shelfOverlay.showOrUpdate(overlayBounds, debug)) {
                    scheduleOverlayWatchdog()
                } else {
                    cancelOverlayWatchdog()
                }
            }
        }

        if (!blockingActive) {
            waitingForShortsToClose = false
            return
        }

        // A real pause between Shorts episodes clears the burst counter. This is a
        // time-based reset, not a timer, so it needs no background work.
        if (lastBackAt != 0L && now - lastBackAt >= BACK_BURST_RESET_MS) {
            consecutiveBacks = 0
            backLimitLogged = false
        }

        if (!onShorts) {
            waitingForShortsToClose = false
            return
        }

        val cooldownElapsed = lastBackAt == 0L || now - lastBackAt >= BACK_COOLDOWN_MS
        if (waitingForShortsToClose || !cooldownElapsed) return

        if (consecutiveBacks >= MAX_CONSECUTIVE_BACKS) {
            waitingForShortsToClose = true
            return
        }

        val matchedRule = detection.shortsPlayer ?: detection.shortsTab ?: return
        waitingForShortsToClose = true
        lastBackAt = now
        val wentBack = performGlobalAction(GLOBAL_ACTION_BACK)
        Log.i(
            TAG,
            "Shorts detected rule=${matchedRule.ruleName}; GLOBAL_ACTION_BACK=$wentBack",
        )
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
        }
    }

    /**
     * Shorts content can extend under YouTube's own bottom navigation bar. Stop the cover
     * at the top of that bar so Home/Shorts/Subscriptions/You remain visible and usable.
     */
    private fun shelfOverlayBounds(shelfBounds: Rect, bottomNavBounds: Rect?): Rect {
        val bounds = Rect(shelfBounds)
        if (bottomNavBounds != null &&
            bottomNavBounds.width() > 0 &&
            bottomNavBounds.height() > 0 &&
            Rect.intersects(bounds, bottomNavBounds)
        ) {
            bounds.bottom = bounds.bottom.coerceAtMost(bottomNavBounds.top)
        }
        return bounds
    }

    private fun maybeDumpTree(
        root: AccessibilityNodeInfo,
        packageName: String,
        eventType: Int,
        now: Long,
    ) {
        if (now - lastDumpAt < DEBUG_DUMP_INTERVAL_MS) return
        lastDumpAt = now
        NodeTreeDumper.dump(root, packageName, eventType)
    }

    /**
     * Debug-only rule trace. A line is emitted when a match first appears or its rule,
     * view ID, or detail changes, so a short-lived Shorts screen is never hidden behind a
     * time-based throttle. The tree dump remains separately throttled.
     */
    private fun logRuleMatches(detection: YouTubeDetection, debug: Boolean) {
        if (!debug) {
            resetRuleMatchLogState()
            return
        }

        val player = detection.shortsPlayer
        val playerKey = player?.logKey()
        if (playerKey != lastPlayerLogKey) {
            lastPlayerLogKey = playerKey
            if (player != null) logMatch("player", player)
        }

        val tab = detection.shortsTab
        val tabKey = tab?.logKey()
        if (tabKey != lastTabLogKey) {
            lastTabLogKey = tabKey
            if (tab != null) logMatch("tab", tab)
        }

        val shelf = detection.shortsShelf
        val shelfKey = shelf?.logKey()
        if (shelfKey != lastShelfLogKey) {
            lastShelfLogKey = shelfKey
            if (shelf != null) logMatch("shelf", shelf)
        }
    }

    private fun resetRuleMatchLogState() {
        lastPlayerLogKey = null
        lastTabLogKey = null
        lastShelfLogKey = null
    }

    private fun RuleMatch.logKey(): String = "$ruleName|${viewId ?: "-"}|$detail"

    private fun logMatch(kind: String, match: RuleMatch) {
        Log.d(
            NodeTreeDumper.TAG,
            "rule matched kind=$kind rule=${match.ruleName}" +
                " viewId=${match.viewId ?: "-"}" +
                " detail=${match.detail}" +
                " bounds=${match.bounds.toShortString()}",
        )
    }

    private fun hideOverlayIfShowing(reason: String, debug: Boolean) {
        cancelOverlayWatchdog()
        if (shelfOverlay.isShowing) {
            shelfOverlay.hide(reason, debug)
        }
    }

    private fun scheduleOverlayWatchdog() {
        if (overlayWatchdogScheduled) return
        overlayWatchdogScheduled = true
        mainHandler.postDelayed(overlayWatchdogRunnable, OVERLAY_WATCHDOG_INTERVAL_MS)
    }

    private fun cancelOverlayWatchdog() {
        overlayWatchdogScheduled = false
        mainHandler.removeCallbacks(overlayWatchdogRunnable)
    }

    /**
     * The service only receives events from YouTube and Instagram (see the XML package
     * filter), so a launcher/other-app transition produces no event here. While a cover is
     * visible, this lightweight 100 ms watchdog checks only the active window's package.
     * It removes the overlay when YouTube is no longer active and does not walk the tree.
     */
    private fun runOverlayWatchdog() {
        overlayWatchdogScheduled = false
        if (!shelfOverlay.isShowing) return

        val current = settings
        if (!current.coverShortsShelf || current.isPaused()) {
            val reason = if (!current.coverShortsShelf) {
                "cover toggle is off"
            } else {
                "blocking is paused"
            }
            hideOverlayIfShowing(reason, current.debugMode)
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            hideOverlayIfShowing("active window unavailable", current.debugMode)
            return
        }
        val rootPackage = root.packageName?.toString()
        root.recycle()
        if (rootPackage != Rules.YOUTUBE_PACKAGE) {
            hideOverlayIfShowing("left YouTube", current.debugMode)
            return
        }
        scheduleOverlayWatchdog()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        shelfOverlay.refreshConfiguration()
    }

    override fun onInterrupt() {
        waitingForShortsToClose = false
        hideOverlayIfShowing("service interrupted", settings.debugMode)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearMainThreadWork("service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearMainThreadWork("service destroyed")
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun clearMainThreadWork(reason: String) {
        pendingPackage = null
        scanScheduled = false
        mainHandler.removeCallbacks(scanRunnable)
        waitingForShortsToClose = false
        hideOverlayIfShowing(reason, settings.debugMode)
    }

    companion object {
        private const val TAG = "FocusGuard"
        private const val BACK_COOLDOWN_MS = 1_000L
        private const val BACK_BURST_RESET_MS = 15_000L
        private const val MAX_CONSECUTIVE_BACKS = 3
        private const val DEBUG_DUMP_INTERVAL_MS = 800L
        private const val SCAN_INTERVAL_MS = 32L
        private const val OVERLAY_WATCHDOG_INTERVAL_MS = 100L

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
