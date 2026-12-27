# ON by New Air (Android WebView Container)

Conteneur Android natif plein écran (`Kotlin` + `WebView`, `versionCode 11` / `2.0.9`) pour l'application **ON by New Air** (`https://on-newair.web.app/`), avec verrouillage complet du cache WebView hors-ligne, notifications push enrichies, partage Android entrant, galerie multimédia native et publication automatique sur GitHub Releases.

## Fonctionnalités natives Android

- **Cache WebView Hors-Ligne Total & Zéro Erreur Réseau** :
  - Paramètres activés : `domStorageEnabled = true`, `databaseEnabled = true`, `allowFileAccess = true`.
  - Vérification intelligente avec `ConnectivityManager` : utilise `WebSettings.LOAD_DEFAULT` en ligne et force `WebSettings.LOAD_CACHE_ELSE_NETWORK` hors-ligne.
  - Dans `WebViewClient.onReceivedError`, si la trame principale échoue sans Internet, l'application **interdit formellement l'affichage de la page d'erreur grise d'Android**, force immédiatement `LOAD_CACHE_ELSE_NETWORK` et recharge instantanément depuis le cache local.
- **Stabilité Release maximale** :
  - `isMinifyEnabled = false` et `isShrinkResources = false` dans `app/build.gradle.kts` pour préserver les SDK OneSignal, Firebase et `@JavascriptInterface`.
  - Signatures APK **V1 + V2 + V3**, `minSdk = 21`, `targetSdk = 35`, `splits { abi { isEnable = false } }`.
  - Protection anti-crash au démarrage (`try/catch(Throwable)` dans `OnApplication` et `MainActivity`) + récupération automatique en cas de perte du processus moteur WebView (`onRenderProcessGone`).
  - Aucun `SwipeRefreshLayout` / Pull-to-Refresh (`overScrollMode = View.OVER_SCROLL_NEVER`).
  - Autorisation directe du microphone (`RECORD_AUDIO` + `WebChromeClient.onPermissionRequest`) pour `on-newair.web.app` et `appassets.androidplatform.net`.
- **Sélecteur multimédia rapide (Galerie + « Plus 📁 »)** :
  - `WebChromeClient.onShowFileChooser` propose un sélecteur combinant l'accès direct à la **Galerie** (`ACTION_PICK` multi-sélection) et l'option **« Plus / Explorer tous les fichiers 📁 »** (`ACTION_OPEN_DOCUMENT` pour tous les dossiers, Téléchargements, Audio, PDF et carte SD).
- **Lecteur natif de galerie `MediaStore` via `AndroidBridge`** :
  - `AndroidBridge.getDeviceMedia(limit, offset)` : demande la permission galerie (`READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` sur Android 13+, `READ_EXTERNAL_STORAGE` jusqu'à Android 12) puis retourne un JSON `[{ id, uri, type, thumbnail, duration, durationMs, name }]` avec miniatures JPEG `160x160`.
  - `AndroidBridge.getMediaFileBase64(uriString)` : lit le fichier complet en Data URL Base64 depuis l'`Uri`.
  - `AndroidBridge.openSystemFilePicker()` : ouvre l'explorateur système `*/*` et émet l'événement JS `on-native-files`.
- **Réception du menu « Partager » d'Android (`ACTION_SEND` & `ACTION_SEND_MULTIPLE`)** :
  - `MainActivity` (`launchMode="singleTask"`, `exported="true"`) reçoit texte, liens, images, vidéos, audio, PDF et fichiers multiples partagés depuis d'autres applications.
  - Les données sont stockées dans `window.__ON_PENDING_SHARE__` et diffusées via `window.dispatchEvent(new CustomEvent('on-native-share', { detail }))`.

## Compilation locale & Publication GitHub Releases

```bash
./gradlew :app:assembleRelease
```

Le workflow `.github/workflows/build-apk.yml` compile automatiquement l'APK signée (si les secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` et `KEY_PASSWORD` sont configurés) et met à jour `app-release.apk` sur la release `v1.0.0` via `softprops/action-gh-release@v2`.
