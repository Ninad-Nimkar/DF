# Focus

Focus is a personal-use Android app that watches the official YouTube and Instagram apps
through an `AccessibilityService`. V1 closes the YouTube Shorts player with one system Back
action. V2 adds an optional, experimental cover over the Shorts shelf, a temporary pause,
and an extra anti-loop safeguard.

It never modifies YouTube or Instagram, has no Internet permission, and keeps all state on
the device. The app name is **Focus**; the application ID is `com.focusguard.app`.

## V2 scope

- **Core blocking (V1):** when the Shorts player is detected, send one
  `GLOBAL_ACTION_BACK`, with a one-second cooldown and no retry while Shorts remains
  visible.
- **Shorts shelf cover (V2, experimental, default OFF):** detect Shorts shelf cards or a
  shelf container in the YouTube home feed and related sections, and cover their visible
  bounds with a solid light/dark rectangle drawn through `TYPE_ACCESSIBILITY_OVERLAY`.
- **Shorts bottom-tab fallback (V2):** if the V1 player IDs are missing, a selected Shorts
  bottom-navigation node can still be treated as the Shorts target.
- **Quick pause (V2):** "Pause blocking for 15 minutes" suspends both automatic Back and
  the shelf cover, with a visible countdown while Focus is open.
- **Reliability (V2):** a cap of three consecutive Back actions within a 15-second window,
  with a warning log, so a Shorts-to-Shorts back stack cannot loop forever.
- **Debug additions (V2):** Logcat traces for which rule matched, the matched node's
  bounds, and when the shelf overlay is shown or removed.

Statistics, counters, charts, the "Estimated seconds per Short" field, and Reset stats were
removed from this build. Instagram remains a stub: Focus still receives Instagram events
for Debug mode, but `InstagramHandler` contains no blocking logic.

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

A prebuilt copy is kept at the repository root as `Focus-v2.0-debug.apk` on the v2 branch.
Install either file on a USB-debugging-enabled phone:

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
| **Cover Shorts shelf** | Off | Experimental. Covers visible Shorts shelf cards with an opaque, touch-through rectangle. |
| **Pause blocking for 15 minutes** | Off | Temporarily suspends both the automatic Back and the shelf cover. The toggle shows a live `mm:ss` countdown while Focus is open. The deadline is persisted in DataStore. |
| **Debug mode** | Off | Writes the node tree, matched rules, bounds, and overlay lifecycle to Logcat under `FocusGuardDump`. |

Every toggle starts off. Enabling the accessibility service by itself does not start
blocking or drawing overlays until you turn on the relevant toggle.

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
- A Back that the system rejects is logged and not counted.
- If the visible previous screen is also a Shorts screen, these guards stop Focus from
  sending Back indefinitely. Focus does not try to repair YouTube's back stack.

## Cover Shorts shelf

This feature is off by default. Detection happens in two stages, using selectors from
`Rules.kt`.

### 1. Shelf container rules (when YouTube exposes one)

Focus looks for a visible node whose resource ID is in `YOUTUBE_SHORTS_SHELF_VIEW_IDS`,
or whose class/content description matches the optional shelf signals. A container must
also contain visible supporting nodes from `YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS`.
If more than one valid container is found, the largest one is used only when every other
valid candidate is nested inside it; otherwise detection is uncertain and nothing is drawn.

### 2. Shorts-card fallback (used on YouTube 20.10.41+ home feed)

On the tested YouTube build, the shelf container IDs from public filter projects were not
exposed as accessibility resource IDs at all. The actual cards did expose accessibility
labels ending in `" - play Short"`. So Focus also:

- collects visible nodes whose content description ends with a configured suffix in
  `YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES` (currently `"play Short"`);
- requires at least `YOUTUBE_SHORTS_ITEM_MIN_CARDS` (currently 2) visible cards;
- uses the union of those cards' `getBoundsInScreen` rectangles as the cover area.

The cover is therefore over the visible Shorts cards, not necessarily over a separate
shelf heading above them.

### Bounds safety and clipping

- Bounds are clipped to the display.
- Bounds narrower than 40% of the screen or taller than 65% are rejected.
- Shorts cards can extend underneath YouTube's own bottom navigation bar. Focus finds that
  bar via `YOUTUBE_BOTTOM_NAV_VIEW_IDS` (currently `pivot_bar`) and stops the cover at its
  top edge, keeping Home/Shorts/Subscriptions/You visible and usable.
- If no confident shelf match exists, no overlay is shown.

### Window and lifecycle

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

## Debug mode

Debug mode logs under the Logcat tag `FocusGuardDump`. It works independently of the Block
and Cover toggles, and it also works for Instagram.

The output contains three kinds of lines:

1. **Node-tree dumps** — one header plus one line per node with class, `viewIdResourceName`,
   content description, text, and visibility. Throttled to one dump per 800 ms, capped at
   1,200 nodes and depth 50, and text fields are truncated at 200 characters.
2. **Rule matches** — emitted when a player/tab/shelf match first appears or its rule,
   view ID, or detail changes. This includes the matched bounds.
3. **Overlay lifecycle** — when the cover is shown or removed (with a reason).

Example lines from the real shelf test:

```text
D/FocusGuardDump: ===== com.google.android.youtube | TYPE_WINDOW_CONTENT_CHANGED =====
D/FocusGuardDump: [62] class=android.view.ViewGroup id=- desc=#animatedcartoon - play Short text=- visible=true
D/FocusGuardDump: rule matched kind=shelf rule=YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES viewId=- detail=cards=4 bounds=[32,1424][1048,2337]
D/FocusGuardDump: overlay shown bounds=[32,1424][1048,2211]
D/FocusGuardDump: overlay removed reason=Shorts shelf not found
```

The rule-match line shows the raw matched region; the overlay-shown line shows the clipped
rectangle above the bottom navigation bar.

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

## Finding and verifying shelf selectors

All shelf/tab values in `Rules.kt` are **candidates, verify on device**. Menu names and
content descriptions change between YouTube releases. The fallback labels are the ones
observed on the tested YouTube version, not a guarantee for yours.

1. Enable the accessibility service. In Focus turn **Cover Shorts shelf** off, turn
   **Debug mode** on, and turn **Block YouTube Shorts** off while inspecting so Shorts screens
   do not auto-close. Open YouTube Home with a populated feed and scroll to a Shorts shelf.
2. Connect USB and run:

   ```powershell
   adb logcat -c
   adb logcat -s FocusGuardDump
   ```

3. Scroll to the Shorts shelf. Success looks like this even when no shelf container ID
   exists:

   ```text
   rule matched kind=shelf rule=YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES viewId=- detail=cards=4 bounds=[...]
   ```

   The tree lines should show the cards' content descriptions, for example
   `desc=<title> - play Short`.
4. If your YouTube build uses a different phrase (for example a different language) or a
   different card label, copy the exact label suffix from the tree dump into
   `YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES`. Keep it specific to Shorts; do not
   use a generic word like `"Shorts"` that also appears in the bottom navigation and other
   places.
5. If your version exposes a stable shelf container, add its ID suffix to
   `YOUTUBE_SHORTS_SHELF_VIEW_IDS` and its cell IDs to
   `YOUTUBE_SHORTS_SHELF_SUPPORTING_VIEW_IDS`. That path wins over the card fallback.
6. Tune `YOUTUBE_SHORTS_ITEM_MIN_CARDS` or the 40%/65% bounds limits only after confirming
   why a real shelf is being rejected.
7. If the cover overlaps YouTube's bottom navigation on your version, check the tree for
   the real navigation-bar ID and add it to `YOUTUBE_BOTTOM_NAV_VIEW_IDS`.
8. Rebuild and reinstall, then turn Cover Shorts shelf on and verify bounds on the home feed
   and on a watch page's related Shorts shelf.

The Shorts bottom-tab path was tested on an emulator: V1's player rule caught it. The
selected-tab fallback (`YOUTUBE_SHORTS_TAB_VIEW_IDS`) is still an unverified safety net.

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
- `YOUTUBE_SHORTS_ITEM_CONTENT_DESCRIPTION_SUFFIXES` and
  `YOUTUBE_SHORTS_ITEM_MIN_CARDS` — fallback that finds individual Shorts cards by the
  suffix of their accessibility label and covers their combined bounds.
- `YOUTUBE_BOTTOM_NAV_VIEW_IDS` — bottom navigation bar IDs used to keep the cover from
  painting over the YouTube tabs.
- `YOUTUBE_SHORTS_SHELF_CONTENT_DESCRIPTION_SIGNALS` /
  `YOUTUBE_SHORTS_SHELF_CLASS_NAME_SIGNALS` — optional extra shelf signals, empty until
  verified.
- `YOUTUBE_SHORTS_SHELF_MIN_WIDTH_FRACTION` and
  `YOUTUBE_SHORTS_SHELF_MAX_HEIGHT_FRACTION` — cover-bounds safety thresholds, not
  selectors.

Resource IDs are compared after the final `/`, so
`com.google.android.youtube:id/shorts_shelf` is written as `shorts_shelf`. Content
descriptions are matched exactly, ignoring case (and as suffixes for the card fallback).
Do not add a generic `"Shorts"` description: it also appears on the home tab and Shorts
shelf and would make the wrong nodes match.

Shelf/tab selector values were seeded from public YouTube filter projects (links below). The
fallback suffix and bottom-navigation ID were observed on the tested emulator version only.
YouTube can change any of them in another release.

If you need to monitor different packages, update both `Rules.kt` and
`res/xml/accessibility_service_config.xml` (`android:packageNames`).

## Reverting to V1 behavior

Turn **Cover Shorts shelf** off. With that toggle off, Focus never adds an overlay window;
the Shorts-player Back behavior works as in V1. Keep "Pause blocking for 15 minutes" off and
"Block YouTube Shorts" on for the closest V1 blocking behavior. V2's one-Back-per-episode
latch, the three-Back burst cap, and optional Debug traces remain, but the experimental shelf
cover is completely disabled. No rebuild or reinstall is needed.

## Privacy and permissions

- No `INTERNET` permission is requested; the built APK has no network permission. AndroidX
  adds its own non-exported receiver signature permission, which is not a network permission.
- No `SYSTEM_ALERT_WINDOW` permission is requested. The shelf cover uses the accessibility
  service's `TYPE_ACCESSIBILITY_OVERLAY` window type.
- No analytics, ads, accounts, or network libraries.
- Toggles and the pause deadline are stored locally with Jetpack DataStore.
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
│   ├── data/FocusPreferences.kt       # DataStore: toggles and pause deadline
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

- [ ] **Install/update:** install the debug APK. Service status starts off until enabled.
- [ ] **Service status:** enabling/disabling Focus changes the status card on resume.
- [ ] **Home shelf:** turn Cover Shorts shelf on and open a populated YouTube Home feed. The
  Shorts shelf cards are covered by a solid rectangle with the correct edges; unrelated
  shelves/videos are untouched. The YouTube bottom navigation bar remains visible and usable.
  Turn Cover off and confirm the rectangle disappears immediately.
- [ ] **Watch-page shelf:** open a video and scroll to the related Shorts shelf. It is covered
  at the correct bounds, the bottom navigation (if present) remains visible, and the cover
  moves or hides as the shelf scrolls away.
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
- [ ] **No stats:** the home screen has no counters, chart, estimated-seconds field, or Reset
  stats button.
- [ ] **Debug:** Debug mode produces tree dumps, rule-match lines with bounds, and
  overlay shown/removed lines; all stop when Debug mode is off.
- [ ] **Disable/cleanup:** disabling the accessibility service removes any overlay and
  YouTube/Instagram work normally. No INTERNET or SYSTEM_ALERT_WINDOW permission appears in
  Android's app info.
- [ ] **Selector verification:** confirm the card-label suffix, shelf/tab selectors, and
  bottom-nav ID on your YouTube version via Debug mode; update `Rules.kt` and retest.
  Remember all seeded selectors are candidates.

## Smoke test performed on an emulator

This is not a substitute for testing on your phone, but the following paths were exercised
on an API 36 `google_apis_playstore` emulator with YouTube `20.10.41`:

- Installed and launched the debug APK; the Compose screen rendered and the service status
  changed to on after enabling Focus.
- Debug mode produced `FocusGuardDump` tree and rule-match logs. The tree showed
  `reel_recycler` / `reel_player_page_container` on Shorts, and system UI inspection
  confirmed the "Shorts" bottom-navigation button was selected.
- Tapping the Shorts bottom tab logged
  `rule matched kind=player rule=YOUTUBE_SHORTS_VIEW_IDS ... detail=reel_recycler`, then
  `GLOBAL_ACTION_BACK=true`. The UI then showed YouTube Home again with Home selected.
- With a populated Home feed, the container IDs from the public filters did not appear as
  accessibility IDs. The Shorts cards did expose labels ending in `- play Short`; the card
  fallback matched 4 cards and showed an overlay. The raw card union ended at the screen
  bottom under the YouTube navigation bar, so the cover was clipped to stop above
  `pivot_bar`. A screenshot confirmed the Shorts grid was covered while the Home/Shorts/
  Subscriptions/You tabs remained visible.

Not exercised in that run: a watch-page related Shorts shelf, dark/light cover colors,
touch-through scroll smoothness, pause expiry, or behavior on a physical phone.

## Known limitations

- **Candidates are not verified on your phone.** Player selectors came from public Shorts
  blockers; shelf/tab identifiers came from public filter projects. The working card-label
  fallback (`"play Short"`) was observed on the emulator with English YouTube `20.10.41`.
  Other versions or languages may use different labels and expose no matching nodes until
  you update `Rules.kt`.
- **The fallback covers visible Shorts cards, not a semantic shelf header.** YouTube did not
  expose the shelf container as an accessibility node on the tested version, so Focus uses
  the combined bounds of visible cards. The cover therefore starts at the cards, not at any
  title/header above them, and may include gaps between cards.
- **At least two visible Shorts cards are required.** With only one card visible (for
  example, a partially scrolled shelf), Focus shows no overlay rather than guessing.
- **Shelf detection is not limited to Home/watch pages.** Matching cards on other YouTube
  surfaces can also be covered. Page-specific gating is not implemented.
- **Bottom-navigation clipping depends on a candidate ID.** `pivot_bar` was exposed on the
  tested version. If another version hides or renames it, the cover could overlap the
  navigation bar until you add the new ID. Bounds are also rejected when narrower than 40%
  or taller than 65% of the screen.
- **The 100 ms watchdog reads only the active window package while the cover is shown.**
  Transient system overlays or app transitions can hide the cover; it returns on a later
  YouTube event. Pause expiry is also event-driven: the app has no background timer that
  closes a Short at exactly 15:00.
- **Pause applies to both automatic Back and shelf cover.** Its countdown is visible only
  while Focus is open. The deadline is persisted; changing the phone clock changes it.
- **Back-loop handling is a safety limit, not stack repair.** The episode latch and
  three-Backs-in-15-seconds cap stop indefinite loops and log once, but if YouTube's previous
  screen is itself Shorts, Focus can still send up to three Back actions over 15 seconds.
  More Back actions are suppressed until a 15-second gap after the last Back request and the
  episode latch clears; the cycle could repeat on a later event.
- **No statistics.** Counters, daily history, time-saved estimates, the estimate setting,
  chart, and Reset stats were removed. Existing older preference data is ignored.
- **No Instagram blocking yet.** Instagram is present only for Debug mode and the stub
  handler.
- **Accessibility services are best-effort.** OEM battery savers can disable or kill the
  service in the background. Focus does not request a battery-optimization exemption.
- **No automated runtime tests are included here.** The debug APK builds and passes Android
  Lint, and a manual API 36 emulator smoke test covered launch, service binding, Debug
  logging, V1 Shorts-tab blocking, and the home-feed shelf cover. Physical-device behavior,
  watch-page shelves, dark/light colors, touch-through smoothness, pause expiry, and your
  phone's YouTube selectors still require verification.

## Seed selector sources

The candidate selectors were seeded from public projects and discussion, not from the
official YouTube app or a device used for this build:

- [Morphe patches — YouTube Shorts filter](https://github.com/MorpheApp/morphe-patches/blob/main/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/components/ShortsFilter.java)
  (Shorts shelf, cell, and bottom-tab identifier seeds)
- [UnShort — open-source YouTube Shorts blocker](https://github.com/lextis/unshort-android)
- [Stack Overflow: How can we consistently detect YouTube Shorts screen in an Android
  Accessibility Service?](https://stackoverflow.com/questions/79400328/how-can-we-consistently-detect-youtube-shorts-screen-in-an-android-accessibility)

Treat all of them as starting points and confirm the real selectors on your phone.
