# kimoTv — Native Android App (Kotlin) + Combined SDK

A native Android (Kotlin, Views/XML) streaming-discovery app with playback
powered by the **Combined SDK**: signed capability links minted by the Rust
core, combined ZXC+Takila+third-party extraction on the Worker, codenamed
sources, multi-audio/subtitle HLS, and a bundled Media3 player.

## Highlights

- **Onboarding** — pick country + streaming service (saved preferences)
- **Home / Movies / TV Shows / Search / Discover** tabs
- **Detail** — backdrop/poster, provider chips, overview, Play, Trailer (in-app WebView), Watch Later, More Like This
- **Player** — Media3/ExoPlayer, server picker, audio/subtitle track selection, required Referer headers for b1 links
- **Library sections** — Downloads (system DownloadManager + live progress), History (auto-recorded progress), Watch Later, and custom **Playlists** (create, add from Detail/long-press, playlist pages)
- **Auto-update** — signed `/sdk/manifest` check with force-update gating
- **Signed links only** — direct endpoint calls are rejected; the SDK mints short-lived AES-GCM+HMAC v2 URLs (`/r/v2.…`)

## Layout

| Path | What |
|---|---|
| `app/` | The kimoTv native app (Kotlin UI, catalog bundled in `assets/catalog.json`) |
| `combinedsdk/` | Combined SDK Android library (Kotlin API + Rust `.so` for arm64-v8a / armeabi-v7a / x86_64) |
| `rust-core/` | JNI bridge crate (rebuilds `libcombinedsdk.so`) |
| `sdk-rust/` | Shared Rust signed-link crate used by `rust-core` and the desktop CLI |
| `apk/kimotv-native-debug.apk` | Prebuilt debug APK (install directly) |

## Build

Requirements: JDK 17+, Android SDK platform 35, NDK 27 (for native rebuilds), Rust stable with Android targets.

```bash
# Native libraries (optional — prebuilt .so files are already in combinedsdk/src/main/jniLibs)
export ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/27.0.12077973"
./build-libs.sh

# App APK (secret is injected at build time only — never commit it)
./gradlew :app:assembleDebug -PcombinedSecret=YOUR_DEV_SECRET
# -> app/build/outputs/apk/debug/app-debug.apk
```

## Install the prebuilt APK

```bash
adb install -r apk/kimotv-native-debug.apk
adb shell am start -n com.kimotv.app/com.combinedsdk.kimotv.MainActivity
```

## Notes

- Catalog metadata/posters in the bundled demo catalog are TMDB-standard fields; playback sources, dubs and subtitles come from the combined endpoint at runtime.
- Output provider/server names are codenames (`a1`/`b1`/`c1` + animal names); real names appear only inside stream URLs/headers needed for playback.
- The signed-link secret is per-client (`kid`); rotate by issuing a new kid server-side + in `SdkConfig`.
