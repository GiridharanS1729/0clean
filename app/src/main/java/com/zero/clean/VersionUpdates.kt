package com.zero.clean

/**
 * One release note in the 1.1.0 changelog.
 *
 * @property version semantic version name, from 1.0.1 to 1.1.0
 * @property title short heading shown in the settings changelog
 * @property summary one-line description of what changed
 */
data class VersionUpdate(
    val version: String,
    val title: String,
    val summary: String
) {
    val isLatest: Boolean get() = version == VersionUpdates.LATEST_VERSION
}

/**
 * The complete 1.1.0 changelog: exactly ten updates, newest first.
 */
object VersionUpdates {
    const val FIRST_VERSION = "1.0.1"
    const val LATEST_VERSION = "1.1.0"
    const val UPDATE_COUNT = 10

    val entries: List<VersionUpdate> = listOf(
        VersionUpdate(
            version = "1.1.0",
            title = "Settings, version history & about",
            summary = "A new Settings screen with its own icon gathers all ten updates, " +
                "app details, local privacy, portfolio and sponsor links."
        ),
        VersionUpdate(
            version = "1.0.9",
            title = "Safer Accessibility & batch handling",
            summary = "Accessibility only taps Force stop or Clear cache, never Clear data, " +
                "and batch Stop/Cache runs now re-check each app before acting."
        ),
        VersionUpdate(
            version = "1.0.8",
            title = "Faster queries, smaller APK",
            summary = "Usage and storage queries do less repeated work, keeping refreshes " +
                "quick while the release APK stays under 1 MB."
        ),
        VersionUpdate(
            version = "1.0.7",
            title = "Animated graph redesign",
            summary = "Usage bars animate smoothly when the range changes, with clearer " +
                "labels and touch feedback in light and dark themes."
        ),
        VersionUpdate(
            version = "1.0.6",
            title = "Real-time storage & freed-space analysis",
            summary = "Storage is re-read after cache clearing so you see the exact space " +
                "freed, alongside per-app sizes and device free space."
        ),
        VersionUpdate(
            version = "1.0.5",
            title = "Select all and selected sizes",
            summary = "Select all or hand-pick apps, review each selected app's size, and " +
                "see the running total before Stop or Cache runs."
        ),
        VersionUpdate(
            version = "1.0.4",
            title = "Average, maximum & minimum",
            summary = "Every usage range now reports Avg, Max, and Min for the visible " +
                "buckets, so busy and quiet periods are easy to compare."
        ),
        VersionUpdate(
            version = "1.0.3",
            title = "Hourly, daily & weekly charts",
            summary = "See today by hour, the last 7 days by day, or the last 30 days " +
                "in weekly buckets."
        ),
        VersionUpdate(
            version = "1.0.2",
            title = "Kolkata (IST) timestamps",
            summary = "Every exact time in the app and exported reports uses " +
                "Asia/Kolkata, so day boundaries and usage windows match IST."
        ),
        VersionUpdate(
            version = "1.0.1",
            title = "New icon and branded splash",
            summary = "A custom 0clean launcher icon, plus a splash " +
                "screen showing the app name and \"by Giridharan S\"."
        )
    )

    /** Alias for callers that prefer an updates-style accessor. */
    val updates: List<VersionUpdate> get() = entries

    fun byVersion(version: String): VersionUpdate? =
        entries.firstOrNull { it.version == version }
}