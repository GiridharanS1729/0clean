# 0clean

**Private, offline Android usage and storage analytics.**

Website: [0clean.vercel.app](https://0clean.vercel.app)  
Download: [Latest APK](https://0clean.vercel.app/downloads/0clean-v1.1.0.apk)  
Privacy: [0clean.vercel.app/privacy/](https://0clean.vercel.app/privacy/)  
Changelog: [0clean.vercel.app/changelog/](https://0clean.vercel.app/changelog/)  
LLMs: [llms.txt](https://0clean.vercel.app/llms.txt)

0clean helps you understand app foreground time, last-used times, and app/data/cache storage without sending anything off your phone. It has **no internet permission**, no account, no ads, no analytics, and no tracking SDKs.

- App label: **0clean**
- Package: `com.giridharans1729.clean`
- Version: `1.1.0`
- Minimum Android: 10 / API 29
- Target Android: API 35
- Release size: under 1 MB

## Features

- Today, 7-day, and 30-day app foreground usage.
- Today by hour, the last 7 days by day, and the last 30 days in weekly buckets.
- Average, maximum, and minimum usage for the selected chart range.
- Exact last-used timestamps in Kolkata time (IST).
- App, user-data-excluding-cache, cache, and total storage per app.
- Device RAM and storage totals.
- Search by app or package name.
- Sort by usage, last used, storage, app size, data size, cache size, or name.
- Select all or select specific apps with exact names and sizes.
- Batch Stop or Cache actions through optional Accessibility automation.
- Real-time storage refresh and freed-space analysis after cache clearing.
- PDF and PNG reports for one app, selected apps, Top N, or all apps.
- Light and dark themes, compact UI, and no screenshots required for the app to work.
- Safe Accessibility automation: only **Force stop** or **Clear cache**, never **Clear storage** or **Clear data**.
- Accessibility turns off when 0clean is quit or swiped away, not when switching apps.

## Privacy

0clean does not collect, transmit, sell, or share your data. It does not request Android's `INTERNET` permission. Read [PRIVACY.md](PRIVACY.md) for details.

Usage Access is required for analytics. Accessibility is optional and is used only for user-requested Stop/Cache actions. Neither permission gives 0clean access to your messages, passwords, notifications, or personal content.

## Install

1. Download the latest APK from [GitHub Releases](https://github.com/GiridharanS1729/0clean/releases/latest).
2. Allow your browser or file manager to install this app when Android asks.
3. Open 0clean and grant **Usage Access**.
4. Optionally enable **0clean Accessibility** for Stop/Cache automation. Android may require **App info → Allow restricted settings** for sideloaded apps first.

## Build

Requirements:

- Android SDK platform 35 and build tools 35.0.0
- JDK 17 or 21
- Gradle wrapper included in this project

```bash
export ANDROID_HOME=/path/to/android/sdk
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleRelease
```

The release build is minified and resource-shrunk, with a 1,000,000-byte APK size gate.

## Project layout

- `app/` - native Kotlin Android app.
- `docs/` - static project website served by GitHub Pages.
- `PRIVACY.md` - privacy and permission notes.

## Support

If 0clean is useful to you, you can [buy me a coffee](https://buymeacoffee.com/giridharans1729).

More about me: [giridharans.vercel.app](https://giridharans.vercel.app).