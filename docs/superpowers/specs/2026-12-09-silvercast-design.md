# Silvercast Design Document

**Date:** 2026-12-09
**Status:** Approved
**License:** GPLv3
**Repository:** `/Users/cwm/Documents/dev/silvercast`

---

## 1. Intent & Why

Turn an Amazon Echo Show 8 running LineageOS into a dedicated, always-on smart-display media receiver. Today, uncertified LineageOS devices either fall back to clunky screen mirroring or require juggling multiple separate third-party apps. **Silvercast** combines the major open/castable receiver protocols into one clean, free, open-source Android app built specifically for an 8-inch countertop display—and packaged so other LineageOS users can sideload and update it easily without the Google Play Store.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- **One unified Android app (single APK)** that runs a persistent background receiver service and an always-on landscape UI tailored for the Echo Show 8 (`1280×800`, 8" touchscreen).
- **Modular protocol engines** coordinated by a single playback manager so starting a cast from any protocol cleanly takes over audio and display from the previous one:
  1. **DLNA / UPnP MediaRenderer:** Audio and video URL playback, transport controls (play, pause, seek, stop), volume, and track metadata/artwork.
  2. **YouTube on TV (DIAL + YouTube Lounge):** Discovered in the YouTube app's Cast menu and linkable via TV code; plays videos full-screen via YouTube Leanback WebView so account sign-in, YouTube Premium (ad-free), and playback reliability survive YouTube stream changes.
  3. **AirPlay / AirPlay 2:** Audio streaming with metadata and cover art, video URL casting, and screen mirroring via `UxPlay` (native NDK core).
  4. **Spotify Connect (Phase 3, toggleable):** Native Spotify speaker target via `librespot` / `go-librespot` (requires Spotify Premium) feeding the same Now Playing screen.
- **Smart-display UX:** Ambient clock and subtle receiver status when idle; incoming casts wake the screen and jump to foreground over other apps (using a one-time first-run permission prompt on Android 15); automatic return to idle after playback ends.
- **No Play Services dependency:** Works on bare LineageOS, microG, or MindTheGapps.
- **Simple non-Play-Store distribution:** Signed release APKs on GitHub Releases, in-app update checks against GitHub Releases, Obtainium one-click tracking, and a self-hosted F-Droid repo (GitHub Pages) / IzzyOnDroid serving the same GitHub-signed APK.
- **Ecosystem styling:** Dark-first display UI using the `milkweed.app` green accent (`#74c69d` in dark mode, `#2d6a4f` in light mode) and short, plain UI copy.

### Non-Goals
- Bypassing Google CastV2 hardware device attestation, Widevine DRM, or Google Home native multi-room speaker groups (not legitimately possible on uncertified hardware).
- Bypassing Apple FairPlay DRM (e.g., Apple TV+ or Netflix over AirPlay).
- Replacing the Android home screen/launcher (Silvercast is a standard app + foreground service, with an optional keep-screen-on / screensaver mode).
- Voice assistant / wake-word integration.

### Anti-Goals
- Requiring users to install or update multiple separate APKs.
- Dropping network discovery or active playback when the display dims or Android throttles background apps.
- Audio focus collisions or hung playback when switching between protocols (e.g., AirPlay → YouTube → DLNA).
- Phone-sized UI controls that are hard to read or tap from across a counter.

---

## 3. Constraints

- **Target hardware & OS:** Primary target is Amazon Echo Show 8 (1st gen `crown` MT8163 and 2nd gen `cronos` MT8183) running LineageOS, while also running on generic Android 9+ tablets, phones, Android TV / Google TV boxes, and non-jailbroken Amazon Fire Tablets / Fire TV (Fire OS 7+). Set `minSdk = 28` (Android 9 / Fire OS 7), `targetSdk = 35` (Android 15), supporting both `arm64-v8a` and `armeabi-v7a`, with touch + basic D-pad focus navigation.
- **Unrooted by default:** Cannot bind privileged ports below `1024`. In particular, AirPlay 2 multi-room PTP clock sync (UDP ports `319`/`320`) is unavailable on unrooted Android; single-device AirPlay 2 audio/video works normally.
- **Permissions & reliability:** Needs `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` (for mDNS/SSDP discovery), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, and `SYSTEM_ALERT_WINDOW` / `USE_FULL_SCREEN_INTENT` (for Android 15 background-to-foreground cast takeover and waking the display). Must hold a `WifiManager.MulticastLock` while receiver protocols are active, and handle Android 15 boot startup restrictions cleanly (e.g., via guided first-run permission setup and/or `DreamService` / boot notification fallback).
- **Licensing:** Project is licensed under **GPLv3**, allowing direct integration of `UxPlay` (GPLv3) and `librespot` (MIT).
- **Distribution:** Play Store is not targeted. GitHub Releases, Obtainium, the in-app updater, and the self-hosted F-Droid repo / IzzyOnDroid all distribute the same release APK signed with one consistent signing key so upgrades work cleanly in place.

---

## 4. Approaches Considered

1. **Unified Kotlin + Media3 app with modular protocol engines *(Picked)***
   - Single APK using Kotlin, Jetpack Compose, and AndroidX Media3 (ExoPlayer).
   - Pure Kotlin modules for DLNA/UPnP and YouTube TV (DIAL + Lounge).
   - Native NDK module bridged over JNI for AirPlay / AirPlay 2 (and optionally Spotify Connect).
   - **Trade-off:** Best user experience (one APK, one service, one UI, smooth source handoff). Higher build setup cost due to NDK native compilation, mitigated by delivering in vertical phases.
2. **Pure Kotlin/JVM app (no NDK) *(Rejected)***
   - Faster build and smaller APK, but cannot realistically provide full AirPlay 2 (HAP pairing, encrypted audio, mirroring) without reimplementing and maintaining the entire stack from scratch.
3. **Orchestrator hub wrapping existing FOSS apps (`ScreenDock`, `SmartTube`) *(Rejected)***
   - Least protocol code, but breaks the single-APK goal, creates jarring app switches, and prevents unified Now Playing and handoff behavior.

---

## 5. High-Level Architecture & Decided Parts

### Core Structure
- **`ReceiverForegroundService`:** Long-lived foreground service (`mediaPlayback` type) that owns the `MulticastLock`, `WifiLock`, `MediaSession`, and lifecycle of all enabled protocol engines. Starts optionally on boot.
- **`PlaybackCoordinator`:** Central state machine owning the single active playback source (`Idle`, `AudioPlaying`, `VideoPlaying`, `Mirroring`, `Error`). When protocol B begins playback while protocol A is active, the coordinator stops protocol A, acquires audio focus, and switches the UI cleanly.
- **Protocol Engines (independent modules behind a common `ReceiverProtocol` interface):**
  - `protocol-dlna`: SSDP discovery + HTTP SOAP (`AVTransport`, `RenderingControl`, `ConnectionManager`) routing media URLs to Media3.
  - `protocol-youtube`: DIAL SSDP discovery + HTTP DIAL server + YouTube Lounge pairing (Cast sheet discovery + TV-code link) launching and controlling playback inside an embedded YouTube Leanback WebView.
  - `protocol-airplay`: Native `UxPlay` AirPlay / AirPlay 2 engine via JNI/NDK advertising `_airplay._tcp` and `_raop._tcp`, feeding PCM audio to `AudioTrack`/AAudio, metadata/cover art to `PlaybackCoordinator`, and video/mirroring frames or URLs to Media3 / `SurfaceView`.
  - `protocol-spotify`: Native `librespot`/`go-librespot` module (toggleable in Settings) advertising `_spotify-connect._tcp`, feeding audio and metadata to `PlaybackCoordinator`.
- **Smart-Display UI (Jetpack Compose, landscape-first for 1280×800):**
  - **Ambient / Idle screen:** Large readable clock, device cast name, active protocol status pills, quick settings button.
  - **Now Playing screen (audio):** Large album art, track/artist/album, active protocol badge, touch play/pause/next/prev/volume controls.
  - **Full-screen Video / Mirroring screen:** Edge-to-edge player with auto-hiding touch overlay (pause, seek, stop/disconnect).
  - **Settings drawer/screen:** Friendly device name, per-protocol on/off toggles, start-on-boot toggle, keep-screen-on / idle-dim setting, TV-link code display for YouTube, and manual/automatic GitHub Releases update check.

### Phased Delivery
1. **Phase 1 — Foundation + DLNA + YouTube TV:** Project setup, foreground service, first-run permission flow (overlay/wake), `PlaybackCoordinator`, Echo Show 8 Compose UI, DLNA MediaRenderer, and YouTube TV receiver (DIAL + Leanback WebView). Produces a working, installable APK on the Echo Show 8.
2. **Phase 2 — AirPlay / AirPlay 2:** Integrate `UxPlay` over JNI/NDK with audio, metadata, video casting, and screen mirroring.
3. **Phase 3 — Spotify Connect + Distribution:** Integrate Spotify Connect (`librespot`/`go-librespot`), GitHub Actions signed release workflow, in-app update checker, Obtainium link, and self-hosted F-Droid repo / IzzyOnDroid packaging.

---

## 6. What's Left to the Builder

- Exact library choices inside the decided architecture:
  - DLNA: `jUPnP` vs. lightweight custom SSDP + HTTP/SOAP server.
  - Spotify Connect native core: Rust `librespot` vs. `go-librespot`.
  - Android 15 boot-to-ready implementation details (e.g., `DreamService` screensaver support + boot notification fallback alongside `SYSTEM_ALERT_WINDOW`).
- Android application ID (e.g., `com.cwmoriarty.silvercast`), Gradle multi-module layout, and unit/instrumentation test setup.
- Visual polish details (typography scale, spacing, idle burn-in pixel shift, animations) within the `milkweed.app` green dark-first theme.
