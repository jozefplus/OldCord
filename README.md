# OldCord

An unofficial, independent, **Discord-compatible** native client for **Android 4.4+ (`armeabi-v7a`, 256 MB+ RAM)** with a period-accurate Holo Dark UI, modern TLS 1.3 networking, and **DAVE E2EE** voice calls.

> **Disclaimer:** OldCord is an independent open-source project and is **not** affiliated with, endorsed by, or connected to Discord Inc. Connecting to Discord with a user account via any third-party client is against Discord's Terms of Service; use at your own risk (Bot tokens or secondary accounts are recommended).

## Features
- **Universal Android 4.4+ (`minSdkVersion 19`, `armeabi-v7a`):** Runs on legacy 32-bit ARMv7 devices (256 MB+ RAM) as well as modern ARM64 Android phones with 32-bit ABI support.
- **Modern TLS 1.3:** Bundles Conscrypt (BoringSSL) + Mozilla CA certificates so HTTPS and WebSockets work on KitKat without expired-cert or cipher errors.
- **Holo Dark UI + Animated Sidebar:** Two-pane slide-out guild/channel drawer, message history, image previews, embeds, and image uploads.
- **Voice Calls with DAVE E2EE:** Cross-compiled `libdave` + `mlspp` + OpenSSL 3 + `libopus` + `libsodium` (`AudioRecord` auto-fallback 48k/16k/8k Hz), full Call UI, outgoing ringback tone, and incoming call popup with the device's default ringtone.
- **Full Profiles & Settings:** Banner, overlapping left avatar, pronouns, bio, badges/achievements, connected accounts, Add Friend / Block / Message actions, and Edit Profile & Presence Status.

## Building
Requires Android SDK platform `android-19`, Android NDK `r24` (or earlier supporting API 19), `aapt`, `d8`, `zipalign`, `apksigner`, `cmake`, `ninja`, and `javac` (JDK 8+).

```bash
chmod +x build.sh scripts/build-deps.sh
./build.sh
```

`build.sh` automatically runs `scripts/build-deps.sh` on the first build to download and cross-compile Conscrypt, Opus, libsodium, OpenSSL 3, nlohmann_json, mlspp, and libdave, then outputs `build/OldCord.apk`.

## Installing
- **Android 4.4–13:** `adb install -r build/OldCord.apk` (or `./build.sh install` with `DEV=ip:port`)
- **Android 14+:** `adb install --bypass-low-target-sdk-block -r build/OldCord.apk`

## License
OldCord's source code is licensed under the [MIT License](LICENSE). Third-party libraries fetched by `scripts/build-deps.sh` (Conscrypt, OpenSSL, mlspp, libdave, Opus, libsodium, nlohmann/json) remain under their respective open-source licenses.
