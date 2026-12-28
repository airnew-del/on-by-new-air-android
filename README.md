# ON by New Air (Android WebView Container)

Conteneur Android natif plein écran (`Kotlin` + `WebView`, `versionCode 14` / `2.1.2`) pour l'application **ON** (`https://on-newair.web.app/`), avec intégration du menu contextuel système **"Demander à Jeanne IA"** (ACTION_PROCESS_TEXT), mise à jour en 1 clic, cache hors-ligne total, notifications push circulaires parfaites et publication automatique sur GitHub Releases.

## Fonctionnalités natives Android

- **"Demander à Jeanne IA" (Menu contextuel de sélection de texte)** :
  - Lorsque l'utilisateur sélectionne du texte n'importe où sur son téléphone (dans un autre navigateur, WhatsApp, PDF, SMS, etc.) et clique sur les trois petits points du menu contextuel, l'application **ON** apparaît parmi les propositions aux côtés des autres IA (ChatGPT, Claude, Grok...).
  - En cliquant sur **Demander à Jeanne IA**, le texte sélectionné est transmis instantanément à l'application via l'événement `window.addEventListener('on-process-text', ...)` / `window.__ON_PROCESS_TEXT__`, ouvrant directement Jeanne IA avec le texte sélectionné prêt à être analysé ou expliqué.
- **Mise à jour intégrée en 1 clic** :
  - `AndroidBridge.downloadAndInstallUpdate(apkUrl)` télécharge automatiquement l'APK via `DownloadManager` et déclenche l'installateur natif via `FileProvider`.
- **Nom officiel court** : Nom affiché sous l'icône défini sur **`ON`** dans `strings.xml`.
- **Icônes adaptatives sans rognage (`ic_launcher` & `ic_launcher_round`)** :
  - Arrière-plan sombre `#090D16` et marges de sécurité garantissant que le logo reste 100 % visible.
- **Notifications Push Circulaires Parfaites (Zéro Rond Noir)** :
  - Avatars circulaires avec fallback sur initiale colorée en bleu vif (`#3B82F6`).
- **Cache WebView Hors-Ligne Total** :
  - Bascule instantanée en `LOAD_CACHE_ELSE_NETWORK` hors-ligne, interdisant l'affichage de l'erreur grise d'Android.
- **Stabilité Release maximale** :
  - `isMinifyEnabled = false` et `isShrinkResources = false` dans `app/build.gradle.kts`.
  - Signatures APK **V1 + V2 + V3**, `minSdk = 21`, `targetSdk = 35`, `splits { abi { isEnable = false } }`.
  - Aucun `SwipeRefreshLayout` / Pull-to-Refresh (`overScrollMode = View.OVER_SCROLL_NEVER`).

## Compilation locale & Publication GitHub Releases

```bash
./gradlew :app:assembleRelease
```

Le workflow `.github/workflows/build-apk.yml` compile automatiquement l'APK signée (si les secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` et `KEY_PASSWORD` sont configurés) et met à jour `app-release.apk` sur la release `v1.0.0` via `softprops/action-gh-release@v2`.
