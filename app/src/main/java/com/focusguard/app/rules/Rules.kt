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
}
