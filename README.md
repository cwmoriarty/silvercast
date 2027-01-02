# Silvercast

Turn an Echo Show 8 (running LineageOS) or any Android/Fire tablet into an always-on smart-display media receiver. No ads, no account required, no Google Play Services required.

[![License: GPLv3](https://img.shields.io/badge/License-GPLv3-2d6a4f.svg)](LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B%20%2F%20Fire%20OS%207%2B-74c69d.svg)](docs/USER_GUIDE.md)

- **User Guide:** [docs/USER_GUIDE.md](docs/USER_GUIDE.md)
- **Google Play Store Staging Guide:** [docs/PLAY_STORE.md](docs/PLAY_STORE.md)
- **Privacy Policy:** [docs/PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md)

---

## What Works Out of the Box

- **AirPlay / AirPlay 2 (powered by `UxPlay`):** Stream audio with album art and track info, cast web/HLS video, and mirror screens (H.264 & H.265) from iPhone, iPad, and Mac. *(Single-device playback works on unrooted Android; AirPlay 2 multi-room sync requires privileged PTP ports blocked on unrooted Android.)*
- **DLNA / UPnP audio and video:** Cast music and videos from BubbleUPnP, VLC, Plex, Jellyfin, and other DLNA apps with album art, play/pause, seek, and volume controls.
- **YouTube on TV:** Discover Silvercast in the YouTube app's Cast menu or link with a TV code. Plays full-screen via YouTube's TV interface (supports YouTube sign-in and YouTube Premium).
- **Always-on smart-display UI:** Large landscape clock with auto-dimming when idle, automatic switch to Now Playing, full-screen video, or mirroring when a cast starts, and clean handoff when a new source takes over.
- **Background cast takeover:** Wakes the screen and jumps to the foreground when a cast starts (with a one-time permission prompt).

### Planned Improvements
- **Phase 3:** Spotify Connect (`librespot`) and automated GitHub Releases / Obtainium / F-Droid updates.

*(Note: Silvercast cannot join native Google Home multi-room speaker groups or play DRM-locked Google Cast / FairPlay streams such as Netflix or Apple TV+, because those require hardware-certified DRM credentials.)*

---

## Supported Devices

| Device | Works? | Notes |
| --- | --- | --- |
| **Echo Show 8 (1st & 2nd gen) on LineageOS** | **Yes** | Primary target (`1280×800` landscape UI, `arm64-v8a` + `armeabi-v7a`). |
| **Android 9+ tablets & phones** | **Yes** | Works on stock Android, LineageOS, microG, or MindTheGapps. |
| **Android TV / Google TV boxes** | **Yes** | Supports remote D-pad and Back navigation. |
| **Amazon Fire Tablets & Fire TV (Fire OS 7+)** | **Yes** | No jailbreak needed—install via sideload or `adb install`. |
| **Stock Echo Show (unmodified firmware)** | **No** | Amazon locks out APK sideloading on stock Echo Show firmware. |
| **Nest Audio/Hub, HomePod, Sonos, Echo Dot** | **No** | Closed firmware; cannot install Android apps. |

---

## Build from Source

```bash
# Clone with native AirPlay 2 submodules (UxPlay, libplist, openssl-cmake)
git clone --recurse-submodules https://github.com/cwmoriarty/silvercast.git
cd silvercast

# Run all unit tests
./gradlew test

# Build debug APK
./gradlew assembleDebug

# Build Play Store App Bundle (.aab)
./gradlew bundleRelease
```
