# Silvercast Phase 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build Phase 1 of Silvercast — a working, installable Android APK for Echo Show 8 (LineageOS) and Android 9+ / Fire OS 7+ devices featuring a unified foreground receiver service, `PlaybackCoordinator`, Echo Show 8 Compose UI, DLNA/UPnP MediaRenderer, and YouTube on TV (DIAL + Leanback WebView).

**Architecture:** Multi-module Kotlin + Jetpack Compose + Media3 Android app (`:app`, `:core-playback`, `:protocol-dlna`, `:protocol-youtube`). A single `ReceiverForegroundService` owns multicast/wake locks, audio focus, and protocol lifecycles, while `PlaybackCoordinator` enforces one active source at a time with automatic handoff and Android 15 foreground takeover. Phase 2 (AirPlay 2 via `UxPlay` NDK) and Phase 3 (Spotify Connect + release distribution) will plug directly into the same `ReceiverProtocol` interface in separate plans.

**Tech Stack:** Kotlin 2.0+, Android Gradle Plugin 8.7+, Jetpack Compose (Material 3), AndroidX Media3 (ExoPlayer + MediaSession), DataStore Preferences, Ktor CIO (embedded HTTP server), Coil (artwork), JUnit 5 / Kotlin Coroutines Test / MockK.

**Spec:** [2026-12-09-silvercast-design.md](file:///Users/cwm/Documents/dev/silvercast/docs/superpowers/specs/2026-12-09-silvercast-design.md)

## Global Constraints

- **Repository path:** `/Users/cwm/Documents/dev/silvercast`
- **Application ID:** `com.cwmoriarty.silvercast`
- **License:** GPLv3 (`LICENSE` in repo root)
- **SDK & ABIs:** `minSdk = 28` (Android 9 / Fire OS 7), `targetSdk = 35` (Android 15), `compileSdk = 35`, ABIs `arm64-v8a` and `armeabi-v7a`
- **Zero Play Services dependency:** No `com.google.android.gms` or Play Services SDK dependencies anywhere in Gradle
- **Theme:** Dark-first smart-display UI with `milkweed.app` green accents — dark accent `#74c69d`, hover `#8fd4b2`, soft tint `rgba(116, 198, 157, 0.14)`, on-accent `#0c1f17`; light accent `#2d6a4f`, hover `#23533d`, soft tint `rgba(45, 106, 79, 0.11)`, on-accent `#ffffff`
- **Copy:** Short, plain UI labels; no buzzwords or filler
- **Permissions:** Unrooted Android compatible; no binding to privileged ports `<1024`; explicit `WifiManager.MulticastLock` held while discovery protocols run

## Review Focus

1. **Rapid source takeover (DLNA → YouTube → DLNA back-to-back):** `PlaybackCoordinator` must serialize transitions, stop the previous engine before activating the next, and never leave two protocols playing simultaneously (pinned in Task 1).
2. **Android 15 background takeover without `SYSTEM_ALERT_WINDOW`:** When an incoming cast arrives while backgrounded and overlay permission is missing, `ForegroundTakeoverController` must fall back to a high-priority notification without throwing `SecurityException` (pinned in Task 2).
3. **Double-escaped or malformed DIDL-Lite metadata from real DLNA senders (BubbleUPnP, VLC, Plex):** `DidlMetadataParser` must decode nested XML entities cleanly and fall back to the URL filename rather than throwing (pinned in Task 3).
4. **Empty or malformed DIAL POST body on `/apps/YouTube`:** `DialHttpServer` must return HTTP `400` or launch cleanly with default params without crashing the server or sticking YouTube in `RUNNING` state (pinned in Task 4).
5. **Wi-Fi drop / reconnect while foreground service is active:** Protocol engines must support idempotent `stop()` and `start()` cycles without socket bind leaks or crashes (pinned in Task 2 & Task 3).

---

## File Structure

- `LICENSE`, `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml` — Root GPLv3 license and multi-module Gradle setup
- `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/`
  - `ProtocolModels.kt` — `ProtocolId`, `MediaMetadata`, `PlaybackState`, `PlaybackCommand`, `ProtocolStatus`
  - `ReceiverProtocol.kt` — Common interface all protocol engines implement (including future AirPlay 2 & Spotify Connect)
  - `PlaybackCoordinator.kt` — Single-active-source state machine (`StateFlow<PlaybackState>`), handoff serialization, volume/command routing
- `app/src/main/kotlin/com/cwmoriarty/silvercast/`
  - `settings/SettingsRepository.kt` — DataStore preferences for device name, protocol toggles, boot start, keep-screen-on, idle dim
  - `service/ReceiverForegroundService.kt` — Foreground `mediaPlayback` service owning `MulticastLock`, `WifiLock`, `WakeLock`, `MediaSession`, audio focus, and protocol registry
  - `service/ForegroundTakeoverController.kt` — Wakes screen & launches `MainActivity` on incoming cast (or notification fallback)
  - `service/BootCompletedReceiver.kt` — Safe Android 15 boot startup / boot-ready notification
  - `ui/theme/SilvercastTheme.kt` — `milkweed.app` green dark-first Material 3 theme
  - `ui/AmbientClockScreen.kt` — Idle clock + device cast name + protocol status pills
  - `ui/NowPlayingScreen.kt` — Audio playback UI with large artwork + touch/D-pad controls
  - `ui/VideoPlayerScreen.kt` — Full-screen Media3 `PlayerView` & YouTube Leanback `WebView` host with auto-hiding controls
  - `ui/SettingsSheet.kt` — Settings panel + first-run permission setup card
  - `MainActivity.kt` — Landscape smart-display host wiring `PlaybackCoordinator` and `ReceiverForegroundService`
- `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/`
  - `DidlMetadataParser.kt` — DIDL-Lite XML parser with double-escape handling and URL fallback
  - `SsdpResponder.kt` — UDP `239.255.255.250:1900` SSDP responder & NOTIFY broadcaster
  - `DlnaSoapHandler.kt` — `AVTransport`, `RenderingControl`, `ConnectionManager` SOAP XML parser/builder
  - `DlnaHttpServer.kt` — Ktor CIO server serving device/service XML and SOAP endpoints
  - `DlnaProtocolEngine.kt` — `ReceiverProtocol` implementation coordinating SSDP, HTTP/SOAP, and Media3
- `protocol-youtube/src/main/kotlin/com/cwmoriarty/silvercast/youtube/`
  - `DialSsdpResponder.kt` — SSDP responder for `urn:dial-multiscreen-org:service:dial:1`
  - `DialHttpServer.kt` — HTTP DIAL server (`/ssdp/device-desc.xml`, `/apps/YouTube` GET/POST/DELETE)
  - `YouTubeProtocolEngine.kt` — `ReceiverProtocol` implementation translating DIAL launches into Leanback WebView sessions

---

### Task 1: Project Scaffold, Gradle Build, and `core-playback` Coordinator

**Files:**
- Create: `LICENSE`, `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle.properties`, `gradlew`
- Create: `core-playback/build.gradle.kts`
- Create: `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/ProtocolModels.kt`
- Create: `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/ReceiverProtocol.kt`
- Create: `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/PlaybackCoordinator.kt`
- Test: `core-playback/src/test/kotlin/com/cwmoriarty/silvercast/core/PlaybackCoordinatorTest.kt`

**Interfaces:**
- Produces:
  - `enum class ProtocolId { DLNA, YOUTUBE, AIRPLAY, SPOTIFY }`
  - `data class MediaMetadata(val title: String, val artist: String? = null, val album: String? = null, val artworkUrl: String? = null, val durationMs: Long = 0L)`
  - `sealed interface PlaybackState` (`Idle`, `AudioPlaying(protocol, metadata, isPlaying, positionMs, volume)`, `VideoPlaying(protocol, metadata, mediaUrl, isPlaying, positionMs, volume)`, `WebSessionPlaying(protocol, url, title, volume)`, `Error(protocol, message)`)
  - `sealed interface PlaybackCommand` (`Play`, `Pause`, `Stop`, `Next`, `Previous`, `SeekTo(positionMs: Long)`, `SetVolume(volume: Float)`)
  - `interface ReceiverProtocol { val id: ProtocolId; val status: StateFlow<ProtocolStatus>; suspend fun start(deviceName: String); suspend fun stop(); suspend fun stopPlayback(); suspend fun handleCommand(command: PlaybackCommand) }`
  - `class PlaybackCoordinator(scope: CoroutineScope)` with `val state: StateFlow<PlaybackState>`, `fun register(protocol: ReceiverProtocol)`, `suspend fun requestTakeover(protocolId: ProtocolId, newState: PlaybackState)`, `suspend fun updateState(protocolId: ProtocolId, transform: (PlaybackState) -> PlaybackState)`, `suspend fun clearIfActive(protocolId: ProtocolId)`, `suspend fun dispatchCommand(command: PlaybackCommand)`

- [ ] **Step 1: Initialize git repo and Gradle multi-module skeleton**

Create `/Users/cwm/Documents/dev/silvercast`, initialize git, add GPLv3 `LICENSE`, Gradle wrapper (Gradle 8.11), `settings.gradle.kts` including `:app`, `:core-playback`, `:protocol-dlna`, `:protocol-youtube`, and `gradle/libs.versions.toml` pinning Kotlin 2.0.21, AGP 8.7.3, Compose BOM, Media3 1.5.1, Ktor 3.0.3, DataStore 1.1.1, Coil 2.7.0, JUnit 5, Coroutines Test, MockK. Verify no Play Services artifacts exist.

- [ ] **Step 2: Write failing `PlaybackCoordinatorTest`**

```kotlin
class PlaybackCoordinatorTest {
    @Test fun `requestTakeover stops previously active protocol before switching state`() = runTest {
        // Register fake DLNA and YOUTUBE protocols; activate DLNA; requestTakeover(YOUTUBE, WebSessionPlaying(...))
        // Assert dlna.stopPlaybackCount == 1, coordinator.state.value is WebSessionPlaying with protocol == YOUTUBE
    }

    @Test fun `rapid back-to-back takeovers serialize cleanly with only last protocol active`() = runTest {
        // Launch concurrent DLNA -> YOUTUBE -> DLNA takeovers; advanceUntilIdle()
        // Assert final state is DLNA and YOUTUBE received stopPlayback()
    }

    @Test fun `updateState ignores updates from non-active protocol`() = runTest {
        // Active is YOUTUBE; DLNA calls updateState -> state remains YOUTUBE
    }

    @Test fun `dispatchCommand routes to active protocol and clamps SetVolume to 0f..1f`() = runTest {
        // SetVolume(1.5f) delivers SetVolume(1.0f) to active protocol
    }

    @Test fun `clearIfActive resets to Idle only when called by active protocol`() = runTest {
        // Non-active clearIfActive is no-op; active clearIfActive sets PlaybackState.Idle
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `./gradlew :core-playback:test`
Expected: FAIL (missing `PlaybackCoordinator` / `ProtocolModels` / `ReceiverProtocol`)

- [ ] **Step 4: Implement `ProtocolModels.kt`, `ReceiverProtocol.kt`, and `PlaybackCoordinator.kt`**

Use a `Mutex` inside `PlaybackCoordinator` to serialize `requestTakeover`, `updateState`, and `clearIfActive`. Clamp volume to `0f..1f` inside `dispatchCommand`.

- [ ] **Step 5: Run tests to verify they pass**

Run: `./gradlew :core-playback:test`
Expected: PASS (all 5 tests green)

- [ ] **Step 6: Commit**

```bash
git add LICENSE settings.gradle.kts build.gradle.kts gradle.properties gradle/ gradlew gradlew.bat core-playback/
git commit -m "feat: scaffold Silvercast multi-module project and core PlaybackCoordinator"
```

---

### Task 2: Settings, `ReceiverForegroundService`, and Android 15 Takeover/Boot Handling

**Files:**
- Create: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/settings/SettingsRepository.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/service/ForegroundTakeoverController.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/service/BootCompletedReceiver.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/service/ReceiverForegroundService.kt`
- Test: `app/src/test/kotlin/com/cwmoriarty/silvercast/service/ForegroundTakeoverControllerTest.kt`
- Test: `app/src/test/kotlin/com/cwmoriarty/silvercast/settings/SettingsRepositoryTest.kt`

**Interfaces:**
- Consumes: `ProtocolId`, `PlaybackState`, `ReceiverProtocol`, `PlaybackCoordinator` from `:core-playback`
- Produces:
  - `data class SilvercastSettings(val deviceName: String = "Silvercast", val dlnaEnabled: Boolean = true, val youtubeEnabled: Boolean = true, val airplayEnabled: Boolean = false, val spotifyEnabled: Boolean = false, val startOnBoot: Boolean = true, val keepScreenOn: Boolean = true, val idleDimSeconds: Int = 300)`
  - `class SettingsRepository(dataStore: DataStore<Preferences>)` with `val settings: Flow<SilvercastSettings>` and `suspend fun update(block: (SilvercastSettings) -> SilvercastSettings)`
  - `class ForegroundTakeoverController(canDrawOverlays: () -> Boolean, launchActivity: () -> Unit, postTakeoverNotification: (String) -> Unit)` with `fun onIncomingCast(title: String)`
  - `class ReceiverForegroundService : Service()` exposing `companion object { fun start(context: Context); fun stop(context: Context) }` and binding/holder for `PlaybackCoordinator` and `SettingsRepository`

- [ ] **Step 1: Write failing tests for `ForegroundTakeoverController` and `SettingsRepository`**

```kotlin
class ForegroundTakeoverControllerTest {
    @Test fun `launches activity directly when overlay permission is granted`() {
        // canDrawOverlays = { true } -> launchActivity called once, notification not posted
    }

    @Test fun `falls back to notification without throwing when overlay permission is missing`() {
        // canDrawOverlays = { false } -> launchActivity not called, postTakeoverNotification called with title
    }

    @Test fun `falls back to notification if activity launch throws SecurityException`() {
        // canDrawOverlays = { true }, launchActivity throws SecurityException -> notification posted, no crash
    }
}
```
And `SettingsRepositoryTest` verifying default `SilvercastSettings` values and round-trip persistence via a temporary `DataStore<Preferences>` file.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest`
Expected: FAIL (missing classes)

- [ ] **Step 3: Implement `AndroidManifest.xml`, `SettingsRepository.kt`, `ForegroundTakeoverController.kt`, `BootCompletedReceiver.kt`, and `ReceiverForegroundService.kt`**

- Declare permissions in `AndroidManifest.xml`: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `POST_NOTIFICATIONS`, `SYSTEM_ALERT_WINDOW`, `USE_FULL_SCREEN_INTENT`.
- `ReceiverForegroundService` acquires `WifiManager.MulticastLock` (`setReferenceCounted(false)`), `WifiLock`, handles `ConnectivityManager.NetworkCallback` Wi-Fi reconnect by restarting enabled `ReceiverProtocol` engines idempotently, and triggers `ForegroundTakeoverController.onIncomingCast` whenever `PlaybackCoordinator.state` transitions out of `Idle`.
- `BootCompletedReceiver` checks `startOnBoot`; on API 35+ where direct `mediaPlayback` FGS start from `BOOT_COMPLETED` is restricted, posts a tap-to-start notification if `startForegroundService` throws `ForegroundServiceStartNotAllowedException`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add app/
git commit -m "feat: add SettingsRepository, ReceiverForegroundService, and Android 15 takeover handling"
```

---

### Task 3: `protocol-dlna` — DLNA / UPnP MediaRenderer

**Files:**
- Create: `protocol-dlna/build.gradle.kts`
- Create: `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/DidlMetadataParser.kt`
- Create: `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/SsdpResponder.kt`
- Create: `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/DlnaSoapHandler.kt`
- Create: `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/DlnaHttpServer.kt`
- Create: `protocol-dlna/src/main/kotlin/com/cwmoriarty/silvercast/dlna/DlnaProtocolEngine.kt`
- Test: `protocol-dlna/src/test/kotlin/com/cwmoriarty/silvercast/dlna/DidlMetadataParserTest.kt`
- Test: `protocol-dlna/src/test/kotlin/com/cwmoriarty/silvercast/dlna/DlnaSoapHandlerTest.kt`
- Test: `protocol-dlna/src/test/kotlin/com/cwmoriarty/silvercast/dlna/SsdpResponderTest.kt`

**Interfaces:**
- Consumes: `ReceiverProtocol`, `PlaybackCoordinator`, `MediaMetadata`, `PlaybackState`, `PlaybackCommand`, `ProtocolId.DLNA` from `:core-playback`
- Produces:
  - `object DidlMetadataParser { fun parse(didlXml: String?, fallbackUrl: String): MediaMetadata }`
  - `class DlnaSoapHandler(callbacks: DlnaCallbacks)` with `suspend fun handle(servicePath: String, soapAction: String, body: String): SoapResponse`
  - `class DlnaProtocolEngine(coordinator: PlaybackCoordinator, hostAddressProvider: () -> String, port: Int = 49152) : ReceiverProtocol`

- [ ] **Step 1: Write failing unit tests for DIDL parser, SOAP handler, and SSDP matcher**

```kotlin
class DidlMetadataParserTest {
    @Test fun `parses standard DIDL-Lite title artist album and artwork`() { ... }
    @Test fun `decodes double-escaped HTML entities from BubbleUPnP and Plex`() { ... }
    @Test fun `falls back to URL filename when DIDL XML is malformed or blank`() { ... }
}

class DlnaSoapHandlerTest {
    @Test fun `SetAVTransportURI and Play invoke callbacks and return valid SOAP 200 XML`() { ... }
    @Test fun `SetVolume clamps 0..100 to 0f..1f and GetVolume returns integer percentage`() { ... }
    @Test fun `Seek parses HH-MM-SS target into milliseconds`() { ... }
    @Test fun `unknown SOAP action returns UPnP 401 Invalid Action fault`() { ... }
}

class SsdpResponderTest {
    @Test fun `matches M-SEARCH for ssdp-all, MediaRenderer-1, and AVTransport-1`() { ... }
    @Test fun `idempotent start and stop closes multicast socket cleanly`() { ... }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :protocol-dlna:test`
Expected: FAIL (missing classes)

- [ ] **Step 3: Implement `DidlMetadataParser.kt`, `SsdpResponder.kt`, `DlnaSoapHandler.kt`, `DlnaHttpServer.kt`, and `DlnaProtocolEngine.kt`**

- Advertise `urn:schemas-upnp-org:device:MediaRenderer:1`, `AVTransport:1`, `RenderingControl:1`, `ConnectionManager:1` over UDP `239.255.255.250:1900` pointing `LOCATION` to `http://<local-ip>:<port>/description.xml`.
- Serve device XML + SCPD XMLs and SOAP control endpoints via Ktor CIO.
- Infer audio vs. video from DIDL `upnp:class` (`object.item.audioItem*` vs `object.item.videoItem*`) or MIME type/extension, calling `coordinator.requestTakeover(ProtocolId.DLNA, ...)` with `AudioPlaying` or `VideoPlaying`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :protocol-dlna:test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add protocol-dlna/
git commit -m "feat: implement DLNA/UPnP MediaRenderer protocol module"
```

---

### Task 4: `protocol-youtube` — YouTube on TV (DIAL Discovery + HTTP Server + Leanback Session)

**Files:**
- Create: `protocol-youtube/build.gradle.kts`
- Create: `protocol-youtube/src/main/kotlin/com/cwmoriarty/silvercast/youtube/DialSsdpResponder.kt`
- Create: `protocol-youtube/src/main/kotlin/com/cwmoriarty/silvercast/youtube/DialHttpServer.kt`
- Create: `protocol-youtube/src/main/kotlin/com/cwmoriarty/silvercast/youtube/YouTubeProtocolEngine.kt`
- Test: `protocol-youtube/src/test/kotlin/com/cwmoriarty/silvercast/youtube/DialHttpServerTest.kt`
- Test: `protocol-youtube/src/test/kotlin/com/cwmoriarty/silvercast/youtube/YouTubeProtocolEngineTest.kt`

**Interfaces:**
- Consumes: `ReceiverProtocol`, `PlaybackCoordinator`, `PlaybackState.WebSessionPlaying`, `ProtocolId.YOUTUBE` from `:core-playback`
- Produces:
  - `data class YouTubeLaunchParams(val videoId: String? = null, val pairingCode: String? = null, val rawQuery: String = "")`
  - `object YouTubeLeanbackUrlBuilder { fun buildUrl(params: YouTubeLaunchParams): String }`
  - `class YouTubeProtocolEngine(coordinator: PlaybackCoordinator, hostAddressProvider: () -> String, port: Int = 56789) : ReceiverProtocol`

- [ ] **Step 1: Write failing tests for DIAL HTTP server and YouTube Leanback URL builder**

```kotlin
class DialHttpServerTest {
    @Test fun `GET device-desc returns DIAL XML with Application-URL header`() { ... }
    @Test fun `GET apps-YouTube returns stopped state before launch and running state after POST`() { ... }
    @Test fun `POST apps-YouTube with pairingCode and videoId returns 201 and triggers launch callback`() { ... }
    @Test fun `POST apps-YouTube with empty or malformed body returns 400 and keeps state stopped`() { ... }
    @Test fun `DELETE apps-YouTube-run stops session and returns 200`() { ... }
}

class YouTubeProtocolEngineTest {
    @Test fun `launch requests PlaybackCoordinator takeover with WebSessionPlaying Leanback URL`() { ... }
    @Test fun `stopPlayback resets DIAL app state to stopped`() { ... }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :protocol-youtube:test`
Expected: FAIL (missing classes)

- [ ] **Step 3: Implement `DialSsdpResponder.kt`, `DialHttpServer.kt`, and `YouTubeProtocolEngine.kt`**

- Respond to SSDP `M-SEARCH` for `urn:dial-multiscreen-org:service:dial:1` with `LOCATION: http://<local-ip>:<port>/ssdp/device-desc.xml`.
- Include `Application-URL: http://<local-ip>:<port>/apps/` header on `/ssdp/device-desc.xml`.
- `YouTubeLeanbackUrlBuilder` builds `https://www.youtube.com/tv` with `v=<videoId>` and/or `pairingCode=<pairingCode>` query parameters safely URL-encoded.
- Validate POST body (reject malformed/oversized bodies > 8 KB with HTTP 400 without mutating state).

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :protocol-youtube:test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add protocol-youtube/
git commit -m "feat: implement DIAL and YouTube TV Leanback protocol module"
```

---

### Task 5: Echo Show 8 Smart-Display Compose UI, Media3 Player, and End-to-End Wiring

**Files:**
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/player/Media3PlayerController.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/theme/SilvercastTheme.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/AmbientClockScreen.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/NowPlayingScreen.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/VideoPlayerScreen.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/SettingsSheet.kt`
- Create: `app/src/main/kotlin/com/cwmoriarty/silvercast/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/service/ReceiverForegroundService.kt` (wire `DlnaProtocolEngine`, `YouTubeProtocolEngine`, and `Media3PlayerController`)
- Test: `app/src/test/kotlin/com/cwmoriarty/silvercast/ui/DisplayStateMapperTest.kt`

**Interfaces:**
- Consumes: `PlaybackCoordinator`, `PlaybackState`, `SettingsRepository`, `DlnaProtocolEngine`, `YouTubeProtocolEngine`
- Produces: Complete installable `app-debug.apk` wired end-to-end

- [ ] **Step 1: Write failing unit test for UI display state mapping**

```kotlin
class DisplayStateMapperTest {
    @Test fun `maps Idle to AmbientClock, AudioPlaying to NowPlaying, VideoPlaying to Media3Video, WebSessionPlaying to YouTubeWebView`() { ... }
    @Test fun `formats active protocol status pills showing DLNA and YouTube TV when enabled`() { ... }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest`
Expected: FAIL (missing `DisplayStateMapper`)

- [ ] **Step 3: Implement `Media3PlayerController.kt`, `SilvercastTheme.kt`, all 4 Compose screens, and `MainActivity.kt`**

- `SilvercastTheme`: dark-first palette with `#74c69d` primary accent, `#0c1f17` on-primary, `#0d1110` surface background; light mode uses `#2d6a4f`.
- `AmbientClockScreen`: large landscape clock readable across a room, friendly device name, active protocol status pills, subtle periodic pixel-shift offset, Settings button (touch + D-pad focusable).
- `NowPlayingScreen`: split landscape layout (square artwork left, large title/artist/protocol badge + big touch/D-pad play/pause/prev/next/volume controls right).
- `VideoPlayerScreen`: hosts Media3 `PlayerView` for `VideoPlaying` and hardware-accelerated `WebView` (TV user-agent, persistent cookies for YouTube Premium sign-in, `mediaPlaybackRequiresUserGesture = false`) for `WebSessionPlaying`, with auto-hiding touch overlay (`Stop` button returns to `Idle`).
- `SettingsSheet`: device name input, DLNA / YouTube TV toggles (plus Phase 2/3 AirPlay 2 & Spotify Connect placeholders marked "Coming soon"), start-on-boot toggle, keep-screen-on toggle, and a one-tap first-run button to grant "Display over other apps" (`ACTION_MANAGE_OVERLAY_PERMISSION`).
- `MainActivity`: landscape orientation (`sensorLandscape`), immersive full-screen flags, `FLAG_KEEP_SCREEN_ON` driven by settings, `setShowWhenLocked(true)` + `setTurnScreenOn(true)`, starts `ReceiverForegroundService`.

- [ ] **Step 4: Run full test suite and build debug APK**

Run: `./gradlew test assembleDebug`
Expected: PASS on all unit tests across `:core-playback`, `:protocol-dlna`, `:protocol-youtube`, `:app`, and `app/build/outputs/apk/debug/app-debug.apk` created.

- [ ] **Step 5: Commit**

```bash
git add app/
git commit -m "feat: add Echo Show 8 Compose UI, Media3 player, and end-to-end Phase 1 wiring"
```
