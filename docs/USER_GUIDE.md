# Silvercast User Guide

Silvercast turns your Echo Show 8 (running LineageOS), Android tablet, or Fire tablet into a dedicated countertop display you can cast music, video, and your screen to from your phone or computer.

---

## Where Silvercast Works

**Expected to work:**
- **Echo Show 8 (1st & 2nd gen) running LineageOS** — designed for its 8-inch landscape screen.
- **Android 9 or newer tablets and phones** — stock Android, LineageOS, microG, or MindTheGapps.
- **Android TV / Google TV boxes** — works with touch or a TV remote D-pad.
- **Amazon Fire Tablets and Fire TV (Fire OS 7 or newer)** — no jailbreak required. Enable *Install unknown apps* in Fire OS settings or install with `adb`.

**Will not work:**
- **Unmodified Echo Show devices** — stock Amazon Echo Show software blocks installing Android apps.
- **Smart speakers without Android app support** — Google Nest, Apple HomePod, Sonos, and Echo Dot.

---

## Features That Work Out of the Box

1. **Always-on countertop clock**
   When nothing is playing, Silvercast shows a clean clock, your device's cast name, and which receivers are listening. After a few minutes idle, it dims automatically; tap anywhere to wake.
2. **AirPlay / AirPlay 2 (iPhone, iPad, Mac)**
   Pick your Silvercast device from Control Center or the AirPlay icon to stream music (with album art and track info), cast web videos, or mirror your screen in H.264/H.265.
3. **DLNA / UPnP casting (audio & video)**
   Send music or videos from apps like **BubbleUPnP**, **VLC**, **Plex**, or **Jellyfin**. Audio shows album art and big touch controls; video plays full-screen.
4. **YouTube on TV**
   Open the YouTube app on your phone, tap the Cast icon (or open **Settings → Open YouTube TV** to link with a TV code), and choose your Silvercast device. Sign into your YouTube account inside the TV view for ad-free YouTube Premium playback.
5. **Automatic handoff & screen wake**
   Start casting from another app or protocol and Silvercast automatically stops the previous stream, wakes the screen, and switches views.

*(Coming next: Spotify Connect in Phase 3.)*

---

## Quick Setup

1. **Install Silvercast**
   - From **Google Play** (once published), **GitHub Releases**, or **Obtainium**.
   - Or over USB from a computer:
     ```bash
     adb install silvercast.apk
     ```
2. **Open Silvercast**
   - Tap the **Settings** gear icon in the top-right corner.
   - Set a clear **Device cast name** (for example, `Kitchen Echo Show`) and tap **Save**.
   - Tap **Grant permission** on the **Allow cast takeover** card so incoming casts can wake the screen and jump over other apps.
3. **Start casting**
   - Make sure your phone and Silvercast device are on the **same Wi-Fi network**.
   - Cast via AirPlay, YouTube, or any DLNA app—Silvercast will appear automatically under your chosen name.

---

## Troubleshooting

- **Device doesn't appear on my phone:** Confirm both devices are on the same Wi-Fi network (not a guest network with client isolation). Open Silvercast once to make sure the background receiver notification is active.
- **Cast doesn't wake the screen:** Open **Settings** in Silvercast and grant **Display over other apps**.
- **AirPlay multi-room or DRM video (Apple TV+, Netflix, Google Home groups):** DRM streams and native Google Home groups require hardware-certified DRM credentials. Single-device AirPlay 2 audio, web video, and screen mirroring work without root; AirPlay 2 multi-room clock sync requires privileged UDP ports blocked on unrooted Android.
