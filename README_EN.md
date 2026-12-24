<div align="center">

<img src="./app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" width="96" alt="Saki Reader app icon">

# Saki Reader

An Android reader for novels, manga, and ebooks. Find titles online, organize your collection, and pick up where you left off offline.

**[Download APK](https://github.com/ZERO-Kimblin/Saki-Reader/releases/latest)** · [简体中文](README.md)

Android 7.0+ · ARM64 · Latest release v1.4.21

</div>

> ⚠️ **Update pause announcement**
>
> This project is temporarily paused from v1.4.21 onward. The current release already includes preloading, discover-page readability filtering, back-navigation memory, and a bookshelf home tab. The repository and GitHub Releases will remain available; if you encounter an urgent issue, please submit it through [GitHub Issues](https://github.com/ZERO-Kimblin/Saki-Reader/issues).

## Saki Reader highlights

- **Two-way cloud favorites sync**: sign in to your JM / CopyManga / Zaimanhua / NoyAcg account and browse or sync all account favorites (default folder and custom folders, with full pagination and cover images) under "Bookshelf → Cloud favorites". The comic detail page adds one-tap "Add to local shelf" and "Favorite to cloud" buttons.
- **Preloading & readability checks**: the discover page automatically filters out titles whose chapter lists fail to load, and prefetches the first few chapters for smoother reading.
- **Back-navigation memory & bookshelf home tab**: returning from any screen goes back to the tab you came from; the home tab now defaults to the bookshelf.
- **Keyword / tag / author blocking**: block specific keywords, tags, or authors in discover and search to reduce noise.
- **New comic sources**: Zaimanhua and NoyAcg sources are bundled.
- **Mascot image sources**: a one-tap switch to the purple witch mascot in Settings, plus optional waifu.pics / nekos.best SFW sources.
- **Smoother reading experience**: refined spacing and tuned cover decoding quality, with a flatter reading UI.
- **Fresh branding**: independent application id `com.saki.reader`, new app icon and splash logo.

## Core features

- **Search & bookshelf**: novel, comic and aggregated search; shelves with categories, filters, sorting, list and 3D views; online favorites and resume reading.
- **Download & offline**: download whole novels or selected comic chapters, pause/resume/retry tasks, and read downloaded content offline.
- **Novels & ebooks**: EPUB / TXT import, TTS listening, dictionary lookup, annotations, reading statistics and daily goals.
- **Comic reading**: single page / double page / webtoon / right-to-left modes, image enhancement and translation, chapter caching and downloads.
- **Source management**: enable, disable or verify sources in Settings; import Venera-compatible `.js` comic sources and Legado JSON novel sources.
- **Backup & device transfer**: export `.saki` backups by category, merge or migrate to a new device, and transfer encrypted data over local Wi-Fi.
- **Reading progress**: automatic position and read-chapter tracking, charts and reading history.

## Built-in sources

- **Novels & ebooks**: AlisW, Fanqie (public), Novelia, Wenku8 Library, Aixia, Quanben, Huaben, SF Light Novel, Shuge, CopyManga Light Novel, Sudaogu, Biquge, Dingdian, Yuzhai, Pixiv and more.
- **Manga**: JM (18comic), CopyManga, Pixiv, MangaDex, 19mh, Xipi, Bilibili Manga, Aimanhua, Pufei, Vomic, Zaimanhua, NoyAcg and more.

> Online content is provided by third-party sites. Availability depends on each source's current status.

## Changelog

- **v1.4.21**: Preloading and discover-page readability filtering; back-navigation now returns to the tab you entered from; home tab defaults to bookshelf.
- **v1.4.20**: Fixed content readability for SF novels, Huaben and other sources; added source readability checks; keyword / tag / author blocking.
- **v1.4.19**: Fixed search-page status-bar overlap, keyword retention when switching search modes, and Yiove content display; flattened reading UI.
- **v1.4.18**: Fixed CopyManga anti-piracy interception and login, Breeze per-item download/delete, and Zaimanhua / NoyAcg cloud sync.
- **v1.4.15**: Fixed 3D shelf showing only local books, removed first-launch guide, and hardened rapid tab-switch crashes.

## Install & first steps

1. Download the ARM64 APK from [GitHub Releases](https://github.com/ZERO-Kimblin/Saki-Reader/releases/latest) and install it.
2. Import local files from "Bookshelf → Import" or search novels, comics or aggregated results from "Library".
3. Switch between "Local favorites" and "Cloud favorites" at the top of the Bookshelf; sign in to JM, CopyManga, Zaimanhua, or NoyAcg and tap refresh to sync your account favorites.
4. Use "Discover → Blocking settings" to block keywords, tags, or authors; open "Settings → Mascot image source" to switch to the purple witch mascot with one tap.

## Build

Built with Kotlin, Jetpack Compose, Material 3, Room, OkHttp, Coil and WorkManager.

Requirements: JDK 17+, Android SDK 35, Build Tools 36.1.0, NDK 29.0.14206865, CMake 3.22.1.

```bash
./gradlew :app:assembleDebug
```

For release builds, configure `release-signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and run:

```bash
./gradlew :app:assembleRelease
```

## Feedback & license

Report issues or suggestions via [GitHub Issues](https://github.com/ZERO-Kimblin/Saki-Reader/issues).

Original source code is licensed under the [MIT License](LICENSE). Third-party content follows its own licenses. Cloud favorites protocols are modeled after the Breeze open-source plugins; Pixiv sign-in/discovery flows are inspired by [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter), and reading UI interactions reference [Wenku8 Flutter](https://github.com/mikufoxxx/Wenku8_Flutter). Thanks to their authors and contributors.
