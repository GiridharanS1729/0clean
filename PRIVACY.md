# 0clean privacy notes

**Short version: 0clean is an offline app. We do not collect, transmit, sell, or share your data.**

## No data collection

0clean does not require the Android `INTERNET` permission. The app cannot send your app list, usage history, storage statistics, reports, or device information to a server.

The app also has:

- No account or sign-in.
- No advertising or analytics SDKs.
- No tracking, telemetry, or crash-reporting service.
- No cloud sync or remote database.

## What stays on your device

0clean reads information that Android already provides so it can show:

- Installed user apps and their labels/icons.
- Foreground usage time and last-used timestamps from Android Usage Access.
- App, data, and cache sizes from Android storage statistics.
- Device RAM and storage totals.
- Your selected apps and report settings.

This information is used only to render the app's screens and reports. It is not transmitted anywhere.

## Permissions

### Usage Access

Usage Access is a special Android permission that you grant in system settings. 0clean uses it for app usage and storage analytics. You can revoke it at any time in Android settings.

### Accessibility - optional

Accessibility is needed only if you use the Stop or Cache buttons. Android does not let a normal app force-stop another app or clear another app's cache directly.

When you tap Stop or Cache, 0clean's service opens the system App Info page and taps the system's own **Force stop** or **Clear cache** control. It:

- Acts only after your request.
- Checks the expected app and control before tapping.
- Never taps **Clear storage** or **Clear data**.
- Stops if the screen or dialog is not recognized.
- Turns itself off when 0clean is quit or swiped away, not when you switch apps.

You can turn Accessibility off at any time in Android settings.

### Other app capabilities

- `QUERY_ALL_PACKAGES` lets 0clean list installed user apps for analytics.
- `REORDER_TASKS` lets 0clean return to its own screen after a Stop/Cache action.
- Report files are written to your Downloads folder only when you tap PDF or PNG.

## Reports

PDF and PNG reports are generated locally. Sharing a report is always your choice through Android's share sheet. 0clean does not upload reports.

## Third-party links

The app and website include links to GitHub, Buy Me a Coffee, and the author's personal website. Tapping one opens your browser. The app does not send usage, storage, or report data to those sites. Those sites have their own privacy policies.

## Changes

If the app's behavior changes, this document will be updated in the project repository.