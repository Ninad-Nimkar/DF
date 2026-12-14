# Focus (FocusGuard) V1: How It Works

> **Local study notes.** This file is intentionally listed in `.gitignore`; it is not part
> of the app or the git history. It explains the V1 code as implemented in this repository
> so you can reason about it without reverse-engineering the project from scratch.

## Contents

1. [The mental model](#1-the-mental-model)
2. [What V1 does, and what it refuses to do](#2-what-v1-does-and-what-it-refuses-to-do)
3. [The stack and why each piece exists](#3-the-stack-and-why-each-piece-exists)
4. [Project map and reading order](#4-project-map-and-reading-order)
5. [Build, install, and what the build actually does](#5-build-install-and-what-the-build-actually-does)
6. [Manifest and accessibility-service binding](#6-manifest-and-accessibility-service-binding)
7. [Runtime architecture and threads](#7-runtime-architecture-and-threads)
8. [The event pipeline and the blocking decision](#8-the-event-pipeline-and-the-blocking-decision)
9. [Detection: Rules.kt and YouTubeHandler](#9-detection-ruleskt-and-youtubehandler)
10. [Debug mode: the node-tree microscope](#10-debug-mode-the-node-tree-microscope)
11. [UI, DataStore, and the daily counter](#11-ui-datastore-and-the-daily-counter)
12. [Per-app handlers and adding Instagram later](#12-per-app-handlers-and-adding-instagram-later)
13. [Failure modes, edge cases, and known limitations](#13-failure-modes-edge-cases-and-known-limitations)
14. [Verification: what was checked and what was not](#14-verification-what-was-checked-and-what-was-not)
15. [Troubleshooting](#15-troubleshooting)
16. [Experiments and self-check questions](#16-experiments-and-self-check-questions)
17. [Glossary](#17-glossary)
18. [Reference links](#18-reference-links)

## 1. The mental model

Focus is a **separate app** that watches what YouTube and Instagram expose to Android's
accessibility framework. It is not a plugin inside YouTube, it does not edit either APK,
and it cannot read their private storage.

There are three actors:

- **YouTube / Instagram**: the foreground app, doing its normal work.
- **Android's accessibility framework**: delivers events about windows and view trees to
  enabled accessibility services.
- **Focus**: receives those events, inspects the view tree if allowed, decides whether the
  user is on the Shorts player, and — if so — asks the system to do a global Back.

When Focus "blocks" a Short, the only thing it does is call `performGlobalAction(GLOBAL_ACTION_BACK)`.
The system delivers that Back action to the active app exactly as if the user had pressed
Back. Focus never calls YouTube code and never modifies YouTube's state directly.

A useful analogy: Focus is a building inspector with a clipboard and a doorbell. It can
look at the public floor plan, decide the room is wrong, and ring the bell. It cannot rewire
the building.

The whole V1 loop is therefore:

```text
YouTube shows Shorts
        │
        ▼
Android emits an accessibility event
        │
        ▼
Focus reads the active window's node tree
        │
        ▼
YouTubeHandler matches the Shorts rules
        │
        ▼
Focus calls GLOBAL_ACTION_BACK once
        │
        ▼
Android sends Back to YouTube → previous screen
```

## 2. What V1 does, and what it refuses to do

V1 does exactly one product feature: **when the YouTube Shorts player is detected, send
one Back action.**

Included:

- A single `AccessibilityService` restricted to YouTube and Instagram.
- Shorts detection based on visible accessibility nodes and candidate selectors in
  `Rules.kt`.
- A 1-second cooldown and a one-Back-per-episode latch.
- Debug mode that dumps the foreground YouTube/Instagram node tree to Logcat.
- A Compose screen with service status, the accessibility-settings button, two toggles,
  the daily counter, and Android 13+ sideload instructions.
- DataStore persistence for the toggles and counter.
- An `InstagramHandler` placeholder so adding Reels logic later does not require reshaping
  the service.

Deliberately excluded:

- No Instagram/Reels blocking.
- No blocking of the Shorts tab, Shorts shelf on the home feed, search results,
  notifications, or Shorts links outside the player.
- No time limits, schedules, streaks, settings for cooldown, or per-app configuration.
- No OCR, screenshots, gestures/swipes, or screen coordinates.
- No reading or storing content text outside Debug mode.
- No Internet permission, analytics, crash reporting, ads, accounts, or cloud sync.
- No app modification (no root, no patching, no injected code).
- No ViewModel/Hilt/Room/navigation stack. It is one screen and one service.

The key safety property is that **the official apps do not depend on Focus**. If Focus is
disabled, killed, crashes, or has its blocking toggle off, YouTube and Instagram keep
working normally. The worst thing a broken Focus can do is send a Back action on a screen
it misidentified.

## 3. The stack and why each piece exists

| Piece | Choice in V1 | Job |
|---|---|---|
| Language | Kotlin 2.2.10 | All app code. |
| Build tool | Gradle 9.4.1 via the Gradle wrapper | Resolves dependencies, runs build tasks. |
| Android plugin | Android Gradle Plugin (AGP) 9.2.1 | Compiles Android resources/manifest, packages the APK, and compiles Kotlin through built-in Kotlin support. |
| Kotlin/Compose compiler plugin | `org.jetbrains.kotlin.plugin.compose` 2.2.10 | Runs the Compose compiler for composable functions. |
| Android SDK | `minSdk 26`, `compileSdk 36`, `targetSdk 36` | Android 8.0+ devices; built against API 36. |
| Java bytecode target | Java 17 | `compileOptions.sourceCompatibility` / `targetCompatibility`. |
| UI | Jetpack Compose BOM `2025.10.01` (Compose 1.9.4, Material 3 1.4.0), Activity Compose 1.11.0 | The single Compose screen and Material 3 controls. |
| Local storage | DataStore Preferences 1.1.7 | Two boolean preferences, a daily count, and the count's date. |
| AndroidX Core | Core KTX 1.17.0 | Small Kotlin conveniences and a transitive foundation used by the other AndroidX libraries. |
| OS capabilities | `AccessibilityService`, `AccessibilityEvent`, `AccessibilityNodeInfo`, `GLOBAL_ACTION_BACK`, `Settings.Secure`, `Log`, `LocalDate` | The actual observation, decision, navigation, status check, debug logging, and date logic. |

Dependencies are declared centrally in `gradle/libs.versions.toml`. AGP 9 has **built-in
Kotlin** support, so there is no `org.jetbrains.kotlin.android` plugin. That is why the
root build file only applies the Android application plugin and the Compose compiler
plugin. The Compose plugin's version also aligns the pinned Kotlin toolchain.

### Why Compose BOM?

A Bill of Materials (BOM) is a version list, not a library. `implementation(platform(libs.androidx.compose.bom))`
makes all Compose artifacts in the project use the versions chosen by BOM `2025.10.01`
(Compose 1.9.4, Material 3 1.4.0). Without a BOM you would pin `ui`, `foundation`,
`material3`, etc. individually.

### Why SDK 36?

The requirement was minSdk 26 with targetSdk 34 or a current stable level. SDK 36 was the
newest platform installed on the build machine, so both `compileSdk` and `targetSdk` were
set to 36. Android Lint currently reports that API 37 is available; upgrading is a separate
change that needs the API 37 platform plus device re-verification. Nothing in Focus is
tied to a 34-only API.

### Why are some dependency versions not the newest?

They were chosen to line up with the installed Android Studio/AGP 9.2.1 toolchain, which
defaults to Kotlin 2.2.10. Lint's remaining warnings are almost all "a newer version
exists" notices. Upgrade them deliberately, not accidentally. In particular, bumping only
the Compose BOM or Kotlin plugin can produce a toolchain mismatch.

### Why no architecture layers?

There is no repository, use case, dependency injection container, or ViewModel. The
project has one screen, one background component, two settings, and one counter. Adding
those layers would make the flow harder to follow without adding behavior. The directory
split (`data`, `debug`, `rules`, `service`, `ui`) is the whole architecture.

## 4. Project map and reading order

```text
.
├── .gitattributes                 # existing Git line-ending rules
├── .gitignore                     # excludes builds, local SDK path, and this local note
├── README.md                      # build/install/verify/limitations documentation
├── V1_HOW_IT_WORKS.local.md       # this file (ignored by Git)
├── settings.gradle.kts            # repositories and the single :app module
├── build.gradle.kts               # plugin versions applied at root level
├── gradle.properties              # JVM args, AndroidX, Kotlin style
├── gradle/libs.versions.toml      # version catalog for plugins and dependencies
├── gradle/wrapper/                # wrapper jar + distribution URL
├── gradlew / gradlew.bat          # wrapper scripts
├── local.properties               # ignored; machine-specific SDK path
└── app/
    ├── build.gradle.kts           # app id, SDK levels, Compose, dependencies
    ├── proguard-rules.pro         # placeholder; release minify is off
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/focusguard/app/
        │   ├── MainActivity.kt
        │   ├── data/FocusPreferences.kt
        │   ├── debug/NodeTreeDumper.kt
        │   ├── rules/Rules.kt
        │   ├── service/
        │   │   ├── AppHandler.kt
        │   │   ├── FocusAccessibilityService.kt
        │   │   ├── YouTubeHandler.kt
        │   │   └── InstagramHandler.kt
        │   └── ui/
        │       ├── HomeScreen.kt
        │       └── Theme.kt
        └── res/
            ├── drawable/          # launcher foreground + monochrome vector
            ├── mipmap-anydpi-v26/ # adaptive launcher icon
            ├── values/            # strings, colors, light launch theme
            ├── values-night/      # dark launch theme
            └── xml/
                ├── accessibility_service_config.xml
                └── data_extraction_rules.xml
```

Build outputs live under `app/build/` and are ignored. `local.properties` holds the
machine's SDK path and is ignored.

### How to read the code

1. `app/src/main/AndroidManifest.xml` and `res/xml/accessibility_service_config.xml` —
   what the system is allowed to give Focus.
2. `FocusAccessibilityService.kt` — the event loop and all decisions.
3. `Rules.kt` — the selector data.
4. `YouTubeHandler.kt` — how those selectors turn into a yes/no answer.
5. `FocusPreferences.kt` — what the service reads for toggles and the counter.
6. `HomeScreen.kt` / `MainActivity.kt` — how a human controls it.
7. `NodeTreeDumper.kt` — the debug-only view of the tree.
8. `libs.versions.toml` and `app/build.gradle.kts` — how it all gets built.

## 5. Build, install, and what the build actually does

Requirements:

- JDK 17+ (the build here used Android Studio's bundled JBR 21; app bytecode still targets 17).
- Android SDK Platform 36 and Android build tools 36.x.
- For install: USB debugging and `adb` on your PATH.

Commands:

```powershell
# Windows, repository root
.\gradlew.bat assembleDebug

# Run Android Lint
.\gradlew.bat lintDebug

# Install the debug APK
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

macOS/Linux use `./gradlew` instead. The result of `assembleDebug` is:

```text
app/build/outputs/apk/debug/app-debug.apk
```

What happens during the build:

1. Gradle reads `settings.gradle.kts` and resolves the `:app` module.
2. Version catalog aliases are resolved and plugins are loaded.
3. AGP's built-in Kotlin support compiles `.kt` files; the Compose compiler plugin handles
   `@Composable` functions.
4. `aapt2` compiles and links resources (`strings.xml`, themes, icons, XML configs) and
   merges manifests from the app and its libraries.
5. Kotlin bytecode is turned into DEX for Android, resources and native libraries are
   packaged, and the APK is signed with the debug keystore.
6. `lintDebug` runs static checks and writes an HTML report under
   `app/build/reports/lint-results-debug.html`.

`assembleDebug` and `lintDebug` both pass in this workspace. At the time of writing, Lint
reports **0 errors and 10 warnings**: mostly "newer version available" notices for
Gradle/AGP/SDK/Kotlin/AndroidX, plus a warning that the `mipmap-anydpi-v26` folder is
technically unnecessary at minSdk 26. The v26 folder is kept because the adaptive-icon
resource must be in a version-qualified folder for this build setup.

The debug APK merges no `INTERNET` permission. The only permission present is AndroidX's
own signature-protected `com.focusguard.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`,
which is a component-protection mechanism, not network access. The merged manifest can be
inspected at:

```text
app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml
```

Release builds are configured but not signed/distributed and keep minification off. V1 is
intended as a sideloaded debug APK.

## 6. Manifest and accessibility-service binding

The manifest declares two components.

### MainActivity

```xml
<activity
    android:name=".MainActivity"
    android:exported="true">
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>
</activity>
```

`exported="true"` is needed so the launcher can start it.

### FocusAccessibilityService

```xml
<service
    android:name=".service.FocusAccessibilityService"
    android:exported="true"
    android:label="@string/accessibility_service_label"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/accessibility_service_config" />
</service>
```

- `BIND_ACCESSIBILITY_SERVICE` is a signature-level permission held by the system. The
  service is exported so the system can find and bind to it, but other apps cannot bind
  because they do not hold that permission.
- The `<intent-filter>` and `<meta-data>` let Android's accessibility framework discover
  the service and its configuration.
- An accessibility service is **not** a started service. You do not call `startService()`.
  The user enables it in Settings; Android binds it and calls `onServiceConnected()`.
  When the user disables it, the binding goes away and event delivery stops.
- `onAccessibilityEvent()` receives events while enabled. `onInterrupt()` and `onDestroy()`
  are lifecycle callbacks the service overrides for cleanup.

### accessibility_service_config.xml

| Attribute | Value | Effect |
|---|---|---|
| `accessibilityEventTypes` | `typeWindowStateChanged\|typeWindowContentChanged` | Only window state changes and content changes are delivered. |
| `accessibilityFlags` | `flagReportViewIds` | Nodes include resource IDs (`viewIdResourceName`), which detection and debug use. |
| `canRetrieveWindowContent` | `true` | Lets the service read the active window's node tree. |
| `packageNames` | `com.google.android.youtube,com.instagram.android` | Restricts event delivery to the two apps named in the config. |
| `notificationTimeout` | `100` | Lets the framework batch/coalesce events on roughly a 100 ms cadence. |
| `accessibilityFeedbackType` | `feedbackGeneric` | Standard feedback category; Focus gives no spoken/haptic feedback. |
| `description` | string resource | The explanation shown in Android's accessibility settings. |

Why packages are restricted in both places:

- The XML restriction is enforced by Android's event dispatch.
- The service's handler map and `root.packageName` check are defense in depth. The root of
  the active window might not be from the package that produced an event (for example, a
  window transition or an overlay). Focus skips mismatches.

The service does not request `flagRetrieveInteractiveWindows`, `flagIncludeNotImportantViews`,
gesture capability, or other accessibility flags. Keeping the surface small makes the
behavior easier to audit.

### Privacy switches in the manifest

- `android:allowBackup="false"`
- `android:fullBackupContent="false"`
- `android:dataExtractionRules="@xml/data_extraction_rules"`

The data-extraction rules explicitly exclude `root`, `file`, `database`, `sharedpref`, and
`external` domains from both cloud backup and device-to-device transfer. Focus stores only
toggles and a counter, but the intent is that none of its local state leaves the device.

### Android 13+ restricted settings

Sideloaded apps on Android 13+ may be blocked from enabling an accessibility service until
the user allows restricted settings. The path is usually:

```text
Settings → Apps → Focus → three-dot menu → Allow restricted settings
```

Exact labels vary by OEM. Some phones only make that menu item available after the user
has first tried to enable the service and seen the restriction prompt. The Focus screen
also shows this instruction.

## 7. Runtime architecture and threads

```text
                    ┌──────────────────────────────────────────────┐
                    │ Focus app process                            │
                    │                                              │
  Accessibility     │  FocusAccessibilityService                   │
  framework ───────▶│    onAccessibilityEvent()  [main thread]     │
  (system)          │      ├─ rootInActiveWindow                   │
                    │      ├─ NodeTreeDumper (debug only)          │
                    │      ├─ handlers[packageName]                │
                    │      │    ├─ YouTubeHandler                 │
                    │      │    └─ InstagramHandler               │
                    │      ├─ performGlobalAction(BACK)            │
                    │      └─ serviceScope.launch { counter++ }   │
                    │              │                               │
                    │              ▼                               │
                    │        FocusPreferences (DataStore) ◀──┐     │
                    │              ▲                         │     │
                    │              │ settings Flow           │     │
                    │  MainActivity + Compose UI [main] ────┘     │
                    │    serviceEnabled state                      │
                    │    toggle writes + status button             │
                    └──────────────────────────────────────────────┘
                                   │
                                   ▼
                    Local DataStore file on the device
```

### Threads and coroutine scopes

| Work | Where it runs | Notes |
|---|---|---|
| Accessibility event handling, node-tree walking, debug dumping, `performGlobalAction` | Main thread inside the service's `onAccessibilityEvent` | These APIs are used against the current active window. There is no background polling. |
| DataStore collection (`settings` flow) | `serviceScope` on `Dispatchers.Default` | `onServiceConnected()` starts one collector; updates a `@Volatile` settings snapshot. |
| Counter write | `serviceScope` on `Dispatchers.Default` | Launched after a successful Back action. |
| Toggle writes from the UI | Coroutine started from Compose's `rememberCoroutineScope` | Runs while the Activity is alive. |
| UI settings observation | Compose on the main thread via `collectAsState` | Compose recomposes when the DataStore flow emits. |
| DataStore file I/O | DataStore's own serialized coroutine machinery | All `edit {}` operations are serialized. |

Important consequences:

- **No blocking waits.** `FocusPreferences` functions are `suspend`; the service never calls
  `runBlocking` and the UI never blocks the main thread on disk.
- **`@Volatile` only makes the settings reference visible across threads.** It does not make
  a multi-field decision transactional. The service reads one immutable `FocusSettings`
  snapshot per event; a preference change can land between events.
- **Accessibility work is on the main thread.** A large debug tree can slow the device; that
  is why Debug mode is opt-in, throttled, and capped. Normal detection walks the visible
  tree for each delivered event, with the framework's 100 ms notification timeout reducing
  event frequency.
- **The service scope is independent of the Activity.** Closing Focus does not stop the
  accessibility service; Android controls that. `onDestroy()` cancels the coroutine scope.
- **The service's default settings are off.** `private var settings = FocusSettings()`
  starts with both toggles false. Only after DataStore emits does it know the persisted
  values. That prevents a disabled blocking toggle from briefly acting as enabled after a
  service restart.

### What lives in which file

| File | Owns |
|---|---|
| `MainActivity.kt` | Hosts the Compose UI, calls `enableEdgeToEdge()`, refreshes service status on `onResume()`. |
| `ui/HomeScreen.kt` | All visible screen content, status card, switches, counter, instructions. |
| `ui/Theme.kt` | Material 3 color scheme selection, including dynamic color on Android 12+. |
| `data/FocusPreferences.kt` | DataStore instance, setting keys, `FocusSettings`, flow mapping, write operations, today's date key. |
| `rules/Rules.kt` | Package names and every detection selector. |
| `service/AppHandler.kt` | The small per-app contract. |
| `service/YouTubeHandler.kt` | Converts YouTube node trees to "Shorts / not Shorts". |
| `service/InstagramHandler.kt` | Always says "not a blocking target" in V1. |
| `service/FocusAccessibilityService.kt` | The event loop, package dispatch, debug trigger, Back action, cooldown/episode latch, counter trigger, enabled-status check. |
| `debug/NodeTreeDumper.kt` | Debug-only tree logging. |

## 8. The event pipeline and the blocking decision

Here is the service's `onAccessibilityEvent` in prose, in the same order as the code:

1. **Null and package checks.** An event must exist. Its package must map to a registered
   handler. YouTube and Instagram are the only registered packages.
2. **Event-type check.** Only `TYPE_WINDOW_STATE_CHANGED` and `TYPE_WINDOW_CONTENT_CHANGED`
   proceed. The XML config already filters these, but the code repeats the check.
3. **Get the active window root.** `rootInActiveWindow` may be null during transitions;
   if so, the event is dropped.
4. **Confirm the root belongs to the event's package.** If the event says YouTube but the
   active root is something else, skip it.
5. **Take one settings snapshot.** `current = settings`, then read the snapshot's
   `debugMode` and `blockYoutubeShorts`.
6. **Maybe dump the tree.** If Debug mode is on and at least 800 ms (uptime) has passed
   since the last dump, dump it. This happens before the blocking check, so Debug mode
   still works while Block Shorts is off.
7. **Check the blocking toggle.** If it is off, clear the episode latch and return.
8. **Ask the handler.** `handler.shouldBlock(root)` returns true only when the current
   screen should be left. Instagram always returns false. For YouTube, this is the Shorts
   detection covered in the next section.
9. **If not Shorts, clear the episode latch.** Seeing a non-Shorts screen is what re-arms
   the blocker for the next Shorts episode.
10. **Apply the cooldown and episode latch.**
    - `lastBackAt == 0L` means no Back has been sent yet.
    - Otherwise at least 1,000 ms must have elapsed since the previous Back.
    - `waitingForShortsToClose` must be false. If it is true, the service believes Shorts is
      still on screen from the previous Back and does not send another.
11. **Commit the state before acting.** Set `waitingForShortsToClose = true` and
    `lastBackAt = now`, then call `performGlobalAction(GLOBAL_ACTION_BACK)`.
12. **Count only accepted Back actions.** `performGlobalAction` returns a boolean. If true,
    launch `FocusPreferences.incrementBlockedToday()`. If false, log it and do not count.
13. **Always recycle the root.** The `finally` block recycles the `AccessibilityNodeInfo`
    root even on early returns, handler exceptions, or a failed Back. A `RuntimeException`
    is logged under the `FocusGuard` tag so the service survives it.

### Why two guards?

The cooldown and the episode latch solve different problems.

- **Cooldown (1 second)** is a minimum spacing rule. If the screen is briefly seen as
  non-Shorts and then Shorts is detected again within a second, the cooldown prevents a
  rapid second Back.
- **Episode latch (`waitingForShortsToClose`)** is stronger: once a Back is sent, Focus
  will not send another Back while Shorts is still the detected screen, regardless of how
  much time passes. It only re-arms after the handler reports a non-Shorts screen, the
  blocking toggle is off on an event, or the service is interrupted.

The latch is the main reason Focus cannot walk you out of YouTube through repeated Back
presses if a screen transition is slow. The tradeoff is that if Back is rejected or Shorts
remains visible for some other reason, Focus will not retry until the screen state changes
in a way the service observes. That is deliberate: to avoid a loop, the app prefers "stop
trying" over "press Back again and again."

### What the handler is — and is not — responsible for

`AppHandler.shouldBlock(root)` is **detection only**. It does not press Back, it does not
change settings, and it must not recycle the root (the service owns that). The service
owns the policy: is blocking enabled, may I act now, which global action, and should I
count it. This separation is what makes adding another app later mostly a detection
problem.

### The handler contract

```kotlin
interface AppHandler {
    val packageName: String
    fun shouldBlock(root: AccessibilityNodeInfo): Boolean
}
```

- `packageName` is the key used to build the service's handler map.
- `shouldBlock` returns true only for a screen the service should leave.
- Implementations may recycle child nodes they obtain, but must leave `root` alone.
- The service calls the handler for every matching event when blocking is enabled.

### Instagram in this pipeline

`InstagramHandler` returns false and nothing else. Instagram events still reach the service
so Debug mode can dump Instagram trees. With the block toggle on, an Instagram event
clears `waitingForShortsToClose`; that is harmless and actually helps re-arm the YouTube
blocker when the user switches apps.

## 9. Detection: Rules.kt and YouTubeHandler

### The node tree

Accessibility exposes an active window as a tree of `AccessibilityNodeInfo` objects. A
node has:

- `className` — for example `android.widget.FrameLayout`, `androidx.recyclerview.widget.RecyclerView`,
  or a YouTube-specific class.
- `viewIdResourceName` — for example `com.google.android.youtube:id/reel_recycler`.
- `contentDescription` — the accessibility label, often localized.
- `text` — visible text (debug only in Focus).
- `isVisibleToUser` — whether the node reports visible to the user.
- children — accessed via `childCount` and `getChild(index)`.

Focus only requests `flagReportViewIds`, so nodes that are present expose resource IDs.
Detection never uses screen coordinates or accessibility bounds.

### How YouTubeHandler walks the tree

1. It checks the root node as a possible strong signal.
2. It puts the root's children onto an `ArrayDeque`.
3. It pops nodes in a depth-first order (stack-based).
4. For each node:
   - If `isVisibleToUser` is true, test strong signals and then supporting signals.
   - Return true immediately on a strong match or when enough supporting matches accumulate.
   - Add the node's children to the stack regardless of visibility, then recycle the node.
5. Whichever way it returns, the `finally` block recycles any nodes still waiting on the
   stack. The root is left alive for the service.

Only **visible** matching nodes count toward detection. Children under an invisible parent
are still traversed, but the invisible parent itself cannot trigger a match. This matters
for YouTube's view hierarchy, which can keep preloaded or transitioning views attached.

### The four rule lists

All of these live in `rules/Rules.kt` and are marked candidate selectors to verify:

| List | Default values | Match rule | Effect |
|---|---|---|---|
| `YOUTUBE_SHORTS_VIEW_IDS` | `reel_recycler`, `reel_watch_fragment_root`, `reel_player_page_container`, `shorts_player_container` | Node's `viewIdResourceName` suffix after the last `/` is in the set | One visible match is enough to call the screen Shorts. |
| `YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS` | `reel_progress_bar`, `reel_action_bar`, `reel_channel_bar`, `reel_watch_engagement_bar`, `reel_watch_player`, `reel_watch_scrubber` | Same ID-suffix match | Each visible matching node adds one to a counter. At `YOUTUBE_SHORTS_MIN_SUPPORTING_NODES` (2), the screen is treated as Shorts. |
| `YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS` | Empty (`setOf()`) | Exact, trimmed, case-insensitive match on `contentDescription` | A visible match is a strong signal. Empty on purpose. |
| `YOUTUBE_SHORTS_CLASS_NAME_SIGNALS` | Empty (`setOf()`) | Exact fully-qualified class name match | A visible match is a strong signal. Empty on purpose. |

Notes on matching details:

- Resource IDs are compared after the final `/`, so `com.google.android.youtube:id/reel_recycler`
  is stored as `reel_recycler`. The package prefix is intentionally not required in the rule.
- Supporting matches count visible **nodes**, not unique IDs. Two nodes with the same
  supporting ID count as two.
- Content descriptions must match exactly (apart from surrounding whitespace and case). A
  description that merely contains "Shorts" does not match unless the whole configured
  string matches.
- The strong description and class lists are empty by default because they are the two
  riskiest signals to guess. Generic labels like "Shorts" occur on the home feed. The
  comments in `Rules.kt` warn against adding them.

### Why these signals?

The primary/supporting view IDs were seeded from public open-source Shorts blockers and a
Stack Overflow discussion (links at the end). They have **not** been verified against the
YouTube build on your phone. YouTube can change resource IDs, A/B-test layouts by account,
and rename internal views. The IDs are therefore candidates.

The design tries to make the common failure safe:

- Strong IDs are `reel_*`/Shorts player containers, expected to exist only on the player.
- Supporting IDs require two visible nodes before triggering.
- Generic "Shorts" text is not trusted.
- A content-description or class signal must be manually added after verifying it is
  player-only.
- Only nodes reporting `isVisibleToUser = true` can trigger.

If YouTube changes the IDs, the likely failure is that Focus stops blocking Shorts, not
that it blocks the home feed. If you add a careless generic description, you could create
the opposite failure. Test on the home feed, Shorts shelf, normal video playback, search
results, and subscriptions after every rule change.

### How to update the rules safely

1. Turn on Debug mode in Focus and enable the accessibility service.
2. Run `adb logcat -c` and then `adb logcat -s FocusGuardDump`.
3. Open YouTube home. Capture a dump. Search for lines containing `Shorts` or `reel_`.
4. Open the Shorts player. Capture another dump.
5. Open a normal video. Capture a third dump.
6. Look for `id=...` values that appear with `visible=true` **only** in the Shorts-player
   dump. That is the strongest evidence for a new primary ID.
7. If the candidate is weaker, add it to the supporting list and check that at least two
   supporting nodes appear only on the player.
8. If you find an unambiguous content description, add the exact string to
   `YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS`. Remember it is likely localized.
9. Never add generic words like "Shorts" or "Short". Never rely on a text label that also
   appears in the home shelf.
10. Rebuild, reinstall, turn Debug mode off, and verify every screen listed above.

The rules are code, not runtime configuration. Changing `Rules.kt` requires a new APK.

## 10. Debug mode: the node-tree microscope

Debug mode is a boolean preference. The service reads it in `onAccessibilityEvent`. When
true and the active root matches the event's package, it calls `NodeTreeDumper.dump()`.
The dump is a snapshot of the foreground screen's accessibility tree.

### What gets logged and where

Tag: `FocusGuardDump`, level debug. One header line and one line per node, for example:

```text
D/FocusGuardDump: ===== com.google.android.youtube | TYPE_WINDOW_CONTENT_CHANGED =====
D/FocusGuardDump:   [0] class=android.widget.FrameLayout id=android:id/content desc=- text=- visible=true
D/FocusGuardDump:     [1] class=android.widget.LinearLayout id=com.google.android.youtube:id/... desc=- text=- visible=true
D/FocusGuardDump:       [12] class=android.widget.FrameLayout id=com.google.android.youtube:id/reel_recycler desc=- text=- visible=true
```

Each node line contains:

- Index (`[12]`), indentation for depth (capped display indentation).
- `class=` — node class name.
- `id=` — `viewIdResourceName`, full package-qualified value.
- `desc=` — `contentDescription`, normalized to one line.
- `text=` — `node.text`, normalized to one line.
- `visible=` — `isVisibleToUser`.

`-` means the field was null/empty. Newlines, carriage returns, and tabs inside text or
descriptions are escaped as `\n`, `\r`, `\t`, so each node remains one Logcat line. Each
field is truncated at 200 characters. The dump stops after 1,200 nodes; if it hits that
limit it logs `===== truncated at 1200 nodes =====` and recycles the unvisited nodes.
Nodes deeper than 50 levels are not enqueued, though they are not separately marked.

### Throttling and lifecycle

- Dumps happen at most once per 800 ms of system uptime.
- The dump happens before the blocking toggle check, so it works with Block Shorts off.
- Both YouTube and Instagram events can produce dumps; Instagram has no blocking logic,
  just visibility into its tree.
- The dump routine logs the root and descendants, and recycles every non-root node it
  fetched. It does not recycle the root; the service still needs it for detection and
  recycles it in its own `finally` block.
- Only nodes that are actually returned by the active window are dumped. If the active
  window is a dialog or overlay from another package, the package check skips the event.

### How to capture logs

```powershell
# Clear old logs
adb logcat -c

# Follow only FocusGuardDump
adb logcat -s FocusGuardDump

# One-shot dump, useful on Windows
adb logcat -d -s FocusGuardDump | Select-String "reel_"
```

The block service also writes normal informational lines under tag `FocusGuard` when it
decides to send Back. `FocusGuardDump` is specifically the detailed tree.

### Why Debug mode is separate from normal blocking

Normal blocking reads only visibility and view IDs (and configured description/class
signals). It does not read text. Debug mode reads and logs text and descriptions because
that is exactly what a developer needs to understand the screen. It is therefore:

- **Off by default.**
- **Local only** — Logcat on the device, but readable over ADB.
- **Potentially sensitive** — screen text may include titles, captions, messages, etc.
- **Noisy and slower** — turn it off once selectors are found.

Logcat output is not sent anywhere by Focus. It is still a local debugging interface; treat
it like a screen recording of the app's visible text.

## 11. UI, DataStore, and the daily counter

### The one Compose screen

`MainActivity`:

- calls `enableEdgeToEdge()` and sets Compose content inside `FocusTheme`.
- holds a `mutableStateOf(false)` property for `serviceEnabled`.
- refreshes `serviceEnabled` in `onResume()` using `FocusAccessibilityService.isEnabled(this)`.

`FocusHomeScreen`:

- collects `FocusPreferences.settings(context)` with `collectAsState(initial = FocusSettings())`.
- renders a vertically scrolling column inside a `Scaffold`.
- uses one column of cards: app title, status card, settings card, counter card, Android 13+
  info card, privacy note.
- launches the system accessibility settings screen via
  `Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)` from the status card button.
- writes each switch through a coroutine to `FocusPreferences`.

Sections:

1. **Status card** — green dot + "Accessibility service is on" or grey + off, a one-line
   explanation, and the settings button. It is colored with `primaryContainer` when enabled.
2. **Settings card** — two rows, each a whole-row toggle (`Modifier.toggleable(role = Role.Switch)`)
   with the actual `Switch` set to `onCheckedChange = null`. This avoids competing tap
   targets and gives the row a single accessible switch semantic.
3. **Counter card** — "Shorts blocked today", the number in large type, "Resets automatically
   at midnight."
4. **Android 13+ tip card** — the restricted-settings steps.
5. **Privacy note** — no internet permission, no analytics, local data only.

`R.string.*` holds all user-facing copy. The theme uses Material 3 dynamic colors on
Android 12+ and the default Material 3 light/dark schemes on older devices. Light/dark
launch themes exist only so the first frame before Compose draws has a matching background.

### How the status check works

`FocusAccessibilityService.isEnabled(context)`:

1. Builds the expected `ComponentName(context, FocusAccessibilityService::class.java)`.
2. Reads `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` (a colon-separated list of
   flattened component names).
3. Returns true if any entry equals the expected component.

This answers "is Focus enabled in the system accessibility list?" It does not prove the
service process is currently alive and bound. A crash loop or system-killed service can
still leave the setting enabled. That is acceptable for a single-screen personal tool and
avoids shared mutable static state between the Activity and the service.

Because the check runs on `onResume` rather than on a timer, returning from Android
Settings updates the card. Rotating or reopening the app also re-runs the check. Toggling
inside Focus itself does not change the service status.

### DataStore schema

The DataStore name is `focusguard_preferences`; it is a Preferences DataStore file under
the app's private `files/datastore/` directory.

| Key | Type | Default | Meaning |
|---|---|---|---|
| `block_youtube_shorts` | Boolean | `false` | Master enable for YouTube Shorts blocking. |
| `debug_mode` | Boolean | `false` | Enables `FocusGuardDump` tree dumps. |
| `blocked_count` | Int | `0` | Number of accepted Back actions on `blocked_date`. |
| `blocked_date` | String | none | ISO local date (`YYYY-MM-DD`) the count belongs to. |

`FocusSettings` is the immutable UI/service model:

```kotlin
data class FocusSettings(
    val blockYoutubeShorts: Boolean = false,
    val debugMode: Boolean = false,
    val blockedToday: Int = 0,
)
```

`FocusPreferences.settings(context)` exposes a `Flow<FocusSettings>`:

- reads `.data` from DataStore;
- catches `IOException` on reads, logs a warning, and emits `emptyPreferences()` so the app
  falls back to defaults;
- maps each preference snapshot to `FocusSettings`;
- computes `blockedToday` as the stored count only if `blocked_date == LocalDate.now().toString()`,
  otherwise 0.

Writes:

- `setBlockYoutubeShorts`, `setDebugMode` use `dataStore.edit { }` and set one key.
- `incrementBlockedToday` runs one `edit` that either increments the count for today or
  resets the date and sets the count to 1.
- All writes are serialized by DataStore. If the date stored is stale, the first increment
  of the new day resets the count; today's count maps to 0 before that.
- Catches `IOException` on writes, logs under `FocusGuard`, and does not crash the UI or
  service. A failed write can lose a toggle change or a count increment.

The app never reads text content into DataStore. Only booleans, an integer, and a date
string are stored.

### The midnight edge case

The "today" check is evaluated when the flow maps a preference snapshot (and when an
increment is written). There is no midnight timer. If the Focus UI stays open across
midnight with no DataStore emission, the screen can continue to show yesterday's number
until the DataStore emits, the UI is reopened/recreated, or the first new-day increment
happens. The next increment always corrects the stored date and count. This is a cosmetic
edge case, not a correctness issue for blocking, but it is worth knowing.

### Why both toggles default off

The defaults are false in three places:

1. The `FocusSettings` constructor defaults.
2. The DataStore read mapping (missing key → false).
3. The service's initial in-memory `settings` value.

The service starts with false until DataStore emits persisted values. Enabling the
accessibility service alone therefore cannot start blocking before the user has turned on
"Block YouTube Shorts." This is a fail-safe default: an enabled accessibility permission is
not the same as consent to a specific blocking action.

### Compose state note

The screen uses `collectAsState` rather than `collectAsStateWithLifecycle`; there is no
ViewModel and no flow collection tied to a lifecycle owner. That is sufficient for one
screen with local preferences. If the UI grows, moving the state into a ViewModel or using
lifecycle-aware collection would be the next step. For V1 it keeps the data flow easy to
follow.

## 12. Per-app handlers and adding Instagram later

The handler interface exists so future per-app logic does not leak into the service. V1
ships two handlers and registers them:

```kotlin
private val handlers: Map<String, AppHandler> =
    listOf(YouTubeHandler(), InstagramHandler()).associateBy { it.packageName }
```

`YouTubeHandler` implements the detection described above. `InstagramHandler` returns
false. Both are stateless. The service calls the matching handler only after confirming
the active root package.

To add Instagram Reels blocking later:

1. Use Debug mode to inspect the Instagram Reels player and find stable, player-only
   selectors. Put new selector lists in `Rules.kt`; the rules file remains the single place
   for detection data.
2. Implement `InstagramHandler.shouldBlock(root)` using the same visible-node/stack pattern
   as `YouTubeHandler`.
3. Decide what the shared daily counter should mean. V1's label says "Shorts blocked today"
   and the DataStore key is one counter. Adding Reels means either renaming it to something
   like "Blocked today" or adding a separate counter and UI. Do not silently count Reels
   as Shorts.
4. Check whether Android's package filter already includes the app. Instagram is already
   in `accessibility_service_config.xml`, so no XML change is needed for Reels.
5. If a new app is added, update `packageNames` in the XML, add its package constant/handler
   and register it in the service's list.
6. Update `README.md` and this local note. Rebuild and verify both the target app and every
   non-target screen (home, feed, search) for false positives.

For a third app, the handler interface, service map, XML package list, and Rules.kt all
have to agree. That duplication is intentional: Android's config is the enforcement
boundary, and the Kotlin map is the routing/defense layer.

## 13. Failure modes, edge cases, and known limitations

| Situation | What happens | Why / consequence |
|---|---|---|
| Service disabled by user or system | No events, no Back actions, no debug dumps. Official apps work normally. | The framework simply does not bind/deliver. Focus cannot alter them in the first place. |
| Focus process crashes or is killed | Android manages the accessibility binding; event handling stops. | Worst case from Focus is a Back it already sent. The target apps are unchanged. |
| DataStore missing/corrupt on read | Flow logs a warning and emits empty preferences → both toggles off, count 0. | Fail-safe: no blocking until settings can be read again. |
| DataStore write fails | Logged under `FocusGuard`; UI/service continue. | A toggle may not persist and a count may be missed. No crash. |
| Handler or node traversal throws a `RuntimeException` | Caught/logged by the service; root is recycled in `finally`; the event is skipped. | One bad event does not crash the service. Detection may miss that event. |
| `performGlobalAction(BACK)` returns false | The latch and cooldown are still set; the action is not counted. No retry while Shorts remains visible. | Avoids hammering a broken Back action. You may have to leave/return to trigger blocking again. |
| Shorts stays visible after Back | Latch stays true; no further Back until a non-Shorts screen is observed. | Prevents a Back loop that could exit YouTube. Tradeoff: no retry in-place. |
| Shorts detected again within 1 s | Cooldown blocks the second action. | Prevents rapid back-to-back actions during edge transitions. |
| Non-Shorts screen is never observed after Back (e.g., unusual direct entry/exit sequence) | Latch can remain armed only for a later Shorts episode if no non-Shorts event arrives first. | Event-driven state needs an observation of the "off" screen to re-arm. Normal navigation produces such events. |
| YouTube changes its view IDs | Detection returns false; Shorts plays normally, no Back. | Candidate selectors are not verified and can age out. Use Debug mode and update `Rules.kt`. |
| Overly broad rule (e.g., generic "Shorts" description) | Home/shelf screens can be mistaken for Shorts and receive a Back. | The strong description/class lists are empty for this reason; verify every new selector. |
| Block toggle just changed | The service may use the previous snapshot for events that arrive before the DataStore flow emits. | Settings propagation is asynchronous. The window is small; keeping toggles off by default makes startup safe. |
| Device locale changes | Configured content-description signals may stop matching if YouTube localizes them. | View IDs are locale-independent; descriptions are not. Prefer IDs. |
| Shorts entered as the only YouTube screen | A single Back can exit YouTube to the launcher. | Back is YouTube's own back-stack behavior; Focus only sends one Back and does not retry. |
| Debug mode left on | Logs grow, CPU work increases, and on-screen text is written to local Logcat. | Opt-in, throttled at 800 ms, capped at 1,200 nodes/depth 50, fields at 200 chars. |
| Counter across midnight while UI stays open | Stored count resets lazily; screen can show yesterday's number until next emission. | No midnight timer. Next increment maps to the new date. |
| Activity rotated/recreated | `serviceEnabled` is recomputed in `onResume`; toggles/counter come from DataStore. | UI state is split between Compose state and durable preferences. |
| App is sideloaded on Android 13+ | Enabling accessibility may require "Allow restricted settings." | System installation policy; Focus shows instructions. |

Other known limitations from the README:

- Only the Shorts player is targeted, not the Shorts tab/shelf/search/notifications.
- No Instagram blocking yet.
- No tests run on a device or emulator in this repository.
- Debug output may be incomplete for very large trees because of the caps.
- The daily counter counts accepted Back actions, not unique Shorts.
- The UI's status is "enabled in system settings," not a health check of the service.
- OEM battery optimization can disable or kill accessibility services; Focus does not request
  an exemption.
- `targetSdk 36` is used; Android's latest platform upstream may be newer by the time you
  read this.

## 14. Verification: what was checked and what was not

Checked while building V1:

- `.\gradlew.bat assembleDebug` completed successfully.
- `.\gradlew.bat lintDebug` completed successfully with 0 errors. Remaining warnings are
  version-freshness notices and the `mipmap-anydpi-v26` qualifier warning.
- The APK and merged manifest contain no `android.permission.INTERNET`.
- The merged manifest contains the expected activity and bound accessibility service.

Not checked here:

- No phone or emulator test run.
- No real YouTube/Instagram login/account state.
- No verification that the current YouTube build uses the candidate IDs in `Rules.kt`.
- No automated tests (there are no `src/test` or `src/androidTest` sources).
- No performance measurement while Debug mode is on.

Manual device checklist (compressed from `README.md`):

1. Install and launch. Status is off before enabling the service.
2. Enable **Focus Shorts blocker**; return to Focus; status is on. Disable it; status goes
   back to off. On Android 13+, verify the restricted-settings flow.
3. Turn Debug mode on. Open YouTube home, Shorts, and a normal video. Confirm tagged dumps
   look correct. Open Instagram screens and confirm dumps appear. Turn Debug mode off and
   confirm dumps stop.
4. With blocking on, verify home and normal video playback are left alone.
5. Open Shorts. Verify exactly one Back, landing on the previous screen rather than out of
   the app. Reopen Shorts and verify it blocks again.
6. Turn blocking off; verify Shorts is not blocked. Turn it on again; verify it resumes.
7. Verify the counter increments on blocked Shorts, survives closing/reopening Focus, and
   resets on the next local date.
8. Disable Focus's accessibility service and verify YouTube and Instagram behave normally.
9. Use Debug mode to confirm the actual Shorts view IDs on your YouTube version. If they
   differ, update `Rules.kt`, rebuild, reinstall, and repeat the checks.

## 15. Troubleshooting

| Symptom | Things to check |
|---|---|
| Focus is not listed under Accessibility | Launch Focus once so it appears as an installed app. On Android 13+, use `Allow restricted settings`. Some OEMs use a different menu label; search for "restricted settings". |
| Status card stays off after enabling | Return to Focus (triggering `onResume`). Confirm the enabled entry is Focus Shorts blocker and the service label under Downloaded apps. Reopen the app if needed. |
| Status says on but Shorts is not blocked | Confirm **Block YouTube Shorts** is on. Turn on Debug mode and check whether Shorts is being detected. The candidate IDs may not match your YouTube version. |
| Debug logs do not appear | Confirm the accessibility service is enabled and Debug mode is on. Check the tag with `adb logcat -s FocusGuardDump`. Confirm you are on YouTube or Instagram. If no events fire, interact with the screen to generate content changes. |
| Dumps appear but not for Shorts | The service may be seeing a different package/root or missing nodes. Interact with the Shorts screen to generate more events, and verify the dump header package and the `id=` fields. |
| Blocking fires on the home feed | Immediately turn **Block YouTube Shorts** off and disable the service if needed. Inspect the rules; remove any overly generic description/class signals or IDs that also appear on home. Only visible nodes should count, but broad signals are still risky. |
| Blocking happens once, then not again | That is by design if the service never observes a non-Shorts screen to clear the latch. Leave Shorts (or switch apps) so a non-Shorts event can re-arm it. |
| Counter did not increase | The Back action may have been rejected (`performGlobalAction` false), or the DataStore write failed. Check Logcat tag `FocusGuard` for the action result and write warning. |
| "A newer version is available" lint warnings | Expected. Versions are pinned to the installed AGP/Kotlin toolchain. Upgrade toolchain pieces together and re-verify on device. |
| Build can't find the SDK | Set `ANDROID_HOME` or create an ignored `local.properties` with `sdk.dir=...`. On Windows, escape the drive colon: `sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk`. |

Useful adb commands:

```powershell
adb logcat -c
adb logcat -s FocusGuardDump
adb logcat -s FocusGuard
adb logcat -d -s FocusGuardDump | Select-String "reel_"
adb shell dumpsys accessibility
```

The last command only shows the device's accessibility state; its exact output varies by
Android version and OEM.

## 16. Experiments and self-check questions

Safe exercises for understanding the code:

1. **Change the cooldown** in `FocusAccessibilityService.kt` from 1,000 ms to 2,000 ms,
   rebuild, and predict what changes and what does not. The episode latch still prevents
   repeat Backs while Shorts remains visible; the cooldown only widens the re-entry gap.
2. **Add a log line** in `YouTubeHandler` that prints which rule matched. Watch it under
   the `FocusGuard` tag. Then remove it or make it Debug-only before using the app normally.
3. **Add a selector you found** to `Rules.kt`, test it on home, Shorts, and normal video,
   then decide whether it belongs in the primary or supporting list.
4. **Add a new preference** by copying one toggle end-to-end: key, `FocusSettings` field,
   mapping, setter, UI row. Notice how many places have to agree.
5. **Look at the DataStore file** in a debug build with
   `adb exec-out run-as com.focusguard.app ls -l files/datastore`, or inspect the app's
   private storage through Android Studio's Device Explorer. The file is binary protobuf,
   so it is not human-readable; the exercise is to confirm where the local state lives,
   not to read the keys from the file.
6. **Use `adb logcat` to correlate events** with what is on screen. Notice that Focus receives
   events only while the service is enabled and only from the two allowed packages.

Self-check questions:

- Why does Focus not need the `INTERNET` permission?
- Why are both toggles `false` in three different places instead of only in the UI?
- What is the difference between the cooldown and `waitingForShortsToClose`?
- Why can a visible Shorts label on the home feed not trigger a block by itself?
- What happens to `root` at the end of every code path in `onAccessibilityEvent`?
- Why must a new handler not recycle the root node?
- Which part of the app reads on-screen text, and when?
- What would you change to block Instagram Reels, and what would that do to the "Shorts
  blocked today" label?

## 17. Glossary

- **AccessibilityService** — an Android component the user enables in system settings so it
  can receive accessibility events and, with permission, inspect window content.
- **AccessibilityEvent** — a notification from the framework that a window or its content
  changed.
- **AccessibilityNodeInfo** — one node in the active window's accessibility tree.
- **`viewIdResourceName`** — the resource ID of a view, formatted as
  `package:id/name`, when view IDs are reported.
- **`contentDescription`** — a human-readable accessibility label attached to a view.
- **`isVisibleToUser`** — the node's report of whether it is visible to the user.
- **`GLOBAL_ACTION_BACK`** — the system Back action passed to `performGlobalAction`.
- **Package name** — Android's app identifier: `com.google.android.youtube`,
  `com.instagram.android`, `com.focusguard.app`.
- **DataStore** — AndroidX's asynchronous, transactional preferences/file storage. This
  project uses the Preferences DataStore.
- **Flow** — Kotlin coroutines' cold asynchronous stream. `FocusPreferences.settings()`
  returns a flow of settings snapshots.
- **Compose** — Jetpack Compose, the declarative UI toolkit used for the screen.
- **Recomposition** — Compose re-running composable functions when observed state changes.
- **BOM** — Bill of Materials; aligns versions of multiple related libraries.
- **AGP** — Android Gradle Plugin.
- **Gradle wrapper** — the checked-in scripts/jar that download and run a pinned Gradle
  version, so builds do not depend on a globally installed Gradle.
- **minSdk / compileSdk / targetSdk** — minimum device API, API used to compile, and API
  level the app targets for compatibility behavior.
- **Logcat** — Android's logging system. Focus uses tags `FocusGuard` (service messages)
  and `FocusGuardDump` (debug tree dumps).
- **IPC** — inter-process communication. Focus does not call YouTube over Binder; it uses
  system accessibility and a global action.

## 18. Reference links

Official Android documentation:

- [Create an accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service)
- [AccessibilityService API reference](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)
- [AccessibilityServiceInfo configuration](https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo)
- [Jetpack Compose setup and BOM](https://developer.android.com/develop/ui/compose/setup)
- [Compose BOM to library version mapping](https://developer.android.com/develop/ui/compose/bom/bom-mapping)
- [DataStore](https://developer.android.com/topic/libraries/architecture/datastore)
- [AGP built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)
- [Gradle wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html)
- [Android Auto Backup and data extraction rules](https://developer.android.com/identity/data/autobackup)

Selector seed sources (not verified against your device):

- [UnShort — open-source YouTube Shorts blocker](https://github.com/lextis/unshort-android)
- [Stack Overflow: How can we consistently detect YouTube Shorts screen in an Android Accessibility Service?](https://stackoverflow.com/questions/79400328/how-we-can-consistently-detect-youtube-shorts-screen-in-an-android-accessibility)

When the code changes, update this file and `README.md` together, then rebuild, run lint,
and repeat the device checks.
