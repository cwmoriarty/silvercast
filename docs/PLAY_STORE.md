# Google Play Store Staging Checklist

Silvercast is pre-configured to build a signed Android App Bundle (`.aab`) with R8 minification and Play Store listing metadata in `fastlane/metadata/android/en-US/`.

## 1. Create a Release Signing Key (One Time)

```bash
keytool -genkeypair -v \
  -keystore silvercast-upload.jks \
  -alias silvercast \
  -keyalg RSA -keysize 2048 -validity 10000
```

Create `keystore.properties` in the repo root (git-ignored):

```properties
storeFile=/absolute/path/to/silvercast-upload.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=silvercast
keyPassword=YOUR_KEY_PASSWORD
```

## 2. Build the Play Store Bundle (`.aab`)

```bash
./gradlew test bundleRelease
```

Output bundle: `app/build/outputs/bundle/release/app-release.aab`

## 3. Play Console Declarations

When creating the app listing for `com.cwmoriarty.silvercast`:

- **App listing metadata:** Ready in `fastlane/metadata/android/en-US/` (`title.txt`, `short_description.txt`, `full_description.txt`, `changelogs/1.txt`).
- **Privacy policy URL:** `https://github.com/cwmoriarty/silvercast/blob/main/docs/PRIVACY_POLICY.md`
- **Foreground service declaration (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`):** Declare media playback receiver (audio/video casting on local Wi-Fi).
- **Special access (`SYSTEM_ALERT_WINDOW` / `USE_FULL_SCREEN_INTENT`):** Optional user-granted permission used only to bring incoming casts to the foreground on dedicated smart displays; the app works without it via standard notifications.
- **Data safety:** No data collected, no data shared.
- **Target API:** `targetSdk = 35` (Android 15), `minSdk = 28` (Android 9).
- **Devices:** Enable Phones, Tablets, and Android TV in the Play Console device catalog.
