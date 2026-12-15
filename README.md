# Focus

Focus is a personal-use Android app that watches the official YouTube and Instagram apps
through an `AccessibilityService`. V1 closes the YouTube Shorts player with one system Back
action. V2 adds an optional, experimental cover over the Shorts shelf, daily statistics, a
temporary pause, and an extra anti-loop safeguard.

It never modifies YouTube or Instagram, has no Internet permission, and keeps all state on
the device. The app name is **Focus**; the application ID is `com.focusguard.app`.

## V2 scope

- **Core blocking (V1):** when the Shorts player is detected, send one
  `GLOBAL_ACTION_BACK`, with a one-second cooldown and no retry while Shorts remains
  visible.
- **Shorts shelf cover (V2, experimental, default OFF):** detect a Shorts shelf on the
  YouTube home feed and the watch page's related section, and cover its bounds with a
  solid light/dark rectangle drawn through `TYPE_ACCESSIBILITY_OVERLAY`.
- **Shorts bottom-tab fallback (V2):** if the V1 player IDs are missing, a selected Shorts
  bottom-navigation node can still be treated as the Shorts target.
- **Stats (V2):** per-day blocked counts, kept for 30 days, shown as today/this-week totals,
  estimated time saved, and a custom seven-day bar chart.
- **Settings (V2):** "Estimated seconds per Short" (default 30) and a
  "Pause blocking for 15 minutes" toggle with a visible countdown.
- **Reset stats (V2):** a button with a confirmation dialog.
- **Reliability (V2):** a cap of three consecutive Back actions within a 15-second window,
  with a warning log, so a Shorts-to-Shorts back stack cannot loop forever.
- **Debug additions (V2):** Logcat traces for which rule matched, the matched node's
  bounds, and when the shelf overlay is shown or removed.

Instagram remains a stub: Focus still receives Instagram events for Debug mode, but
`InstagramHandler` contains no blocking logic.

## Requirements

- Android Studio with Android SDK Platform 36 and Build-Tools 36.x, or
- JDK 17 or newer and `ANDROID_HOME` pointing at an Android SDK with Platform 36 installed
- An Android 8.0+ (API 26+) phone with the official YouTube and Instagram apps

The project uses Gradle 9.4.1 (wrapper), Android Gradle Plugin 9.2.1, Kotlin 2.2.10, and
Compose BOM 2025.10.01. AGP 9 compiles Kotlin itself, so there is no separate
`kotlin-android` plugin.

## Build and install

From the repository root:

```powershell
# Windows
.\gradlew.bat assembleDebug
```

```bash
# macOS / Linux
./gradlew assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it on a USB-debugging-enabled phone:

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in Android Studio and run the `app` configuration. V2 is intended for
sideloading; no release signing setup is included.

If Gradle cannot find the SDK, set `ANDROID_HOME`, or create an untracked
`local.properties` containing (note the escaped drive colon on Windows):

```properties
sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk
```

## Enable the service

1. Open **Focus** on the phone.
2. Tap **Open accessibility settings**.
3. Find **Focus Shorts blocker** (under **Downloaded apps** on many phones) and enable it.
   Accept Android's accessibility warning.
4. Return to Focus. The status card should say **Accessibility service is on**.
5. Use the controls described below. Blocking and shelf covering are separate toggles.

### Android 13+ "Allow restricted settings"

Android 13 and newer can prevent sideloaded apps from enabling accessibility services. If
Android will not let you enable Focus:

1. Open the Focus app once so it appears in Settings.
2. Go to **Settings → Apps → Focus**.
3. Tap the **three-dot menu** and choose **Allow restricted settings**.
4. Return to **Settings → Accessibility** and enable **Focus Shorts blocker**.

The exact menu labels vary by phone maker. On some devices the "Allow restricted settings"
item only becomes available after you have first tried to enable the service and seen the
restricted-settings message.

## Controls

| Control | Default | What it does |
|---|---|---|
| **Block YouTube Shorts** | Off | Sends one system Back when the Shorts player (or the selected Shorts-tab fallback) is detected. |
| **Cover Shorts shelf** | Off | Experimental. Detects a Shorts shelf and draws an opaque, touch-through rectangle over its bounds. |
| **Pause blocking for 15 minutes** | Off | Temporarily suspends both the automatic Back and the shelf cover. The toggle shows a live `mm:ss` countdown while Focus is open. The deadline is persisted in DataStore. |
| **Estimated seconds per Short** | 30 | Numeric field, 1–600 seconds. Used only for the time-saved estimates; changing it recalculates the displayed estimates. |
| **Debug mode** | Off | Writes the node tree, matched rules, bounds, and overlay lifecycle to Logcat under `FocusGuardDump`. |
| **Reset stats** | — | Asks for confirmation, then clears the 30-day history. Toggles, pause state, and the estimate setting are kept. |

A fresh install starts with every toggle off. Enabling the accessibility service by itself
does not start blocking or drawing overlays until you turn on the relevant toggle.

Pause is a full blocking pause: while it is active, neither the automatic Back nor the
shelf cover runs. Pausing happens from the Focus app, so the countdown is visible there;
the service enforces the deadline independently using the persisted timestamp. When a
pause expires, normal behavior resumes on the next YouTube accessibility event rather than
from a background timer.

## How Shorts blocking works

- The service config listens for `typeWindowStateChanged`, `typeWindowContentChanged`, and
  `typeViewScrolled`, with `typeViewScrolled` added for shelf movement updates.
- Events from YouTube and Instagram are coalesced into at most one scan every 32 ms. The
  latest pending event is always processed, so a short-lived window change is not lost to a
  simple time throttle.
- `YouTubeHandler` walks visible nodes and checks the candidate player selectors in
  `Rules.kt`. The V1 player rule is still primary. A visible, **selected** Shorts bottom-tab
  node is a fallback if no player node matches.
- On a match, the service sends `GLOBAL_ACTION_BACK` once. It will not send another Back
  while Shorts is still detected; a non-Shorts screen re-arms it.
- A 1-second cooldown limits rapid re-entry. Separately, at most **three accepted Back
  actions** are allowed within a rolling **15-second** window measured from the last Back
  request. If a fourth would be needed, it is suppressed and one warning is logged under the
  `FocusGuard` tag. Blocking can try again after the 15-second gap once a non-Shorts screen
  has cleared the episode latch. The latch still applies between those Backs.
- A Back that the system rejects is logged and not counted. The daily counter increases
  only after an accepted Back action.
- If the visible previous screen is also a Shorts screen, these guards stop Focus from
  sending Back indefinitely. Focus does not try to repair YouTube's back stack.

## Cover Shorts shelf

This feature is off by default. When it is on, the service:

1. Walks YouTube's visible nodes for a shelf container listed in
   `YOUTUBE_SHORTS_SHELF_VIEW_IDS` (or a configured shelf description/class signal).
2. Requires at least `YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES` (currently 1) visible
   supporting nodes inside that candidate.
3. Rejects candidates with empty bounds. If more than one valid candidate exists, the
   largest one is used only when every other valid candidate is nested inside it; otherwise
   detection is treated as uncertain and nothing is drawn.
4. Reads bounds with `getBoundsInScreen`, clips them to the display, and rejects rectangles
   narrower than 40% of the screen or taller than 65% of it.
5. Shows a solid rectangle in a `TYPE_ACCESSIBILITY_OVERLAY` window. The color is
   `shorts_shelf_cover` from `values/colors.xml` in light mode and
   `values-night/colors.xml` in dark mode.

The overlay window uses:

```text
type:  TYPE_ACCESSIBILITY_OVERLAY
flags: FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN
```

It is not focusable and not touchable, so scrolling and taps pass through to YouTube. It
does **not** use `SYSTEM_ALERT_WINDOW` and adds no overlay permission.

Movement and removal:

- Scroll/content events trigger a re-scan and a layout update at the 32 ms cadence.
- The cover is removed when a Shorts player is detected, the shelf no longer matches, the
  bounds are invalid, Instagram is active, blocking is paused, the cover toggle is off, or
  the service is interrupted, unbound, or destroyed.
- The accessibility config still limits events to YouTube and Instagram. That means leaving
  YouTube for the launcher or another app produces no event. While a cover is visible, a
  100 ms watchdog checks only the active window's package and removes the cover when YouTube
  is no longer active. It does not walk the node tree.
- On a configuration change (for example light/dark mode), the service refreshes the cover
  color and display bounds.

## Stats and pause details

- DataStore keeps `daily_counts`, an encoded `YYYY-MM-DD=count;...` history, with a
  30-day retention window (today plus the previous 29 days).
- "Today" is the current local date. "This week" is the **rolling seven days ending today**,
  matching the seven-day chart; it is not a calendar-week total.
- Time saved is `blocked count × estimated seconds per Short`. It is an estimate, not
  measured watch time. Changing the setting recalculates all displayed estimates.
- The seven-day chart is drawn entirely with Compose layouts and Material theme colors; no
  chart library is used.
- The UI refreshes its `today` value every minute while it is open, so a date rollover is
  reflected without restarting the app.
- If V1 left a legacy `blocked_count`/`blocked_date` pair and no V2 history exists yet, the
  V1 count is used as a fallback and is migrated into the daily history on the first V2
  increment.
- **Reset stats** clears the daily history and the legacy counter keys. It does not change
  Block, Cover, Debug, Pause, or the estimated-seconds setting.

## Debug mode

Debug mode logs under the Logcat tag `FocusGuardDump`. It works independently of the Block
and Cover toggles, and it also works for Instagram.

The output now contains three kinds of lines:

1. **Node-tree dumps** — one header plus one line per node with class, `viewIdResourceName`,
   content description, text, and visibility. Throttled to one dump per 800 ms, capped at
   1,200 nodes and depth 50, and text fields are truncated at 200 characters.
2. **Rule matches** — emitted when a player/tab/shelf match first appears or its rule,
   view ID, or detail changes. This includes the node's screen bounds.
3. **Overlay lifecycle** — when the cover is shown or removed (with a reason).

Example lines:

```text
D/FocusGuardDump: ===== com.google.android.youtube | TYPE_WINDOW_CONTENT_CHANGED =====
D/FocusGuardDump:   [12] class=android.widget.FrameLayout id=com.google.android.youtube:id/shorts_shelf desc=- text=- visible=true
D/FocusGuardDump: rule matched kind=shelf rule=YOUTUBE_SHORTS_SHELF_VIEW_IDS viewId=com.google.android.youtube:id/shorts_shelf detail=shorts_shelf bounds=Rect(0, 640 - 1080, 1100)
D/FocusGuardDump: overlay shown bounds=Rect(0, 640 - 1080, 1100)
D/FocusGuardDump: overlay removed reason=Shorts shelf not found
```

Capture logs with:

```powershell
adb logcat -c
adb logcat -s FocusGuardDump

# One-shot, useful on Windows
adb logcat -d -s FocusGuardDump | Select-String "rule matched|overlay "
```

> Debug logs can contain on-screen titles, captions, and other text from YouTube or
> Instagram. They stay on the device and are visible through Logcat, so use Debug mode only
> while finding selectors. Turn it off when finished.

## Verifying shelf selectors with Debug mode

All shelf/tab values in `Rules.kt` are **candidates, verify on device**. Menu names and view
IDs change between YouTube releases. To verify or replace them:

1. Enable the accessibility service. In Focus turn **Block YouTube Shorts** off and
   **Cover Shorts shelf** off (this prevents during-inspection auto-Back/covering), then
   turn **Debug mode** on.
2. Connect USB and run:

   ```powershell
   adb logcat -c
   adb logcat -s FocusGuardDump
   ```

3. Open YouTube's **home feed**, scroll until the Shorts shelf is visible, then wait one or
   two seconds. Repeat on a **watch page**, scrolling to the related Shorts shelf. Open a
   normal video and the **Shorts** bottom tab as controls.
4. Compare the interesting nodes. Tree-dump lines look like:

   ```text
   [12] class=android.widget.FrameLayout id=com.google.android.youtube:id/shorts_shelf desc=- text=- visible=true
   ```

   A matching shelf container also produces:

   ```text
   rule matched kind=shelf rule=YOUTUBE_SHORTS_SHELF_VIEW_IDS viewId=com.google.android.youtube:id/shorts_shelf detail=shorts_shelf bounds=Rect(0, 640 - 1080, 1100)
   ```

5. Use Debug lines to find a `visible=true` container that appears **only** when a Shorts
   shelf is present. Add its ID suffix (the part after `id/`) to
   `YOUTUBE_SHORTS_SHELF_VIEW_IDS` in `Rules.kt`. Add cell IDs that appear inside a shelf to
   `YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS`; the container must contain at least
   `YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES` of those visible cells.
6. If a shelf rule matched but no overlay appears, compare the `bounds=Rect(...)` in the rule
   line with the display and the 40%/65% safety thresholds. Rejected or ambiguous bounds
   intentionally produce no overlay. Tune those thresholds only after confirming a real shelf
   on your phone is being rejected.
7. Turn Cover Shorts shelf on, rebuild/reinstall, and verify that the cover appears at the
   correct edges and disappears when the shelf scrolls away.

To test the Shorts-player/tab path: with Blocking off and Debug mode on, open Shorts and
look for `rule matched kind=player` or `kind=tab` lines. If V1's player rule does not match
but the selected bottom-tab fallback does, the V1 player IDs may need updating. The tab
fallback is a candidate rule too, so confirm its ID from the tree dump before relying on it.

The bottom-tab fallback requires the node to report `isSelected = true`. When Debug mode is
on, tree lines include `visible=` but not selection state; use the rule-match evidence or the
raw `AccessibilityNodeInfo` behavior on your device when updating tab rules.

## Updating Rules.kt

Every detection selector lives in:

```text
app/src/main/java/com/focusguard/app/rules/Rules.kt
```

Every value there is a **candidate, verify on device**.

- `YOUTUBE_SHORTS_VIEW_IDS` — V1 Shorts player containers; one visible match is enough.
- `YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS` and `YOUTUBE_SHORTS_MIN_SUPPORTING_NODES` — weaker
  player signals that must appear together.
- `YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS` / `YOUTUBE_SHORTS_CLASS_NAME_SIGNALS` — empty
  V1 player-signal lists. Add only player-only values after device verification.
- `YOUTUBE_SHORTS_TAB_VIEW_IDS` — candidate selected Shorts bottom-tab nodes used as a
  fallback when V1's player rule misses.
- `YOUTUBE_SHORTS_SHELF_VIEW_IDS` — candidate shelf container IDs.
- `YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS` and
  `YOUTUBE_SHORTS_SHELF_MIN_SUPPORTING_NODES` — visible child nodes that corroborate a
  shelf container.
- `YOUTUBE_SHORTS_SHELF_CONTENT_DESCRIPTION_SIGNALS` /
  `YOUTUBE_SHORTS_SHELF_CLASS_NAME_SIGNALS` — optional extra shelf signals, empty until
  verified.
- `YOUTUBE_SHORTS_SHELF_MIN_WIDTH_FRACTION` and
  `YOUTUBE_SHORTS_SHELF_MAX_HEIGHT_FRACTION` — cover-bounds safety thresholds, not
  selectors.

Resource IDs are compared after the final `/`, so
`com.google.android.youtube:id/shorts_shelf` is written as `shorts_shelf`. Content
descriptions are matched exactly, ignoring case, and are localized. Do not add a generic
`"Shorts"` description: it also appears on the home tab and Shorts shelf and would make the
wrong nodes match.

Shelf/tab selector values were seeded from public YouTube filter projects (links below) and
have not been confirmed as accessibility IDs on this device. YouTube can change them in any
release.

If you need to monitor different packages, update both `Rules.kt` and
`res/xml/accessibility_service_config.xml` (`android:packageNames`).

## Reverting to V1 behavior

Turn **Cover Shorts shelf** off. With that toggle off, Focus never adds an overlay window;
the Shorts-player Back behavior works as in V1. Keep "Pause blocking for 15 minutes" off and
"Block YouTube Shorts" on for the closest V1 blocking behavior. V2's statistics, the
one-Back-per-episode latch, the three-Back burst cap, and the optional Debug traces remain,
but the experimental shelf cover is completely disabled. No rebuild or reinstall is needed.

## Privacy and permissions

- No `INTERNET` permission is requested; the built APK has no network permission. AndroidX
  adds its own non-exported receiver signature permission, which is not a network permission.
- No `SYSTEM_ALERT_WINDOW` permission is requested. The shelf cover uses the accessibility
  service's `TYPE_ACCESSIBILITY_OVERLAY` window type.
- No analytics, ads, accounts, or network libraries.
- Toggles, pause deadline, the 30-day daily history, and the estimate setting are stored
  locally with Jetpack DataStore.
- `allowBackup="false"`, `fullBackupContent="false"`, and the exclusions in
  `res/xml/data_extraction_rules.xml` keep app data out of cloud backup and device-to-device
  transfer.
- Regular operation reads view IDs, selected state, visibility, and configured description/
  class signals. Text fields are read only by Debug mode. Debug logs stay in local Logcat.
- Focus reacts with a system Back action or its own overlay; it never edits YouTube or
  Instagram.

## Project layout

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/focusguard/app/
│   ├── MainActivity.kt
│   ├── data/
│   │   ├── BlockStats.kt              # 30-day history codec, retention, 7-day summary
│   │   └── FocusPreferences.kt        # DataStore: toggles, pause, estimate, daily counts
│   ├── debug/NodeTreeDumper.kt        # FocusGuardDump tree logging
│   ├── rules/Rules.kt                 # ALL detection selectors
│   ├── service/
│   │   ├── AppHandler.kt
│   │   ├── FocusAccessibilityService.kt
│   │   ├── InstagramHandler.kt        # empty stub in V2
│   │   ├── ShortsShelfOverlay.kt      # TYPE_ACCESSIBILITY_OVERLAY window
│   │   └── YouTubeHandler.kt          # self-contained player/tab/shelf detection
│   └── ui/
│       ├── HomeScreen.kt
│       └── Theme.kt
└── res/
    ├── values/                        # strings, colors, light launch theme
    ├── values-night/                  # dark launch theme + shelf-cover color
    └── xml/
        ├── accessibility_service_config.xml
        └── data_extraction_rules.xml
```

## Manual checklist for your phone

These items require the real device and real YouTube app; the build and lint results do not
prove accessibility behavior.

- [ ] **Install/update:** install the V2 debug APK. Service status starts off until enabled.
- [ ] **Service status:** enabling/disabling Focus changes the status card on resume.
- [ ] **Home shelf:** turn Cover Shorts shelf on and open YouTube Home. The Shorts shelf is
  covered by a solid rectangle with the correct edges; normal shelves are untouched. Turn
  Cover off and confirm the rectangle disappears immediately.
- [ ] **Watch-page shelf:** open a video and scroll to the related Shorts shelf. It is covered
  at the correct bounds, and the cover moves or hides as the shelf scrolls away.
- [ ] **Scroll behavior:** with the cover visible, scroll the home feed and related section.
  Touches pass through, scrolling feels normal, and the cover follows the shelf without
  covering unrelated content. Watch for stutter; the overlay updates at about a 32 ms scan
  cadence.
- [ ] **Shorts tab tap:** tap the Shorts bottom tab; Focus sends Back and returns to the
  previous screen, not out of YouTube. If it does not close, use Debug mode to check whether
  a player or selected-tab rule matched and update the tab rule if needed.
- [ ] **No false Backs:** home feed and normal video playback do not trigger automatic Back.
  Opening Shorts still closes with one Back; opening it again blocks again.
- [ ] **Leaving YouTube:** while the cover is visible, press Home or switch apps. The cover
  disappears; return to YouTube and confirm it returns.
- [ ] **Dark/light mode:** toggle the phone theme while the cover is visible. The cover color
  changes between the light and dark surface colors and stays aligned.
- [ ] **Pause timer:** toggle "Pause blocking for 15 minutes." The countdown appears and
  ticks. While paused, opening Shorts does not auto-close and the home shelf is not covered.
  Toggle pause off: blocking returns. Toggle pause on again and wait for expiry (or adjust the
  phone clock): blocking resumes on the next YouTube interaction even if the Focus screen is
  closed.
- [ ] **Pause countdown visibility:** confirm the toggle shows "Paused — mm:ss remaining",
  including after closing and reopening Focus while the pause is still active.
- [ ] **Stats:** block Shorts from several days (or adjust the phone date between blocks) and
  check today/this-week counts, time-saved numbers, and bars. The chart has seven days, with
  today highlighted. Changing the estimate changes the time-saved numbers without changing
  counts.
- [ ] **Reset stats:** the button asks for confirmation; Cancel leaves the data, Reset clears
  today/week/chart and leaves toggles and estimated seconds alone.
- [ ] **Stats after midnight rollover:** leave Focus open across local midnight (or reopen it
  on the next local day). Today's count/chart shifts to the new day; old days remain in the
  seven-day chart.
- [ ] **Debug:** Debug mode produces tree dumps, rule-match lines with bounds, and
  overlay shown/removed lines; all stop when Debug mode is off.
- [ ] **Disable/cleanup:** disabling the accessibility service removes any overlay and
  YouTube/Instagram work normally. No INTERNET or SYSTEM_ALERT_WINDOW permission appears in
  Android's app info.
- [ ] **Selector verification:** confirm every shelf/tab selector on your YouTube version
  via Debug mode; update `Rules.kt` and retest. Remember all seeded selectors are candidates.

## Smoke test performed on an emulator

This is not a substitute for testing on your phone, but the following paths were exercised
on an API 36 `google_apis_playstore` emulator with YouTube `20.10.41`:

- Installed and launched the debug APK; the Compose screen rendered and the service status
  changed to on after enabling Focus.
- Debug mode produced `FocusGuardDump` tree and rule-match logs. The tree showed
  `reel_recycler` / `reel_player_page_container` on Shorts and a selected "Shorts"
  bottom-navigation button.
- Tapping the Shorts bottom tab logged
  `rule matched kind=player rule=YOUTUBE_SHORTS_VIEW_IDS ... detail=reel_recycler`, then
  `GLOBAL_ACTION_BACK=true`. The UI then showed YouTube Home again with Home selected.
  The existing V1 rule therefore handled the bottom-tab route on that version; no separate
  tab rule was required to make it work. The selected-tab fallback in `Rules.kt` remains a
  candidate safety net for versions where the player IDs disappear.

Not exercised in that run: shelf matching and the shelf cover (the signed-out emulator home
feed had no Shorts shelf), pause expiry/countdown, accumulated stats across dates, dark/light
cover colors, touch-through scroll smoothness, or behavior on your physical phone.

## Known limitations

- **Candidates are not verified.** Player selectors came from public Shorts blockers, and
  shelf/tab identifiers came from public YouTube filter sources. The shelf cover and tab
  fallback may not appear at all until you verify and update `Rules.kt`.
- **Shelf detection is not limited to Home/watch pages.** The same candidate IDs may appear
  on other YouTube surfaces (for example subscriptions, channels, or search). If a Shorts
  shelf matches there while Cover is on, it is covered too. Page-specific gating is not
  implemented.
- **Shelf corroboration is intentionally conservative.** A container needs supporting visible
  cells and plausible bounds. Missing or ambiguous nodes produce no overlay (fail safe)
  rather than a guessed rectangle. The 40%/65% bounds thresholds may reject a shelf layout
  that looks different on your device.
- **The shelf cover only covers visible bounds.** A shelf that extends off-screen is clipped
  to the display. The 100 ms watchdog reads only the active window package while the cover is
  shown; transient events such as the notification shade or a system dialog can hide the
  cover until a later YouTube event makes it reappear.
- **Event-driven update model.** The service coalesces events to 32 ms (config timeout
  16 ms). Overlay movement and pause-expiry behavior depend on a new YouTube accessibility
  event. On slower devices the cover may not track every scroll frame; increase
  `SCAN_INTERVAL_MS` only if you accept more lag, or investigate device performance.
- **Pause applies to both automatic Back and shelf cover.** It is persisted as an epoch
  deadline and enforced by the service; the countdown is only visible while Focus is open.
  After expiry, blocking resumes on the next YouTube event. If the phone clock is changed,
  the pause deadline changes with it.
- **Back-loop handling is a safety limit, not stack repair.** The episode latch and
  three-Backs-in-15-seconds cap stop indefinite loops and log once, but if YouTube's previous
  screen is itself Shorts, Focus can still send up to three Back actions over 15 seconds.
  More Back actions are suppressed until a 15-second gap after the last Back request and the
  episode latch clears; the cycle could repeat on a later event.
- **Stats are estimates and use a rolling week.** "This week" is the last seven days,
  including today, not a calendar week. Saved time is count × current estimated seconds, not
  measured viewing time. Counts cover accepted Back actions, not unique videos. The UI's
  date changes at most once per minute while the screen stays open.
- **V1 migration is lazy.** A legacy V1 counter is shown only when no V2 daily history is
  stored, and it is written into the daily history on the first V2 increment. Reset stats
  clears both forms.
- **Debug output is capped and throttled.** Node dumps are at most one per 800 ms, 1,200
  nodes, depth 50; rule-match lines are emitted when the matched rule/view/detail changes
  (the logged bounds are from that match, not continuously updated while scrolling). Debug
  can slow the device and exposes on-screen text through local Logcat.
- **No Instagram blocking yet.** Instagram is present only for Debug mode and the stub
  handler.
- **Accessibility services are best-effort.** OEM battery savers can disable or kill the
  service in the background. Focus does not request a battery-optimization exemption.
- **No automated runtime tests are included here.** The debug APK builds and passes Android
  Lint, and a manual API 36 emulator smoke test covered launch, service binding, Debug
  logging, and V1 Shorts-tab blocking. Shelf overlay alignment, touch-through smoothness,
  pause expiry, stats date rollover, and your phone's YouTube selectors still require
  physical-device verification.

## Seed selector sources

The candidate selectors were seeded from public projects and discussion, not from the
official YouTube app or a device used for this build:

- [Morphe patches — YouTube Shorts filter](https://github.com/MorpheApp/morphe-patches/blob/main/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/components/ShortsFilter.java)
  (Shorts shelf, cell, and bottom-tab identifier seeds)
- [UnShort — open-source YouTube Shorts blocker](https://github.com/lextis/unshort-android)
- [Stack Overflow: How can we consistently detect YouTube Shorts screen in an Android
  Accessibility Service?](https://stackoverflow.com/questions/79400328/how-can-we-consistently-detect-youtube-shorts-screen-in-an-android-accessibility)

Treat all of them as starting points and confirm the real selectors on your phone.
