# Tosho Drops

Android app for browsing new [Animetosho](https://animetosho.net) releases, downloading them from Gofile, and posting new drops to a Telegram channel automatically.

Built with Kotlin and Jetpack Compose (Material 3).

## Features

- **Feed** – latest Animetosho uploads with search and infinite scroll. Quick links to MyAnimeList, MyDramaList and Nyaa for each title.
- **Downloads** – grab files straight from Gofile mirrors, with a foreground download service and progress tracking.
- **Donghua** – newest episodes from [animexin.dev](https://animexin.dev) with infinite scroll. Each row finds the English hardsub Odysee video and plays it in Odysee's own player inside the app. These videos are unlisted on Odysee and only play in its player, so they can't be downloaded. Odysee never converts about half of the episodes to a stream and those fail in its player; for them the error screen offers the episode's English hardsub Dailymotion copy (some Dailymotion copies are a few minutes shorter).
- **Player** – built-in video player (Media3 / ExoPlayer) for downloaded files.
- **Telegram bot** – background scanner (WorkManager) checks for new releases and posts them to your channel or chat.
  - Block uploaders you don't want posted.
  - Live activity log.
  - Schedule: choose how often to check and limit posting to set hours.
- **New release alerts** – add uploaders to a watch list in **Settings** to get a phone notification when they post something new. This works without setting up Telegram.
- **Themes** – AMOLED black or Material 3 dark.
- **Start screen** – open on the Feed or the Bot setup.

## Install

1. Open the [Actions tab](../../actions) and pick the latest green **Build APK** run.
2. Download an artifact, unzip it and install the APK:
   - `ToshoDrops-FAST-apk` – minified release build (smaller and faster). Only present when the release build succeeded.
   - `ToshoDrops-debug-apk` – debug build, always produced.

Every build is signed with the same key, so new APKs install over old ones without losing data.

## Telegram setup

1. Create a bot with [@BotFather](https://t.me/BotFather) and copy its token.
2. Add the bot to your channel as an admin.
3. In the app, open **Bot & Setup**, paste the token and the chat ID (channels start with `-100…`), then **Save Credentials**.
4. Tap **Scan Now** to test.

Tip: in **Settings**, open battery settings and allow unrestricted battery use so background scans keep running.

## Build from source

Requirements: JDK 17, Android SDK 34.

```bash
./gradlew assembleDebug     # debug APK -> app/build/outputs/apk/debug/
./gradlew assembleRelease   # minified APK (R8 + resource shrinking) -> app/build/outputs/apk/release/
```

R8 rules for the release build are in `app/proguard-rules.pro`.

CI builds every push via [`.github/workflows/blank.yml`](.github/workflows/blank.yml).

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

## Requirements

Android 8.0 (API 26) or newer.
