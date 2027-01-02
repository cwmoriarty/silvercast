# Silvercast Phase 2 (AirPlay / AirPlay 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add full AirPlay / AirPlay 2 audio streaming (with metadata and cover art), video URL casting, and H.264/HEVC screen mirroring to Silvercast via a modular `:protocol-airplay` Android NDK module backed by `UxPlay`, wired into the existing `PlaybackCoordinator` and smart-display UI.

**Architecture:** Introduce `:protocol-airplay` (Android library module with CMake/NDK) behind the existing `ReceiverProtocol` interface. Pure Kotlin/Android layers handle `NsdManager` mDNS advertising (`_airplay._tcp`, `_raop._tcp`), `AirPlayProtocolEngine` state/handoff, hardware `MediaCodec` H.264/HEVC mirroring to a `SurfaceView`, and low-latency `AudioTrack` output. Native C/C++ (`uxplay_jni.cpp`) bridges `UxPlay`'s `raop_callbacks_t` and AirPlay video casting callbacks over JNI with zero dependency on Google Play Services.

**Tech Stack:** Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Android NDK (r27+), CMake 3.22+, `UxPlay` (GPLv3), Android `MediaCodec` / `AudioTrack` / `NsdManager`, Jetpack Compose, Media3, JUnit 5 / Coroutines Test.

**Spec:** [2026-12-09-silvercast-design.md](file:///Users/cwm/Documents/dev/silvercast/docs/superpowers/specs/2026-12-09-silvercast-design.md)

## Global Constraints

- **License:** GPLv3 (compatible with `UxPlay` GPLv3)
- **SDK & ABIs:** `minSdk = 28`, `targetSdk = 35`, `compileSdk = 35`, ABIs `arm64-v8a` and `armeabi-v7a`
- **Unrooted compatibility:** Single-device AirPlay / AirPlay 2 audio, video casting, and mirroring work without root; do not bind privileged UDP ports `<1024` (skip PTP ports `319`/`320`)
- **Zero Play Services dependency:** No `com.google.android.gms` artifacts
- **Clean handoff:** Starting an AirPlay session must stop DLNA or YouTube TV cleanly before taking audio/display; starting DLNA or YouTube TV must disconnect the active AirPlay session cleanly

## Review Focus

1. **AirPlay → DLNA → AirPlay rapid handoff:** Calling `stopPlayback()` on `AirPlayProtocolEngine` must flush `AudioTrack`, release `MediaCodec` decoder state, and disconnect the native client without deadlocking the JNI callback thread (pinned in Task 1 & Task 2).
2. **Surface destroyed while mirroring (screen rotation / app backgrounded):** `AirPlayVideoDecoder` must detach the `Surface` cleanly without crashing `MediaCodec` with `IllegalStateException` and resume cleanly when the `Surface` returns (pinned in Task 2).
3. **Malformed or empty cover art / DAAP metadata packets from iOS/macOS senders:** Metadata parser must ignore truncated TLV frames without throwing or clearing valid existing track titles (pinned in Task 1).
4. **Native library missing / ABI mismatch in unit tests or unsupported ABI:** `AirPlayProtocolEngine` must catch `UnsatisfiedLinkError`, report `ProtocolStatus.ERROR`, and keep DLNA/YouTube TV running normally (pinned in Task 1).
5. **Android 15 `NsdManager` mDNS re-registration on Wi-Fi reconnect:** `AirPlayMdnsAdvertiser` must unregister cleanly and support idempotent `start()`/`stop()` cycles without leaking `RegistrationListener`s (pinned in Task 1).

---

## File Structure

- `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/ProtocolModels.kt` — Add `PlaybackState.Mirroring` and `MediaMetadata.artworkBytes: ByteArray?`
- `protocol-airplay/build.gradle.kts` — Android library module with `externalNativeBuild { cmake { ... } }`
- `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/`
  - `AirPlayNativeBridge.kt` — JNI contract + callback listener interface (`onAudioPcm`, `onVideoNal`, `onVideoUrl`, `onMetadata`, `onCoverArt`, `onVolume`, `onClientConnected`, `onClientDisconnected`)
  - `AirPlayMetadataParser.kt` — DAAP/DMAP TLV parser (`minm`, `asar`, `asal`) for AirPlay audio track metadata
  - `AirPlayAudioSink.kt` — Low-latency `AudioTrack` PCM sink with volume, flush, and safe release
  - `AirPlayVideoDecoder.kt` — Hardware `MediaCodec` H.264/HEVC decoder bound to an Android `Surface`
  - `AirPlayMdnsAdvertiser.kt` — `NsdManager` advertiser for `_airplay._tcp` and `_raop._tcp`
  - `AirPlayProtocolEngine.kt` — `ReceiverProtocol` implementation coordinating native bridge, audio/video sinks, and `PlaybackCoordinator`
- `protocol-airplay/src/main/cpp/`
  - `CMakeLists.txt` — Native build targeting `arm64-v8a` and `armeabi-v7a`
  - `uxplay_jni.cpp` — JNI wrapper wiring `UxPlay` `raop_callbacks_t` and AirPlay video callbacks to `AirPlayNativeBridge`
  - `third_party/uxplay/` — Vendored `UxPlay` core sources (GPLv3) + cross-compiled OpenSSL/libplist headers/libs
- `app/src/main/kotlin/com/cwmoriarty/silvercast/`
  - `ui/DisplayStateMapper.kt` — Add `DisplaySurface.MIRRORING`
  - `ui/VideoPlayerScreen.kt` — Add `MirroringScreen` (`SurfaceView` + aspect ratio + auto-hiding disconnect button + `BackHandler`)
  - `ui/NowPlayingScreen.kt` — Support `metadata.artworkBytes` alongside `artworkUrl` in Coil `AsyncImage`
  - `ui/SettingsSheet.kt` — Enable AirPlay / AirPlay 2 toggle
  - `service/ReceiverForegroundService.kt` — Register `AirPlayProtocolEngine`
  - `MainActivity.kt` — Route `DisplaySurface.MIRRORING` to `MirroringScreen`

---

### Task 1: `:core-playback` Mirroring State + `:protocol-airplay` Kotlin Engine & DAAP Parser

**Files:**
- Modify: `settings.gradle.kts` (include `:protocol-airplay`)
- Modify: `core-playback/src/main/kotlin/com/cwmoriarty/silvercast/core/ProtocolModels.kt`
- Create: `protocol-airplay/build.gradle.kts`, `protocol-airplay/src/main/AndroidManifest.xml`
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayNativeBridge.kt`
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayMetadataParser.kt`
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayProtocolEngine.kt`
- Test: `protocol-airplay/src/test/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayMetadataParserTest.kt`
- Test: `protocol-airplay/src/test/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayProtocolEngineTest.kt`

**Interfaces:**
- Consumes: `ReceiverProtocol`, `PlaybackCoordinator`, `PlaybackState`, `MediaMetadata`, `ProtocolId.AIRPLAY`
- Produces:
  - `PlaybackState.Mirroring(val protocol: ProtocolId, val clientName: String, val width: Int, val height: Int, val volume: Float)`
  - `interface AirPlayNativeBridge { fun startServer(deviceName: String, hwAddress: ByteArray, raopPort: Int, airplayPort: Int, listener: AirPlayEventListener): Boolean; fun stopServer(); fun disconnectClient() }`
  - `object AirPlayMetadataParser { fun parseDmap(bytes: ByteArray, existing: MediaMetadata): MediaMetadata }`
  - `class AirPlayProtocolEngine(...) : ReceiverProtocol`

- [ ] **Step 1: Write failing tests (`AirPlayMetadataParserTest` and `AirPlayProtocolEngineTest`)**

Test:
- Valid DMAP TLV buffer extracts `minm` (title), `asar` (artist), `asal` (album).
- Truncated or malformed DMAP buffer returns `existing` metadata unchanged without throwing.
- Incoming AirPlay audio triggers `coordinator.requestTakeover(ProtocolId.AIRPLAY, PlaybackState.AudioPlaying(...))` and stops prior DLNA/YouTube session.
- Incoming AirPlay mirroring triggers `PlaybackState.Mirroring(...)`; `stopPlayback()` disconnects client and flushes audio/video sinks.
- `UnsatisfiedLinkError` on `start()` transitions `status` to `ProtocolStatus.ERROR` without crashing.

- [ ] **Step 2: Run `:protocol-airplay:testDebugUnitTest` to verify RED**
- [ ] **Step 3: Implement `ProtocolModels.kt` additions, `AirPlayNativeBridge.kt`, `AirPlayMetadataParser.kt`, and `AirPlayProtocolEngine.kt`**
- [ ] **Step 4: Run `:core-playback:test :protocol-airplay:testDebugUnitTest` to verify GREEN**
- [ ] **Step 5: Commit**

---

### Task 2: Low-Latency `AirPlayAudioSink`, Hardware `AirPlayVideoDecoder`, and `AirPlayMdnsAdvertiser`

**Files:**
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayAudioSink.kt`
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayVideoDecoder.kt`
- Create: `protocol-airplay/src/main/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayMdnsAdvertiser.kt`
- Test: `protocol-airplay/src/test/kotlin/com/cwmoriarty/silvercast/airplay/AirPlayVideoSurfaceStateTest.kt`

**Interfaces:**
- Produces:
  - `class AirPlayAudioSink` (`start(sampleRate, channels)`, `writePcm(data, length)`, `setVolume(volume)`, `flush()`, `stop()`)
  - `class AirPlayVideoDecoder` (`attachSurface(surface, width, height)`, `detachSurface()`, `feedNalUnit(data, ptsUs, isCodecConfig)`, `release()`)
  - `class AirPlayMdnsAdvertiser(context: Context)` (`start(deviceName, hwAddressHex, raopPort, airplayPort)`, `stop()`)

- [ ] **Step 1: Write failing unit tests for `AirPlayVideoDecoder` surface attach/detach and SPS/PPS buffering state machine**
- [ ] **Step 2: Verify RED**
- [ ] **Step 3: Implement `AirPlayAudioSink`, `AirPlayVideoDecoder`, and `AirPlayMdnsAdvertiser`**
- [ ] **Step 4: Verify GREEN**
- [ ] **Step 5: Commit**

---

### Task 3: Native `UxPlay` C/JNI Bridge (`CMakeLists.txt` + `uxplay_jni.cpp`)

**Files:**
- Create: `protocol-airplay/src/main/cpp/CMakeLists.txt`
- Create: `protocol-airplay/src/main/cpp/uxplay_jni.cpp`
- Create: `protocol-airplay/src/main/cpp/third_party/uxplay/` (or git submodule + NDK cross-compile script for OpenSSL/libplist)
- Modify: `protocol-airplay/build.gradle.kts` (enable `externalNativeBuild`)
- Modify: `.github/workflows/ci-release.yml` (ensure NDK + CMake are installed for CI builds)

*Prerequisite:* Android NDK (`ndk;27.2.12479018`) and CMake (`cmake;3.31.1`) installed in `$ANDROID_HOME` (or via `brew install --cask android-commandlinetools` locally).

- [ ] **Step 1: Add `UxPlay` C sources and CMake configuration targeting `arm64-v8a` and `armeabi-v7a`**
- [ ] **Step 2: Implement `uxplay_jni.cpp` mapping `raop_callbacks_t` and AirPlay video callbacks to `AirPlayNativeBridge`**
- [ ] **Step 3: Build `:protocol-airplay:assembleDebug` and verify `libuxplay_jni.so` exists for both `arm64-v8a` and `armeabi-v7a`**
- [ ] **Step 4: Commit**

---

### Task 4: Smart-Display Mirroring UI, Cover Art Bytes, and Service Registration

**Files:**
- Modify: `app/build.gradle.kts` (depend on `:protocol-airplay`)
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/DisplayStateMapper.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/VideoPlayerScreen.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/NowPlayingScreen.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/ui/SettingsSheet.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/service/ReceiverForegroundService.kt`
- Modify: `app/src/main/kotlin/com/cwmoriarty/silvercast/MainActivity.kt`
- Modify: `app/src/test/kotlin/com/cwmoriarty/silvercast/ui/DisplayStateMapperTest.kt`

- [ ] **Step 1: Add failing `DisplayStateMapperTest` case for `PlaybackState.Mirroring -> DisplaySurface.MIRRORING`**
- [ ] **Step 2: Verify RED**
- [ ] **Step 3: Implement `MirroringScreen`, Coil `artworkBytes` support, Settings toggle activation, and service wiring**
- [ ] **Step 4: Run `./gradlew test assembleDebug bundleRelease` to verify GREEN**
- [ ] **Step 5: Commit**

---

### Task 5: Docs, Play Store Metadata, and Final Verification

**Files:**
- Modify: `README.md`, `docs/USER_GUIDE.md`, `fastlane/metadata/android/en-US/full_description.txt`, `fastlane/metadata/android/en-US/short_description.txt`, `fastlane/metadata/android/en-US/changelogs/2.txt`
- Modify: `app/build.gradle.kts` (`versionCode = 2`, `versionName = "0.2.0"`)

- [ ] **Step 1: Update user docs and Play Store listing copy for AirPlay / AirPlay 2**
- [ ] **Step 2: Run full `./gradlew test assembleDebug bundleRelease` and verify `.so` packaging in AAB**
- [ ] **Step 3: Commit and push**
