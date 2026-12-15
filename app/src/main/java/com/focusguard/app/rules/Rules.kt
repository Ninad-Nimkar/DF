package com.focusguard.app.rules

/**
 * All screen-detection selectors live in this file.
 *
 * IMPORTANT: every selector below is a CANDIDATE, VERIFY ON DEVICE.
 * Nothing here has been confirmed against a current YouTube release. Use Debug mode
 * (Logcat tag "FocusGuardDump") to inspect the real node tree, then update these lists.
 *
 * Resource IDs are matched by the part after the final '/'. For example,
 * "com.google.android.youtube:id/reel_recycler" matches "reel_recycler".
 */
object Rules {
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val INSTAGRAM_PACKAGE = "com.instagram.android"

    // ---------------------------------------------------------------------------------
    // Shorts player (V1)
    // ---------------------------------------------------------------------------------

    // CANDIDATES, VERIFY ON DEVICE.
    // One visible node with any of these resource IDs is enough to treat the screen as Shorts.
    val YOUTUBE_SHORTS_VIEW_IDS: Set<String> = setOf(
        "reel_recycler",
        "reel_watch_fragment_root",
        "reel_player_page_container",
        "shorts_player_container",
    )

    // CANDIDATES, VERIFY ON DEVICE.
    // Weaker Shorts-only IDs. Several must be visible together before they count.
    val YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS: Set<String> = setOf(
        "reel_progress_bar",
        "reel_action_bar",
        "reel_channel_bar",
        "reel_watch_engagement_bar",
        "reel_watch_player",
        "reel_watch_scrubber",
    )
    const val YOUTUBE_SHORTS_MIN_SUPPORTING_NODES = 2

    // CANDIDATES, VERIFY ON DEVICE.
    // Exact, case-insensitive content descriptions that appear ONLY on the Shorts player.
    // Deliberately empty: "Shorts" also appears on the YouTube home tab and Shorts shelf,
    // so adding it here would block the home screen.
    // Example, only after verifying it on your device: "Shorts player"
    val YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS: Set<String> = setOf()

    // CANDIDATES, VERIFY ON DEVICE.
    // Fully-qualified class names that appear ONLY on the Shorts player.
    // Deliberately empty until a player-only class is confirmed in Debug mode.
    // Example, only after verifying it on your device:
    // "com.google.android.youtube.shorts.ShortsPlayerView"
    val YOUTUBE_SHORTS_CLASS_NAME_SIGNALS: Set<String> = setOf()

    // ---------------------------------------------------------------------------------
    // Shorts bottom-tab fallback (V2)
    // ---------------------------------------------------------------------------------

    // CANDIDATES, VERIFY ON DEVICE.
    // If the V1 player IDs are missing, Focus also treats a visible, SELECTED bottom-nav
    // node with one of these IDs as being on the Shorts screen. The selected-state check is
    // required so the unselected tab while browsing the home feed is not enough.
    // Seeded from public YouTube Shorts filter identifiers, not verified against this build.
    val YOUTUBE_SHORTS_TAB_VIEW_IDS: Set<String> = setOf(
        "shorts_pivot_item",
    )

    // ---------------------------------------------------------------------------------
    // Shorts shelf cover (V2, experimental)
    // ---------------------------------------------------------------------------------

    // CANDIDATES, VERIFY ON DEVICE.
    // Container candidates for the horizontal Shorts shelf on the home feed and in the
    // watch page's related section. Each visible candidate must also contain at least
    // YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES visible supporting nodes. If more than one
    // valid candidate remains, Focus uses the largest one only when every other candidate
    // is nested inside it; otherwise it treats detection as uncertain and shows no overlay.
    // Seeded from public YouTube Shorts filter identifiers, not verified against this build.
    val YOUTUBE_SHORTS_SHELF_VIEW_IDS: Set<String> = setOf(
        "shorts_shelf",
        "inline_shorts",
        "shorts_grid",
    )

    // CANDIDATES, VERIFY ON DEVICE.
    // Visible nodes that corroborate a shelf container. These are cells/children inside
    // the shelf, not blocks to draw by themselves.
    val YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS: Set<String> = setOf(
        "shorts_video_cell",
    )
    const val YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES = 1

    // CANDIDATES, VERIFY ON DEVICE.
    // Fallback for the common case where YouTube exposes no shelf container view ID at all:
    // individual Shorts cards in a shelf expose labels ending in " - play Short" (English
    // UI, observed on YouTube 20.10.41). These are suffixes, matched case-insensitively;
    // punctuation before the words is intentionally not part of the rule.
    // At least YOUTUBE_SHORTS_ITEM_MIN_CARDS visible cards are required before the cover is
    // calculated from their combined bounds.
    // Examples from observed nodes:
    //   "#animatedcartoon - play Short"
    //   "Practice session ... - play Short"
    val YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES: Set<String> = setOf(
        "play Short",
    )
    const val YOUTUBE_SHORTS_ITEM_MIN_CARDS = 2

    // CANDIDATES, VERIFY ON DEVICE.
    // The app's own bottom navigation bar (observed as "pivot_bar" on YouTube 20.10.41).
    // Shelf-cover bounds are clipped to stop above this bar so the Home/Shorts tabs remain
    // visible and usable while the shelf is covered.
    val YOUTUBE_BOTTOM_NAV_VIEW_IDS: Set<String> = setOf(
        "pivot_bar",
    )

    // CANDIDATES, VERIFY ON DEVICE.
    // Optional extra strong shelf signals. Keep empty unless a description/class has been
    // confirmed to identify the whole shelf container and nothing else. The bottom-tab
    // "Shorts" description is NOT player/shelf container evidence.
    val YOUTUBE_SHORTS_SHELF_CONTENT_DESCRIPTION_SIGNALS: Set<String> = setOf()
    val YOUTUBE_SHORTS_SHELF_CLASS_NAME_SIGNALS: Set<String> = setOf()

    // Safety thresholds for the cover rectangle. These are heuristics, not selectors:
    // reject obviously wrong bounds so Focus shows no overlay rather than covering the
    // whole screen or a tiny fragment. Adjust only after verifying on a real phone.
    const val YOUTUBE_SHORTS_SHELF_MIN_WIDTH_FRACTION = 0.4f
    const val YOUTUBE_SHORTS_SHELF_MAX_HEIGHT_FRACTION = 0.65f
}
