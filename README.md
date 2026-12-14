# Focus (FocusGuard)

Focus is a personal-use Android app that watches the official YouTube and Instagram apps
through an `AccessibilityService`. In V1 it does one thing: when the YouTube Shorts player
appears, it presses the system Back action once so you return to the screen you came from.

It never modifies YouTube or Instagram, has no Internet permission, and keeps all state on
the device.

## V1 scope

- Kotlin + Jetpack Compose, single Android module, package `com.focusguard.app`
- `minSdk 26`, `compileSdk 36`, `targetSdk 36`
- One `AccessibilityService`, restricted to `com.google.android.youtube` and
  `com.instagram.android`
- YouTube Shorts blocking with a single `GLOBAL_ACTION_BACK`, a 1-second cooldown, and
  no retry while the Shorts screen is still showing
- Debug mode that dumps the foreground YouTube/Instagram accessibility node tree to
  Logcat under the tag `FocusGuardDump`
- A one-screen Compose UI: service status, accessibility-settings button, two toggles,
  today's blocked count, and Android 13+ sideload instructions
- No Instagram blocking logic yet; `InstagramHandler` is a deliberate no-op

## Requirements

- Android Studio with Android SDK Platform 36 and Build-Tools 36.x, or
- JDK 17 or newer, `ANDROID_HOME` pointing at an Android SDK with Platform 36 installed
- An Android 8.0+ (API 26+) phone with the official YouTube and Instagram apps

The project uses the Gradle wrapper (Gradle 9.4.1) and Android Gradle Plugin 9.2.1.
AGP 9 compiles Kotlin itself, so there is no separate `kotlin-android` plugin.

## Project layout

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/focusguard/app/
│   ├── MainActivity.kt
│   ├── data/FocusPreferences.kt       # DataStore: toggles and daily counter
│   ├── debug/NodeTreeDumper.kt        # FocusGuardDump logging
│   ├── rules/Rules.kt                 # ALL detection selectors
│   ├── service/
│   │   ├── AppHandler.kt
│   │   ├── FocusAccessibilityService.kt
│   │   ├── YouTubeHandler.kt
│   │   └── InstagramHandler.kt
│   └── ui/
│       ├── HomeScreen.kt
│       └── Theme.kt
└── res/xml/
    ├── accessibility_service_config.xml
    └── data_extraction_rules.xml
```

## Build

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

You can also open the folder in Android Studio and run the `app` configuration.

If Gradle cannot find the Android SDK, set `ANDROID_HOME`, or create an untracked
`local.properties` containing:

```properties
sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk
```

## Install

With USB debugging enabled and the phone connected:

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or select the device in Android Studio and press Run. The app is intended for sideloading,
so the debug APK is enough; no release signing setup is included.

## Enable the service

1. Open **Focus** on the phone.
2. Tap **Open accessibility settings**.
3. Find **Focus Shorts blocker** (under **Downloaded apps** on many phones) and enable it.
   Accept Android's accessibility warning.
4. Return to Focus. The status card should say **Accessibility service is on**.
5. Turn on **Block YouTube Shorts**.

Both toggles are off on a fresh install. Enabling the accessibility service by itself does
not start blocking until you turn on **Block YouTube Shorts**.

### Android 13+ "Allow restricted settings"

Android 13 and newer can block sideloaded apps from enabling accessibility services. If
Android will not let you enable Focus:

1. Open the Focus app once so it appears in Settings.
2. Go to **Settings → Apps → Focus**.
3. Tap the **three-dot menu** and choose **Allow restricted settings**.
4. Return to **Settings → Accessibility** and enable **Focus Shorts blocker**.

The exact menu labels vary by phone maker. On some devices the "Allow restricted settings"
item only becomes available after you have first tried to enable the service and seen the
restricted-settings message.

## How blocking works

- The accessibility service config limits events to the official YouTube and Instagram
  packages and listens for `typeWindowStateChanged` and `typeWindowContentChanged`.
- The service reads the active window root, confirms its package, and hands it to the
  handler registered for that package.
- `YouTubeHandler` walks the node tree and matches **visible** nodes against the selectors
  in `Rules.kt`. `InstagramHandler` always returns false in V1.
- When Shorts is detected, the service sends `GLOBAL_ACTION_BACK` once, starts a 1-second
  cooldown, and will not fire again while Shorts is still the detected screen. Seeing any
  non-Shorts screen re-arms it. This avoids a Back loop that could walk you out of YouTube.
- The daily counter is incremented only when the Back action is accepted. The count and
  its date live in Jetpack DataStore and reset when the device's local date changes.

## Debug mode: find real selectors

Debug mode logs the foreground YouTube or Instagram accessibility tree with tag
`FocusGuardDump`. It works independently of the block toggle and also works for Instagram.

1. Connect the phone with USB debugging enabled.
2. In Focus, turn on **Debug mode**.
3. Clear old logs and watch the tag:

   ```powershell
   adb logcat -c
   adb logcat -s FocusGuardDump
   ```

4. Open YouTube on its home feed, then open Shorts, then open a normal video. Leave
   Instagram on a few screens as well.
5. Read the logged lines. They look like:

   ```text
   D/FocusGuardDump: ===== com.google.android.youtube | TYPE_WINDOW_CONTENT_CHANGED =====
   D/FocusGuardDump:   [12] class=android.widget.FrameLayout id=com.google.android.youtube:id/reel_recycler desc=- text=- visible=true
   ```

Each line includes class name, `viewIdResourceName`, content description, text, and
visibility. The tree is throttled to one dump per 800 ms, stops after 1,200 nodes or
depth 50, and truncates text/description fields to 200 characters. Turn Debug mode off when
you are finished.

> Debug logs can contain on-screen titles, captions, and other text from YouTube or
> Instagram. They stay on the device and are visible through Logcat, so use Debug mode only
> while you are finding selectors.

## Updating Rules.kt

All selectors are in:

```text
app/src/main/java/com/focusguard/app/rules/Rules.kt
```

Every selector in the file is a **candidate, verify on device**. They have not been
confirmed against a current YouTube release.

- `YOUTUBE_SHORTS_VIEW_IDS` — a visible match on any one of these blocks the screen.
- `YOUTUBE_SHORTS_SUPPORTING_VIEW_IDS` and `YOUTUBE_SHORTS_MIN_SUPPORTING_NODES` —
  weaker signals that must appear together.
- `YOUTUBE_SHORTS_CONTENT_DESCRIPTION_SIGNALS` — empty on purpose. Add only descriptions
  that Debug mode shows **only** on the Shorts player. Do not add a generic `"Shorts"`
  label: it also appears on the home tab and Shorts shelf, and would block the home feed.
- `YOUTUBE_SHORTS_CLASS_NAME_SIGNALS` — empty on purpose. Add only player-only classes.

Resource IDs are compared after the final `/`, so
`com.google.android.youtube:id/reel_recycler` is written as `reel_recycler`. Content
descriptions are matched exactly, ignoring case; they are localized, so compare them with
the language your phone uses. After editing the rules, rebuild and reinstall the APK.

If you need to monitor different packages, update both `Rules.kt` and
`res/xml/accessibility_service_config.xml` (`android:packageNames`).

## Privacy and permissions

- No `INTERNET` permission is requested; the built APK has no network permission.
  (AndroidX adds its own non-exported receiver signature permission, which is not a
  network permission.)
- No analytics, ads, accounts, or network libraries.
- App settings and the daily counter are stored locally with Jetpack DataStore.
- `allowBackup="false"`, `fullBackupContent="false"`, and the exclusions in
  `res/xml/data_extraction_rules.xml` keep app data out of cloud backup and
  device-to-device transfer.
- Regular blocking inspects view IDs and visibility. Text fields are read only by Debug
  mode, and are written only to local Logcat.

## Verify manually on your phone

The code builds, but these behaviors need a real device and the real YouTube app:

1. **Install and launch** the APK. The status card shows **off** before you enable the
   service.
2. **Service status** switches to **on** after enabling Focus in Accessibility settings,
   and switches back to **off** after disabling it.
3. **Debug mode** produces `FocusGuardDump` lines for YouTube and for Instagram, and stops
   after you turn it off.
4. On the **YouTube home feed**, no automatic Back action occurs.
5. In **normal YouTube video playback**, no automatic Back action occurs.
6. Opening **Shorts** triggers exactly one Back action and lands on the previous screen
   rather than leaving the app. Opening Shorts again triggers it again.
7. Turning **Block YouTube Shorts off** stops the Back action; turning it on again resumes
   blocking.
8. The **daily counter** increases on each blocked Short, survives closing and reopening
   Focus, and resets after the local date changes.
9. With Focus's accessibility service **disabled**, YouTube and Instagram behave exactly as
   before.
10. On Android 13+, the **restricted-settings** flow works on your phone.
11. The **real Shorts IDs** on your YouTube version are confirmed in Debug mode. If
    detection misses Shorts, update `Rules.kt` and retest.

## Known limitations

- **Candidates are not verified.** The seed IDs came from public open-source Shorts
  blockers (see links below), but YouTube can change its layout at any time. If blocking
  does not fire, use Debug mode and update `Rules.kt`.
- **Only the Shorts player is targeted.** The Shorts tab, home-feed shelf, search results,
  and notifications are not blocked. Entering Shorts and then pressing Back is the V1
  behavior.
- **Back depends on YouTube's own back stack.** V1 sends one Back action and deliberately
  does not retry while Shorts remains on screen. If Shorts was opened directly as the only
  YouTube screen, Back may leave YouTube; that is the app's normal navigation behavior.
- **The counter counts Back actions, not unique Shorts.** A Back action that the system
  rejects is not counted.
- **No Instagram blocking yet.** Instagram is included so Debug mode and future handlers
  work.
- **Accessibility detection is best-effort.** Visibility, node exposure, and view IDs are
  controlled by YouTube. OEM battery savers can also disable or kill accessibility
  services in the background; Focus does not request a battery-optimization exemption.
- **Debug mode is noisy and not private in the same way as normal operation.** It logs
  on-screen text locally and can slow the device while active. The dump is capped at 1,200
  nodes / depth 50 and throttled to one dump per 800 ms, so very large trees can be
  incomplete.
- **No tests run on a device or emulator in this repository.** The debug APK was compiled
  locally; UI and service verification requires a phone.
- **No import/export, scheduling, time limits, or per-app settings.** Those are outside
  V1.

## Seed selector sources

The candidate Shorts IDs were seeded from public projects and discussion, not from the
official YouTube app or a device used for this build:

- [UnShort — open-source YouTube Shorts blocker](https://github.com/lextis/unshort-android)
- [Stack Overflow: How can we consistently detect YouTube Shorts screen in an Android
  Accessibility Service?](https://stackoverflow.com/questions/79400328/how-we-can-consistently-detect-youtube-shorts-screen-in-an-android-accessibility)

Treat them as starting points and confirm the real selectors on your phone.
