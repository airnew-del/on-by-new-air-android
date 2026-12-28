# ON by New Air (Android WebView Container)

Conteneur Android natif plein écran (`Kotlin` + `WebView`, `versionCode 12` / `2.1.0`) pour l'application **ON by New Air** (`https://on-newair.web.app/`), avec nom court **ON**, icônes adaptatives intégrées (sans coupure ni rognage), avatars de notification circulaires parfaits (avec fallback sur initiale élégante et zéro rond noir), cache hors-ligne intelligent et publication automatique sur GitHub Releases.

## Fonctionnalités natives Android

- **Nom officiel court** : Nom affiché sous l'icône défini sur **`ON`** dans `strings.xml`.
- **Icônes adaptatives sans rognage (`ic_launcher` & `ic_launcher_round`)** :
  - Arrière-plan élégant sombre `#090D16`.
  - Foreground intégré avec un `inset` de **18%** garantissant que le logo reste 100 % visible en entier au centre, sans jamais être coupé sur les bords ronds des téléphones.
- **Notifications Push Circulaires Parfaites (Zéro Rond Noir)** :
  - Téléchargement sécurisé des avatars `senderAvatar` (timeout de 3 secondes) convertis en bitmaps circulaires parfaits (`ARGB_8888`).
  - En cas d'absence d'avatar, de délai dépassé ou d'erreur réseau, génération automatique d'un badge circulaire coloré (fond bleu vif `#3B82F6` avec l'initiale de l'expéditeur en blanc), éliminant tout rond noir ou carré disgracieux.
- **Cache WebView Hors-Ligne Total** :
  - Vérification réseau `ConnectivityManager` et bascule instantanée en `LOAD_CACHE_ELSE_NETWORK` en cas d'absence de réseau, interdisant l'affichage de l'erreur grise d'Android.
- **Stabilité Release maximale** :
  - `isMinifyEnabled = false` et `isShrinkResources = false` dans `app/build.gradle.kts`.
  - Signatures APK **V1 + V2 + V3**, `minSdk = 21`, `targetSdk = 35`, `splits { abi { isEnable = false } }`.
  - Aucun `SwipeRefreshLayout` / Pull-to-Refresh (`overScrollMode = View.OVER_SCROLL_NEVER`).
- **Sélecteur multimédia rapide (Galerie + « Plus 📁 »)** & **Réception du menu Partager (`ACTION_SEND`)**.

## Compilation locale & Publication GitHub Releases

```bash
./gradlew :app:assembleRelease
```

Le workflow `.github/workflows/build-apk.yml` compile automatiquement l'APK signée (si les secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` et `KEY_PASSWORD` sont configurés) et met à jour `app-release.apk` sur la release `v1.0.0` via `softprops/action-gh-release@v2`.
