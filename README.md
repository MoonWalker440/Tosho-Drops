# Tosho Drops

Android app for browsing new [Animetosho](https://animetosho.net) releases, downloading them from Gofile, and posting new drops to a Telegram channel automatically.

Built with Kotlin and Jetpack Compose (Material 3).

## Features

- **Feed** – latest Animetosho uploads with search and infinite scroll. Quick links to MyAnimeList, MyDramaList and Nyaa for each title.
- **Downloads** – grab files straight from Gofile mirrors, with a foreground download service and progress tracking.
- **Player** – built-in video player (Media3 / ExoPlayer) for downloaded files.
- **Telegram bot** – background scanner (WorkManager) checks for new releases and posts them to your channel or chat.
  - Block uploaders you don't want posted.
  - Live activity log.
  - Schedule: choose how often to check and limit posting to set hours.
- **Themes** – AMOLED black or Material 3 dark.
- **Start screen** – open on the Feed or the Bot setup.

## Install

1. Open the [Actions tab](../../actions) and pick the latest green **Build APK** run.
2. Download the `ToshoDrops-debug-apk` artifact, unzip it and install the APK.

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
./gradlew assembleDebug
```

APK output: `app/build/outputs/apk/debug/`.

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
  PlayerScreen.kt        video player
  BotScreen.kt           Telegram bot setup, uploaders, logs
  ScheduleTab.kt         scan interval + posting hours
  ToshoScanWorker.kt     background release scanner
  TelegramClient.kt      Telegram Bot API client
  DataStoreManager.kt    saved settings
  SettingsScreen.kt      theme + start screen
```

## Requirements

Android 8.0 (API 26) or newer.
