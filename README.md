# 🌸 Tosho Drops

> ## *Your anime release hub, right in your pocket.*

Tosho Drops is an Android application designed to make discovering, downloading, streaming, and sharing anime releases easier. Browse the latest uploads from [Animetosho](https://animetosho.net/), download files through Gofile, explore Donghua episodes, and automatically share new releases to your Telegram channel.

Built with Kotlin, Jetpack Compose, and Material 3.

---

## ✨ Features

### 📡 Anime Feed
  
  - Browse the latest Animetosho releases.
  - Search releases with infinite scrolling.
  - Quick links to MyAnimeList, MyDramaList, and Nyaa.

### 🔖 Bookmarks
  
  - Save interesting releases for later.
  - Keep your favourite releases organised and accessible.

### ⬇️ Downloads
  
  - Download anime releases directly through Gofile.
  - Background downloads with a foreground service.
  - Track download progress.

### 🐉 Donghua Streaming
  
  - Discover the latest Donghua episodes.
  - Stream English hardsub episodes directly inside the app.
  - Integrated Odysee player with Dailymotion fallback when available.

### 🤖 Telegram Auto-Poster
  
  - Automatically scan for new Animetosho releases.
  - Post new drops directly to your Telegram channel or group.
  - Block specific uploaders.
  - Configure scanning intervals and posting schedules.
  - Monitor activity through the live log.

### 🔔 New Release Notifications
  
  - Follow your favourite uploaders.
  - Receive notifications when they publish new releases.
  - Works independently without Telegram bot configuration.

### 🎨 Personalisation
  
  - AMOLED Black and Material 3 Dark themes.
  - Choose your preferred start screen.

## 📸 Screenshot

<details>
 <summary>Expand</summary>

<br>

<p align="center">
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_491.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_619.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_656.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_843.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_858.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_862.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160622_928.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_031.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_100.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_132.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_253.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_311.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_438.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_477.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_503.jpg" width="30%" />
  <img src="https://raw.githubusercontent.com/MoonWalker440/Tosho-Drops/main/screenshot/IMG_20261219_160623_593.jpg" width="30%" />
</p>

</details>

---

## ⚠️ Notes

- Donghua streaming availability depends on the availability of external video sources.
- Some Odysee videos may not be streamable; a Dailymotion alternative is offered when available.
- Background scanning reliability may depend on Android battery optimisation settings.

---

## Install

1. Open the [Actions tab](../../actions) and pick the latest green **Build APK** run.
2. Download an artifact, unzip it and install the APK:
   - `ToshoDrops-FAST-apk` – minified release build (smaller and faster). Only present when the release build succeeded.
   - `ToshoDrops-debug-apk` – debug build, always produced.

Every build is signed with the same key, so new APKs install over old ones without losing data.

---

## Telegram setup

1. Create a bot with [@BotFather](https://t.me/BotFather) and copy its token.
2. Add the bot to your channel as an admin.
3. In the app, open **Bot & Setup**, paste the token and the chat ID (channels start with `-100…`), then **Save Credentials**.
4. Tap **Scan Now** to test.

Tip: in **Settings**, open battery settings and allow unrestricted battery use so background scans keep running.

---

## Build from source

Requirements: JDK 17, Android SDK 34.

```bash
./gradlew assembleDebug     # debug APK -> app/build/outputs/apk/debug/
./gradlew assembleRelease   # minified APK (R8 + resource shrinking) -> app/build/outputs/apk/release/
```

R8 rules for the release build are in `app/proguard-rules.pro`.

CI builds every push via [`.github/workflows/blank.yml`](.github/workflows/blank.yml).

---

## Project layout

```
app/src/main/java/com/tosho/gofilebot/
  MainActivity.kt        app entry, navigation
  FeedScreen.kt          release feed UI
  FeedController.kt      feed loading, search, paging
  ToshoApiClient.kt      Animetosho JSON feed client
  ToshoPageParser.kt     release page parsing (Gofile links)
  GofileClient.kt        Gofile API + file download
  DownloadCenter.kt      download queue
  DownloadService.kt     foreground download service
  DonghuaScreen.kt       Donghua episode list UI
  DonghuaController.kt   Donghua loading, paging, stream lookup
  DonghuaClient.kt       animexin.dev + Odysee client
  DonghuaParser.kt       episode list + Odysee link parsing
  PlayerScreen.kt        video player
  EmbedPlayerScreen.kt   in-app embed player (Donghua / Odysee)
  PagePlayerScreen.kt    Dailymotion's own player page (Donghua fallback)
  BotScreen.kt           Telegram bot setup, uploaders, logs
  ScheduleTab.kt         scan interval + posting hours
  ToshoScanWorker.kt     background release scanner
  TelegramClient.kt      Telegram Bot API client
  ReleaseNotifier.kt     phone notifications for watched uploaders
  DataStoreManager.kt    saved settings
  SettingsScreen.kt      theme, start screen, release alerts
  RowParts.kt            shared card parts: download/play buttons, chips, animations
  KeyedState.kt          per-key Compose state (one row's update redraws only that row)
  Tap.kt                 tap modifier with springy press animation
```

---

## Requirements

Android 8.0 (API 26) or newer.

---

<p align="center">
  <b>Made with ❤️ for anime enthusiasts.</b>
  <br/>
  If you find Tosho Drops useful, consider giving the repository a ⭐!
</p>
