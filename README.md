# Silvercast

Turn an Echo Show 8 (running LineageOS) or any Android/Fire tablet into an always-on smart-display media receiver. No ads, no account required, no Google Play Services required.

[![License: GPLv3](https://img.shields.io/badge/License-GPLv3-2d6a4f.svg)](LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B%20%2F%20Fire%20OS%207%2B-74c69d.svg)](docs/USER_GUIDE.md)

- **User Guide:** [docs/USER_GUIDE.md](docs/USER_GUIDE.md)
- **Google Play Store Staging Guide:** [docs/PLAY_STORE.md](docs/PLAY_STORE.md)
- **Privacy Policy:** [docs/PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md)

---

## What Works Out of the Box

- **DLNA / UPnP audio and video:** Cast music and videos from BubbleUPnP, VLC, Plex, Jellyfin, and other DLNA apps with album art, play/pause, seek, and volume controls.
- **YouTube on TV:** Discover Silvercast in the YouTube app's Cast menu or link with a TV code. Plays full-screen via YouTube's TV interface (supports YouTube sign-in and YouTube Premium).
- **Always-on smart-display UI:** Large landscape clock when idle, automatic switch to Now Playing or full-screen video when a cast starts, and clean handoff when a new source takes over.
- **Background cast takeover:** Wakes the screen and jumps to the foreground when a cast starts (with a one-time permission prompt).

### Planned Improvements
- **Phase 2:** AirPlay / AirPlay 2 (audio, cover art, video casting, and screen mirroring via `UxPlay`).
- **Phase 3:** Spotify Connect (`librespot`) and automated GitHub Releases / Obtainium / F-Droid updates.

*(Note: Silvercast cannot join native Google Home multi-room speaker groups or play DRM-locked Google Cast streams such as Netflix, because Google restricts those to hardware-certified Cast devices.)*

---

## Supported Devices

| Device | Works? | Notes |
| --- | --- | --- |
| **Echo Show 8 (1st & 2nd gen) on LineageOS** | **Yes** | Primary target (`1280×800` landscape UI, `arm64-v8a` + `armeabi-v7a`). |
| **Android 9+ tablets & phones** | **Yes** | Works on stock Android, LineageOS, microG, or MindTheGapps. |
| **Android TV / Google TV boxes** | **Yes** | Supports remote D-pad navigation. |
| **Amazon Fire Tablets & Fire TV (Fire OS 7+)** | **Yes** | No jailbreak needed—install via sideload or `adb install`. |
| **Stock Echo Show (unmodified firmware)** | **No** | Amazon locks out APK sideloading on stock Echo Show firmware. |
| **Nest Audio/Hub, HomePod, Sonos, Echo Dot** | **No** | Closed firmware; cannot install Android apps. |

---

## Build from Source

```bash
# Run all unit tests
./gradlew test

# Build debug APK
./gradlew assembleDebug

# Build Play Store App Bundle (.aab)
./gradlew bundleRelease
```
