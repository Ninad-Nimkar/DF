@file:Suppress("DEPRECATION")

package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.focusguard.app.R
import com.focusguard.app.debug.NodeTreeDumper
import com.focusguard.app.rules.Rules

/**
 * Owns the single touch-through cover window for the YouTube Shorts shelf.
 *
 * The window uses [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY], which is
 * available to an accessibility service without SYSTEM_ALERT_WINDOW. It is never focusable
 * and never touchable, so scrolling and taps go straight through to YouTube.
 *
 * All methods must be called on the service's main thread.
 */
class ShortsShelfOverlay(private val service: AccessibilityService) {
    private val windowManager: WindowManager =
        service.getSystemService(WindowManager::class.java)

    private var coverView: View? = null
    private var currentBounds: Rect? = null
    private var screenBounds = Rect()
    private var coverColor: Int = 0
    private var nextAddAttemptUptimeMs = 0L

    val isShowing: Boolean
        get() = coverView != null

    init {
        refreshConfiguration()
    }

    /** Re-reads the display size and light/dark color after a configuration change. */
    fun refreshConfiguration() {
        screenBounds = readScreenBounds()
        coverColor = service.getColor(R.color.shorts_shelf_cover)
        coverView?.setBackgroundColor(coverColor)
    }

    /**
     * Shows or moves the cover for [rawBounds]. Returns true when the overlay is visible.
     *
     * Invalid, off-screen, too-narrow, or too-tall bounds remove any existing cover and
     * return false. When this returns false the caller should not assume a cover is shown.
     */
    fun showOrUpdate(rawBounds: Rect, debug: Boolean): Boolean {
        val visibleBounds = fitToScreen(rawBounds)
        if (visibleBounds == null) {
            hide("invalid shelf bounds", debug)
            return false
        }

        val existingView = coverView
        if (existingView == null) {
            val now = SystemClock.uptimeMillis()
            if (now < nextAddAttemptUptimeMs) return false
            val newView = View(service).apply { setBackgroundColor(coverColor) }
            try {
                windowManager.addView(newView, buildLayoutParams(visibleBounds))
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not add shelf overlay", error)
                nextAddAttemptUptimeMs = now + ADD_RETRY_BACKOFF_MS
                return false
            }
            nextAddAttemptUptimeMs = 0L
            coverView = newView
            currentBounds = Rect(visibleBounds)
            if (debug) {
                Log.d(
                    NodeTreeDumper.TAG,
                    "overlay shown bounds=${visibleBounds.toShortString()}",
                )
            }
            return true
        }

        if (currentBounds == visibleBounds) return true
        try {
            windowManager.updateViewLayout(existingView, buildLayoutParams(visibleBounds))
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not update shelf overlay", error)
            hide("overlay update failed", debug)
            return false
        }
        currentBounds = Rect(visibleBounds)
        return true
    }

    /** Removes the cover if it exists and optionally logs the removal in Debug mode. */
    fun hide(reason: String, debug: Boolean) {
        val view = coverView ?: return
        coverView = null
        currentBounds = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not remove shelf overlay", error)
        }
        if (debug) {
            Log.d(NodeTreeDumper.TAG, "overlay removed reason=$reason")
        }
    }

    private fun fitToScreen(rawBounds: Rect): Rect? {
        if (rawBounds.width() <= 0 || rawBounds.height() <= 0) return null
        if (screenBounds.width() <= 0 || screenBounds.height() <= 0) return null

        val visible = Rect(rawBounds)
        if (!visible.intersect(screenBounds)) return null
        if (visible.width() <= 0 || visible.height() <= 0) return null

        // Fail safe: a real shelf is wide but not most of the screen's height. Reject
        // implausible rectangles instead of drawing a cover over the wrong content.
        if (visible.width() < screenBounds.width() * Rules.YOUTUBE_SHORTS_SHELF_MIN_WIDTH_FRACTION) {
            return null
        }
        if (visible.height() > screenBounds.height() * Rules.YOUTUBE_SHORTS_SHELF_MAX_HEIGHT_FRACTION) {
            return null
        }
        return visible
    }

    private fun buildLayoutParams(bounds: Rect): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            bounds.width(),
            bounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bounds.left
            y = bounds.top
        }

    private fun readScreenBounds(): Rect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect(windowManager.currentWindowMetrics.bounds)
        } else {
            val metrics = DisplayMetrics()
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
        }

    private companion object {
        const val TAG = "FocusGuard"
        const val ADD_RETRY_BACKOFF_MS = 2_000L
    }
}
