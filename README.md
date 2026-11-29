# Emerald IPTV Pro – Android app

A full-screen WebView wrapper around `app/src/main/assets/index.html`
(the IPTV web app) with hls.js bundled locally.

## Build the APK

**Android Studio (easiest)**
1. Install Android Studio (Koala or newer; it bundles JDK 17).
2. File ▸ Open ▸ select this `EmeraldIPTV_Android` folder, let Gradle sync.
3. Build ▸ Build Bundle(s) / APK(s) ▸ Build APK(s).
4. APK: `app/build/outputs/apk/debug/app-debug.apk` – copy it to the phone and install.
   (Or just press ▶ Run with a phone connected / emulator started.)

**Command line** (needs JDK 17 + Android SDK, `ANDROID_HOME` set)
```
./gradlew assembleDebug
```

## Updating the app later
Edit `app/src/main/assets/index.html`, then rebuild. Keep the
`<script src="hls.min.js">` line – hls.js is loaded from the same folder.

## Notes
* Landscape, full-screen, screen stays on while open.
* Back button: closes dialogs → leaves Theater mode → exits the app.
* Outside requests (playlists, streams, logos) are fetched natively and given
  CORS headers (see `fetchWithCors` in `MainActivity.kt`), so streams that a
  normal browser would block still play.
* Package name: `com.emerald.iptv` (change in `app/build.gradle.kts`).

## GitHub builds
`.github/workflows/build-apk.yml` builds the APK on every push / pull request / manual run.
1. Create a new GitHub repo and push this folder to it (`git init && git add . && git commit -m init && git push`).
2. Open the **Actions** tab ▸ *Build Android APK* ▸ latest run ▸ download **EmeraldIPTV-debug-apk** from *Artifacts*.
3. For a permanent download link, push a tag: `git tag v1.0 && git push origin v1.0` – the APK is attached to a Release.

The APK is signed with the debug key, so it installs directly on a phone (enable "install unknown apps").
