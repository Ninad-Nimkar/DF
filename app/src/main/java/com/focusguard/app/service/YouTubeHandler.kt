@file:Suppress("DEPRECATION")

package com.focusguard.app.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.focusguard.app.rules.Rules

/** A node matched by one named rule. Bounds are copied before the node is recycled. */
data class RuleMatch(
    val ruleName: String,
    val viewId: String?,
    val detail: String,
    val bounds: Rect,
)

/**
 * What the current YouTube window contains. [shortsShelf] is independent of the Shorts
 * player/tab fields; the service decides whether an overlay is safe to show.
 */
data class YouTubeDetection(
    val shortsPlayer: RuleMatch? = null,
    val shortsTab: RuleMatch? = null,
    val shortsShelf: RuleMatch? = null,
    val bottomNavBounds: Rect? = null,
) {
    val isOnShorts: Boolean
        get() = shortsPlayer != null || shortsTab != null
}

/**
 * Detects YouTube Shorts using the candidate selectors in [Rules].
 *
 * Only visible nodes count. The V1 Shorts-player rules still decide the primary blocking
 * target; a selected Shorts bottom tab is a fallback. Shelf detection is separate and is
 * corroborated by supporting cell nodes and consistency checks before it returns bounds.
 *
 * The caller owns [AccessibilityNodeInfo] root nodes. This class never recycles roots.
 */
class YouTubeHandler : AppHandler {
    override val packageName: String = Rules.YOUTUBE_PACKAGE

    override fun shouldBlock(root: AccessibilityNodeInfo): Boolean {
        val detection = detect(root, detectShorts = true, detectShelf = false)
        return detection.shortsPlayer != null || detection.shortsTab != null
    }

    /**
     * Walks the visible node tree once. Set [detectShorts] for player/tab detection and
     * [detectShelf] for shelf-candidate detection. Each detected [RuleMatch] copies its
     * bounds at match time.
     */
    fun detect(
        root: AccessibilityNodeInfo,
        detectShorts: Boolean,
        detectShelf: Boolean,
    ): YouTubeDetection {
        if (!detectShorts && !detectShelf) return YouTubeDetection()

        val shelfCandidates = mutableListOf<ShelfCandidate>()
        val shortsCardBounds = mutableListOf<Rect>()
        var bottomNavBounds: Rect? = null
        var playerMatch: RuleMatch? = null
        var tabMatch: RuleMatch? = null
        var playerSupportHits = 0

        fun inspect(node: AccessibilityNodeInfo): Boolean {
            if (!node.isVisibleToUser) return false

            var keepNode = false
            if (detectShorts) {
                if (playerMatch == null) {
                    val strongMatch = node.strongShortsPlayerMatch()
                    if (strongMatch != null) {
                        playerMatch = strongMatch
                    } else if (node.resourceIdName() in Rules.YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS) {
                        playerSupportHits++
                        if (playerSupportHits >= Rules.YOUTUBE_SHORTS_MIN_SUPPORTING_NODES) {
                            playerMatch = node.toRuleMatch(
                                ruleName = "YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS",
                                detail = "supporting=$playerSupportHits",
                            )
                        }
                    }
                }
                if (playerMatch == null && tabMatch == null && node.isSelectedShortsTab()) {
                    tabMatch = node.toRuleMatch(
                        ruleName = "YOUTUBE_SHORTS_TAB_VIEW_IDS",
                        detail = "selected=true",
                    )
                }
            }

            if (detectShelf) {
                val shelfMatch = node.strongShortsShelfMatch()
                if (shelfMatch != null) {
                    shelfCandidates.add(ShelfCandidate(node, shelfMatch))
                    keepNode = true
                }
                if (node.matchesShortsCardDescription()) {
                    val cardBounds = Rect()
                    node.getBoundsInScreen(cardBounds)
                    if (cardBounds.width() > 0 && cardBounds.height() > 0) {
                        shortsCardBounds.add(cardBounds)
                    }
                }
                if (bottomNavBounds == null &&
                    node.resourceIdName() in Rules.YOUTUBE_BOTTOM_NAV_VIEW_IDS
                ) {
                    val navBounds = Rect()
                    node.getBoundsInScreen(navBounds)
                    if (navBounds.width() > 0 && navBounds.height() > 0) {
                        bottomNavBounds = navBounds
                    }
                }
            }
            return keepNode
        }

        inspect(root)
        val stopImmediately = playerMatch != null && !detectShelf
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        if (!stopImmediately) root.addChildrenTo(pending)

        var stop = stopImmediately
        try {
            while (pending.isNotEmpty() && !stop) {
                val node = pending.removeLast()
                var keepNode = false
                try {
                    keepNode = inspect(node)
                    node.addChildrenTo(pending)
                    if (detectShorts && !detectShelf && playerMatch != null) stop = true
                } finally {
                    if (!keepNode) node.recycle()
                }
            }
        } finally {
            while (pending.isNotEmpty()) {
                pending.removeLast().recycle()
            }
        }

        val containerMatch = if (detectShelf && shelfCandidates.isNotEmpty()) {
            try {
                selectShelfMatch(shelfCandidates)
            } finally {
                for (candidate in shelfCandidates) {
                    if (candidate.node !== root) candidate.node.recycle()
                }
            }
        } else {
            null
        }
        val shelfMatch = containerMatch ?: if (detectShelf) {
            unionShortsCards(shortsCardBounds)
        } else {
            null
        }

        return YouTubeDetection(
            shortsPlayer = playerMatch,
            shortsTab = tabMatch,
            shortsShelf = shelfMatch,
            bottomNavBounds = bottomNavBounds,
        )
    }

    /**
     * Chooses one confident shelf container. A candidate needs visible supporting cells.
     * The largest candidate wins only when every other valid candidate is nested inside it;
     * disjoint valid candidates are treated as uncertain, so the overlay stays hidden.
     */
    private fun selectShelfMatch(candidates: List<ShelfCandidate>): RuleMatch? {
        val valid = candidates.filter { candidate ->
            val bounds = candidate.match.bounds
            bounds.width() > 0 &&
                bounds.height() > 0 &&
                candidate.node.hasSupportingShelfNodes(Rules.YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES)
        }
        if (valid.isEmpty()) return null

        val byArea = valid.sortedByDescending { candidate ->
            candidate.match.bounds.width().toLong() * candidate.match.bounds.height().toLong()
        }
        val chosen = byArea.first()
        val everyOtherIsNested = byArea.drop(1).all { other ->
            chosen.match.bounds.contains(other.match.bounds)
        }
        return if (everyOtherIsNested) chosen.match else null
    }

    /**
     * Fallback for YouTube builds that expose no shelf container ID: individual Shorts cards
     * are identified by their " - play Short" accessibility-label suffix, and the cover is
     * drawn over their combined visible bounds. One card alone is too ambiguous to cover, so
     * at least YOUTUBE_SHORTS_ITEM_MIN_CARDS are required.
     */
    private fun unionShortsCards(cardBounds: List<Rect>): RuleMatch? {
        if (cardBounds.size < Rules.YOUTUBE_SHORTS_ITEM_MIN_CARDS) return null
        val union = Rect(cardBounds.first())
        for (index in 1 until cardBounds.size) {
            union.union(cardBounds[index])
        }
        if (union.width() <= 0 || union.height() <= 0) return null
        return RuleMatch(
            ruleName = "YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES",
            viewId = null,
            detail = "cards=${cardBounds.size}",
            bounds = union,
        )
    }

    private fun AccessibilityNodeInfo.strongShortsPlayerMatch(): RuleMatch? {
        val idName = resourceIdName()
        return when {
            idName in Rules.YOUTUBE_SHORTS_VIEW_IDS -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_VIEW_IDS",
                detail = idName ?: "-",
            )
            classNameMatches(Rules.YOUTUBE_SHORTS_CLASS_NAME_SIGNALS) -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_CLASS_NAME_SIGNALS",
                detail = "class=${className ?: "-"}",
            )
            descriptionMatches(Rules.YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS) -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS",
                detail = "desc=${contentDescription ?: "-"}",
            )
            else -> null
        }
    }

    private fun AccessibilityNodeInfo.strongShortsShelfMatch(): RuleMatch? {
        val idName = resourceIdName()
        return when {
            idName in Rules.YOUTUBE_SHORTS_SHELF_VIEW_IDS -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_SHELF_VIEW_IDS",
                detail = idName ?: "-",
            )
            classNameMatches(Rules.YOUTUBE_SHORTS_SHELF_CLASS_NAME_SIGNALS) -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_SHELF_CLASS_NAME_SIGNALS",
                detail = "class=${className ?: "-"}",
            )
            descriptionMatches(Rules.YOUTUBE_SHORTS_SHELF_CONTENT_DESCRIPTION_SIGNALS) -> toRuleMatch(
                ruleName = "YOUTUBE_SHORTS_SHELF_CONTENT_DESCRIPTION_SIGNALS",
                detail = "desc=${contentDescription ?: "-"}",
            )
            else -> null
        }
    }

    private fun AccessibilityNodeInfo.isSelectedShortsTab(): Boolean =
        isSelected && resourceIdName() in Rules.YOUTUBE_SHORTS_TAB_VIEW_IDS

    private fun AccessibilityNodeInfo.matchesShortsCardDescription(): Boolean {
        val suffixes = Rules.YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES
        if (suffixes.isEmpty()) return false
        val description = contentDescription?.toString()?.trim() ?: return false
        return suffixes.any { suffix -> description.endsWith(suffix, ignoreCase = true) }
    }

    /**
     * Checks descendants of a shelf candidate for corroborating visible cells. Descendant
     * nodes are always recycled; the candidate itself is owned by the caller.
     */
    private fun AccessibilityNodeInfo.hasSupportingShelfNodes(minimum: Int): Boolean {
        if (minimum <= 0) return true
        var matches = 0
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        addChildrenTo(pending)
        try {
            while (pending.isNotEmpty()) {
                val node = pending.removeLast()
                try {
                    if (node.isVisibleToUser &&
                        node.resourceIdName() in Rules.YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS
                    ) {
                        matches++
                        if (matches >= minimum) return true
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

    private fun AccessibilityNodeInfo.toRuleMatch(ruleName: String, detail: String): RuleMatch {
        val bounds = Rect()
        getBoundsInScreen(bounds)
        return RuleMatch(
            ruleName = ruleName,
            viewId = viewIdResourceName,
            detail = detail,
            bounds = bounds,
        )
    }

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

private data class ShelfCandidate(
    val node: AccessibilityNodeInfo,
    val match: RuleMatch,
)

private fun AccessibilityNodeInfo.addChildrenTo(destination: ArrayDeque<AccessibilityNodeInfo>) {
    for (index in childCount - 1 downTo 0) {
        getChild(index)?.let { child -> destination.addLast(child) }
    }
}
