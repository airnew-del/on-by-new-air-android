# ON by New Air (Android WebView Container)

Native full-screen Android container (`Kotlin` + `WebView`) wrapping the exact **ON by New Air** web app without altering its design, colors, icons, voice ring, statuses, chats, exam library, or Jeanne assistant.

## WebView & Android Features

- **Offline-first asset loading**: Uses `WebViewAssetLoader` to serve `app/src/main/assets/www/index.html` at `https://appassets.androidplatform.net/assets/www/index.html` with SPA fallback routing when `dist/` is bundled. If `assets/www/index.html` is not yet present in the container, it loads `https://on-newair.web.app/`.
- **Web capabilities**: `javaScriptEnabled = true`, `domStorageEnabled = true`, `mediaPlaybackRequiresUserGesture = false`, `onPermissionRequest` (runtime `RECORD_AUDIO` and `CAMERA` grants), `onShowFileChooser` (native `ACTION_OPEN_DOCUMENT` picker for images, videos, audio, PDF, and Word files), and `onBackPressedDispatcher` history navigation.
- **Universal APK & Play Protect**: `minSdk = 21`, `targetSdk = 35`, `abiFilters` for `armeabi-v7a`, `arm64-v8a`, and `x86_64`, `splits { abi { isEnable = false } }`, `usesCleartextTraffic = false`, and only `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `RECORD_AUDIO`, and `CAMERA` (`android:required="false"`). No broad storage permissions.

## Bundling the Web Build (`dist/`)

Place the original web project files (`package.json`, `index.html`, `src/`, `public/`, `vite.config.ts`) back into the repository root, then run:

```bash
npm install
npm run build
rm -rf app/src/main/assets/www && mkdir -p app/src/main/assets/www
cp -r dist/* app/src/main/assets/www/
./gradlew assembleRelease
```

## Release Signing & GitHub Actions

`.github/workflows/build-apk.yml` automatically builds the web app into `app/src/main/assets/www/`, decodes `KEYSTORE_BASE64` into `keystore.jks`, and compiles the universal signed APK when the following GitHub Secrets are configured:

- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
