package com.zero.clean

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class UsageRepository(private val context: Context) {
    private val packageManager: PackageManager = context.packageManager
    private val usageStatsManager: UsageStatsManager? =
        context.getSystemService(UsageStatsManager::class.java)

    @Volatile private var userAppsCache: List<InstalledApp>? = null
    @Volatile private var storageCache: StorageSnapshot? = null

    private data class StorageSnapshot(
        val storageByPackage: Map<String, StorageStats>,
        val loadedAt: Long
    )

    data class InstalledApp(
        val packageName: String,
        val label: String,
        val isSystem: Boolean,
        val storageUuid: java.util.UUID? = null
    )

    data class PackageUsageDetails(
        val packageName: String,
        val label: String,
        val todayStartMs: Long,
        val firstForegroundTodayMs: Long?,
        val firstForegroundAvailable: Boolean,
        val todayUsageMs: Long,
        val weekUsageMs: Long,
        val monthUsageMs: Long,
        val lastUsedMs: Long,
        val dailyUsageMs: List<Long>,
        val dailyLabels: List<String>,
        val todayAvailable: Boolean,
        val weekAvailable: Boolean,
        val monthAvailable: Boolean,
        val dailyAvailable: List<Boolean>,
        val storage: StorageStats?,
        val usageAvailable: Boolean
    )

    enum class DetailRange { TODAY, WEEK, MONTH }

    data class UsageSeries(
        val labels: List<String>,
        val values: List<Long>,
        val available: List<Boolean>,
        val averageMs: Long,
        val maxMs: Long,
        val minMs: Long
    )

    private data class CachedPackageDetails(
        val details: PackageUsageDetails,
        val usageAccess: Boolean,
        val loadedAtElapsed: Long
    )

    private data class CachedUsageSeries(
        val series: UsageSeries,
        val usageAccess: Boolean,
        val dayStartMs: Long,
        val loadedAtElapsed: Long
    )

    private data class UsageSeriesCacheLookup(
        val series: UsageSeries?,
        val generation: Long
    )

    private data class UsageSeriesKey(
        val packageName: String,
        val range: DetailRange
    )

    private data class ForegroundIntervalResult(
        val ranges: List<Pair<Long, Long>>,
        val success: Boolean
    )

    private data class DetailsCacheLookup(
        val details: PackageUsageDetails?,
        val generation: Long
    )

    private data class UsageQueryResult(
        val stats: Map<String, android.app.usage.UsageStats>,
        val success: Boolean
    )

    private data class AllUsageResult(
        val totals: Map<String, Long>,
        val lastUsed: Map<String, Long>,
        val success: Boolean
    )

    private data class FirstForegroundResult(
        val timestamp: Long?,
        val available: Boolean
    )

    private data class DailyUsageEntry(
        val firstTimestamp: Long,
        val lastTimestamp: Long,
        val totalMs: Long
    )

    private data class DailyUsageResult(
        val entries: List<DailyUsageEntry>,
        val lastUsedMs: Long,
        val success: Boolean
    )

    private data class DailyUsageData(
        val entries: List<DailyUsageEntry>,
        val lastUsedMs: Long,
        val success: Boolean,
        val usageAccess: Boolean,
        val dayStartMs: Long,
        val loadedAtElapsed: Long
    )

    fun invalidateCache() {
        userAppsCache = null
        storageCache = null
        invalidateAllPackageDetails()
    }

    /**
     * Drops cached details for one package. Call after clearing that app's cache or
     * refreshing its storage so the next loadPackageDetails() reads fresh values.
     */
    fun invalidatePackageDetails(packageName: String) {
        synchronized(packageDetailsCacheLock) {
            packageDetailsGeneration++
            packageDetailsCache.remove(packageName)
            dailyUsageCache.remove(packageName)
            removeUsageSeriesFor(packageName)
        }
    }

    /** Drops cached details for several packages in one lock acquisition. */
    fun invalidatePackageDetails(packageNames: Collection<String>) {
        if (packageNames.isEmpty()) return
        val targets = packageNames.toSet()
        synchronized(packageDetailsCacheLock) {
            packageDetailsGeneration++
            for (packageName in targets) {
                packageDetailsCache.remove(packageName)
                dailyUsageCache.remove(packageName)
            }
            removeUsageSeriesFor(targets)
        }
    }

    /**
     * Drops cached package details, usage series, and shared daily stats without
     * touching the installed-app list or storage snapshot. Use after clearing an
     * app's cache/data so reopened details read fresh values without forcing a
     * full app-list reload.
     */
    fun clearTransientCaches() {
        synchronized(packageDetailsCacheLock) {
            packageDetailsGeneration++
            packageDetailsCache.clear()
            usageSeriesCache.clear()
            dailyUsageCache.clear()
        }
    }

    /** Drops every cached package details entry. */
    fun invalidateAllPackageDetails() {
        clearTransientCaches()
    }

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = try {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } catch (_: Throwable) {
            return false
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun userApps(forceRefresh: Boolean = false): List<InstalledApp> {
        if (forceRefresh) {
            userAppsCache = null
            invalidateAllPackageDetails()
        }
        return userAppsChunked(50) { _, _, _ -> }
    }

    fun userAppsChunked(
        chunkSize: Int,
        onChunk: (chunk: List<InstalledApp>, loaded: Int, total: Int) -> Unit
    ): List<InstalledApp> {
        userAppsCache?.let { cached ->
            emitChunks(cached, chunkSize, onChunk)
            return cached
        }

        val userInfos = rawApplications().filter { info ->
            (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                info.packageName != context.packageName
        }
        val loaded = mutableListOf<InstalledApp>()
        val size = chunkSize.coerceAtLeast(1)
        for (chunkInfos in userInfos.chunked(size)) {
            val chunk = chunkInfos.map { toInstalledApp(it) }
            loaded.addAll(chunk)
            onChunk(chunk, loaded.size, userInfos.size)
        }

        val sorted = loaded.sortedBy { it.label.lowercase() }
        userAppsCache = sorted
        return sorted
    }

    fun loadSnapshot(
        period: UsagePeriod,
        forceStorageRefresh: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onStorageProgress: (loaded: Int, total: Int) -> Unit = { _, _ -> }
    ): DeviceSnapshot {
        val installed = userApps()
        val now = System.currentTimeMillis()
        val usageAccess = hasUsageAccess()
        val periodStart = if (period == UsagePeriod.TODAY) {
            kolkataDayStart(now)
        } else {
            period.start(now)
        }
        val usageResult = if (usageAccess) {
            if (period == UsagePeriod.TODAY) {
                queryAllUsage(periodStart, now)
            } else {
                val result = queryUsage(periodStart, now)
                AllUsageResult(
                    totals = result.stats.mapValues { it.value.totalTimeInForeground },
                    lastUsed = result.stats.mapValues { it.value.lastTimeUsed },
                    success = result.success
                )
            }
        } else {
            AllUsageResult(emptyMap(), emptyMap(), success = false)
        }
        val usageByPackage = usageResult.totals

        val storageByPackage = if (usageAccess) {
            val cached = storageCache
            if (!forceStorageRefresh && cached != null &&
                SystemClock.elapsedRealtime() - cached.loadedAt < STORAGE_CACHE_MS
            ) {
                cached.storageByPackage
            } else {
                val fresh = readStorageFor(installed, isCancelled, onStorageProgress)
                storageCache = StorageSnapshot(fresh, SystemClock.elapsedRealtime())
                invalidateAllPackageDetails()
                fresh
            }
        } else {
            storageCache = null
            emptyMap()
        }

        val apps = installed.map { app ->
            val storage = storageByPackage[app.packageName]
            AppUsage(
                packageName = app.packageName,
                label = app.label,
                isSystem = app.isSystem,
                usageTimeMs = usageByPackage[app.packageName] ?: 0L,
                lastUsedMs = usageResult.lastUsed[app.packageName] ?: 0L,
                storageBytes = storage?.totalBytes,
                appBytes = storage?.appBytes,
                dataBytes = storage?.dataBytes,
                cacheBytes = storage?.cacheBytes,
                usageAvailable = usageAccess && usageResult.success,
                storageAvailable = storage?.totalBytes != null,
                usageAccessGranted = usageAccess,
                usageQuerySucceeded = usageAccess && usageResult.success
            )
        }

        val memory = android.app.ActivityManager.MemoryInfo()
        val activityManager = context.getSystemService(android.app.ActivityManager::class.java)
        activityManager?.getMemoryInfo(memory)
        val stat = StatFs(Environment.getDataDirectory().absolutePath)

        return DeviceSnapshot(
            totalRamBytes = memory.totalMem,
            availableRamBytes = memory.availMem,
            totalStorageBytes = stat.blockCountLong * stat.blockSizeLong,
            availableStorageBytes = stat.availableBlocksLong * stat.blockSizeLong,
            apps = apps,
            period = period,
            usageAvailable = usageAccess && usageResult.success,
            storageAvailable = storageByPackage.values.any { it.totalBytes != null },
            usageAccessGranted = usageAccess,
            usageQuerySucceeded = usageAccess && usageResult.success
        )
    }

    fun refreshStorageFor(
        packageNames: Collection<String>,
        isCancelled: () -> Boolean = { false }
    ): Map<String, StorageStats> {
        val targets = packageNames.toSet()
        if (targets.isEmpty()) return emptyMap()
        val installed = userApps().filter { it.packageName in targets }
        if (installed.isEmpty()) {
            invalidatePackageDetails(targets)
            return emptyMap()
        }
        val fresh = readStorageFor(installed, isCancelled) { _, _ -> }
        val merged = storageCache?.storageByPackage?.toMutableMap() ?: mutableMapOf()
        for ((packageName, stats) in fresh) {
            merged[packageName] = stats
        }
        storageCache = StorageSnapshot(merged, SystemClock.elapsedRealtime())
        invalidatePackageDetails(targets)
        return fresh
    }

    fun loadPackageDetails(packageName: String): PackageUsageDetails {
        val now = System.currentTimeMillis()
        val todayStart = kolkataDayStart(now)
        val usageAccess = hasUsageAccess()
        val cacheLookup = lookupPackageDetails(packageName, usageAccess, todayStart)
        cacheLookup.details?.let { return it }

        val todaySeries = loadUsageSeries(packageName, DetailRange.TODAY)
        val todayHasSeries = todaySeries.available.any()
        // The event-based hourly series is authoritative for Today. Only fall back
        // to the all-package aggregate when events are unavailable.
        val todayResult = if (usageAccess && !todayHasSeries) {
            queryUsage(todayStart, now)
        } else {
            UsageQueryResult(emptyMap(), success = false)
        }

        val weekSeries = loadUsageSeries(packageName, DetailRange.WEEK)
        val dailyUsage = weekSeries.values
        val dailyAvailable = weekSeries.available
        val dailyLabels = weekSeries.labels

        val monthSeries = loadUsageSeries(packageName, DetailRange.MONTH)
        val monthHasSeries = monthSeries.available.any()
        // WEEK and MONTH share one 30-day daily query. Only fall back to the
        // all-package aggregate when that query could not provide the series.
        val monthResult = if (usageAccess && !monthHasSeries) {
            queryUsage(UsagePeriod.MONTH.start(now), now)
        } else {
            UsageQueryResult(emptyMap(), success = false)
        }
        val dailyLastUsed = loadDailyUsageData(
            packageName,
            now,
            todayStart,
            usageAccess
        ).lastUsedMs

        val appInfo = try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
        } catch (_: Throwable) {
            null
        }
        val label = appInfo?.let { packageManager.getApplicationLabel(it).toString() }
            ?: packageName
        val storage = if (usageAccess && appInfo != null) {
            val manager = context.getSystemService(StorageStatsManager::class.java)
            // The app's own storage UUID avoids scanning every installed app.
            manager?.let { readStorageStats(it, packageName, appInfo.storageUuid) }
        } else {
            null
        }
        // Daily buckets carry the exact last-used timestamp for the 30-day window,
        // so the all-package aggregate queries are only needed as fallbacks.
        val windowLastUsed = maxOf(
            todayResult.stats[packageName]?.lastTimeUsed ?: 0L,
            monthResult.stats[packageName]?.lastTimeUsed ?: 0L,
            dailyLastUsed
        )
        // A positive value from a window ending now is already the exact last use;
        // only older usage needs the more expensive yearly query.
        val lastUsed = if (windowLastUsed > 0L || !usageAccess) {
            windowLastUsed
        } else {
            queryLastUsed(packageName)
        }
        val firstForeground = if (usageAccess) {
            queryFirstForeground(packageName, todayStart, now)
        } else {
            FirstForegroundResult(null, available = false)
        }
        val weekAvailable = dailyAvailable.size == 7 && dailyAvailable.all { it }
        val weekUsage = if (weekAvailable) dailyUsage.sum() else 0L
        val todayAvailable = todayHasSeries || todayResult.success
        val monthAvailable = monthHasSeries || monthResult.success
        val todayUsage = if (todayHasSeries) {
            todaySeries.values.sum()
        } else {
            todayResult.stats[packageName]?.totalTimeInForeground ?: 0L
        }
        val monthUsage = if (monthHasSeries) {
            monthSeries.values.sum()
        } else {
            monthResult.stats[packageName]?.totalTimeInForeground ?: 0L
        }
        val details = PackageUsageDetails(
            packageName = packageName,
            label = label,
            todayStartMs = todayStart,
            todayUsageMs = todayUsage,
            weekUsageMs = weekUsage,
            monthUsageMs = monthUsage,
            lastUsedMs = lastUsed,
            firstForegroundTodayMs = firstForeground.timestamp,
            firstForegroundAvailable = firstForeground.available,
            dailyUsageMs = dailyUsage,
            dailyLabels = dailyLabels,
            todayAvailable = todayAvailable,
            weekAvailable = weekAvailable,
            monthAvailable = monthAvailable,
            dailyAvailable = dailyAvailable,
            storage = storage,
            usageAvailable = todayAvailable || weekAvailable || monthAvailable
        )
        cachePackageDetails(packageName, details, usageAccess, cacheLookup.generation)
        return details
    }

    /**
     * Loads a compact chart series for [packageName].
     *
     * TODAY is 24 Kolkata-hour buckets from UsageEvents, WEEK is seven Kolkata
     * calendar days from one daily UsageStats query, and MONTH is five 7-day
     * buckets (oldest to newest) from one daily UsageStats query. All bucket
     * boundaries and labels use Asia/Kolkata.
     */
    fun loadUsageSeries(packageName: String, range: DetailRange): UsageSeries {
        val now = System.currentTimeMillis()
        val todayStart = kolkataDayStart(now)
        val usageAccess = hasUsageAccess()
        val cacheLookup = lookupUsageSeries(packageName, range, usageAccess, todayStart)
        cacheLookup.series?.let { return it }

        val series = when (range) {
            DetailRange.TODAY -> loadTodayUsageSeries(
                packageName,
                now,
                todayStart,
                usageAccess
            )
            DetailRange.WEEK -> loadDailyUsageSeries(
                packageName = packageName,
                now = now,
                todayStart = todayStart,
                usageAccess = usageAccess,
                bucketCount = 7,
                bucketDays = 1
            )
            DetailRange.MONTH -> loadDailyUsageSeries(
                packageName = packageName,
                now = now,
                todayStart = todayStart,
                usageAccess = usageAccess,
                bucketCount = 5,
                bucketDays = 7,
                dayCount = 30,
                bucketSizes = intArrayOf(2, 7, 7, 7, 7)
            )
        }
        cacheUsageSeries(
            packageName,
            range,
            usageAccess,
            todayStart,
            series,
            cacheLookup.generation
        )
        return series
    }

    private fun loadTodayUsageSeries(
        packageName: String,
        now: Long,
        todayStart: Long,
        usageAccess: Boolean
    ): UsageSeries {
        val hourBoundaries = LongArray(25)
        val calendar = Calendar.getInstance(KOLKATA_TIME_ZONE).apply {
            timeInMillis = todayStart
        }
        for (hour in 0 until 24) {
            hourBoundaries[hour] = calendar.timeInMillis
            calendar.add(Calendar.HOUR_OF_DAY, 1)
        }
        hourBoundaries[24] = calendar.timeInMillis

        val labelFormat = SimpleDateFormat("HH", Locale.US).apply {
            timeZone = KOLKATA_TIME_ZONE
        }
        val labels = List(24) { hour ->
            labelFormat.format(Date(hourBoundaries[hour]))
        }
        val values = LongArray(24)
        val available = BooleanArray(24)
        val elapsedHours = elapsedHourCount(now, hourBoundaries)
        if (usageAccess && elapsedHours > 0) {
            val foreground = queryForegroundIntervals(packageName, todayStart, now)
            if (foreground.success) {
                for (hour in 0 until elapsedHours) {
                    available[hour] = true
                }
                for (range in foreground.ranges) {
                    addIntervalToHourBuckets(
                        values,
                        hourBoundaries,
                        range.first,
                        range.second
                    )
                }
            }
        }
        return buildUsageSeries(labels, values, available)
    }

    private fun loadDailyUsageSeries(
        packageName: String,
        now: Long,
        todayStart: Long,
        usageAccess: Boolean,
        bucketCount: Int,
        bucketDays: Int,
        dayCount: Int = bucketCount * bucketDays,
        bucketSizes: IntArray = IntArray(bucketCount) { bucketDays }
    ): UsageSeries {
        require(bucketSizes.size == bucketCount && bucketSizes.sum() == dayCount)
        val dayBoundaries = kolkataDayBoundaries(todayStart, dayCount)
        val dailyValues = LongArray(dayCount)
        val shared = loadDailyUsageData(packageName, now, todayStart, usageAccess)
        val querySuccess = if (usageAccess && shared.success) {
            val queryStart = dayBoundaries.first()
            for (entry in shared.entries) {
                addUsageToDayBuckets(
                    dailyValues,
                    dayBoundaries,
                    entry.firstTimestamp,
                    entry.lastTimestamp,
                    entry.totalMs,
                    queryStart,
                    now
                )
            }
            true
        } else {
            false
        }

        val values = LongArray(bucketCount)
        val available = BooleanArray(bucketCount)
        var firstDay = 0
        for (bucket in 0 until bucketCount) {
            var total = 0L
            val daysInBucket = bucketSizes[bucket]
            for (day in 0 until daysInBucket) {
                total += dailyValues[firstDay + day]
            }
            values[bucket] = total
            available[bucket] = querySuccess
            firstDay += daysInBucket
        }
        val labels = buildSeriesLabels(dayBoundaries, bucketSizes)
        return buildUsageSeries(labels, values, available)
    }

    /**
     * Reads foreground intervals for today from UsageEvents. A 24-hour
     * pre-roll window lets an app that was opened before midnight keep its
     * elapsed time in the first hour(s) of today.
     */
    private fun queryForegroundIntervals(
        packageName: String,
        todayStart: Long,
        now: Long
    ): ForegroundIntervalResult {
        val manager = usageStatsManager
            ?: return ForegroundIntervalResult(emptyList(), success = false)
        val queryStart = todayStart - MIDNIGHT_STATE_LOOKBACK_MS
        return try {
            val events = manager.queryEvents(queryStart, now)
                ?: return ForegroundIntervalResult(emptyList(), success = false)
            val ranges = mutableListOf<Pair<Long, Long>>()
            val event = UsageEvents.Event()
            val activeActivities = mutableSetOf<String>()
            var foregroundStart: Long? = null
            var sawPackageEvent = false
            fun activityKey(): String {
                return event.className?.toString()?.takeIf { it.isNotBlank() }
                    ?: packageName
            }
            fun closeForeground(end: Long) {
                val start = foregroundStart
                if (start != null && end > start) {
                    ranges.add(start to end)
                }
                foregroundStart = null
            }
            fun startForeground(start: Long) {
                if (activeActivities.isNotEmpty() && foregroundStart == null) {
                    foregroundStart = start
                }
            }
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName != packageName) continue
                val timestamp = event.timeStamp.coerceIn(queryStart, now)
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND,
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        sawPackageEvent = true
                        activeActivities.add(activityKey())
                        startForeground(timestamp)
                    }
                    UsageEvents.Event.MOVE_TO_BACKGROUND,
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (!sawPackageEvent && timestamp > queryStart) {
                            // The first observed event is a stop, so the app was
                            // already in the foreground when this window began.
                            ranges.add(queryStart to timestamp)
                        }
                        sawPackageEvent = true
                        activeActivities.remove(activityKey())
                        if (activeActivities.isEmpty()) {
                            closeForeground(timestamp)
                        }
                    }
                    EVENT_CONTINUE_PREVIOUS_DAY -> {
                        sawPackageEvent = true
                        activeActivities.add(activityKey())
                        startForeground(timestamp)
                    }
                    UsageEvents.Event.DEVICE_SHUTDOWN -> {
                        closeForeground(timestamp)
                        activeActivities.clear()
                        sawPackageEvent = true
                    }
                    UsageEvents.Event.DEVICE_STARTUP -> {
                        foregroundStart = null
                        activeActivities.clear()
                        sawPackageEvent = true
                    }
                }
            }
            val start = foregroundStart
            if (start != null && now > start) {
                ranges.add(start to now)
            }
            ForegroundIntervalResult(ranges, success = true)
        } catch (_: Throwable) {
            ForegroundIntervalResult(emptyList(), success = false)
        }
    }

    /**
     * One INTERVAL_DAILY query for the 30-day Kolkata window. The raw buckets are
     * shared by the WEEK and MONTH series, so details does not query overlapping
     * daily stats twice.
     */
    private fun loadDailyUsageData(
        packageName: String,
        now: Long,
        todayStart: Long,
        usageAccess: Boolean
    ): DailyUsageData {
        val nowElapsed = SystemClock.elapsedRealtime()
        val generation = synchronized(packageDetailsCacheLock) {
            val cached = dailyUsageCache[packageName]
            if (cached != null) {
                val valid = cached.usageAccess == usageAccess &&
                    cached.dayStartMs == todayStart &&
                    nowElapsed - cached.loadedAtElapsed < SERIES_CACHE_MS
                if (valid) return cached
                dailyUsageCache.remove(packageName)
            }
            packageDetailsGeneration
        }
        val dayBoundaries = kolkataDayBoundaries(todayStart, DAILY_WINDOW_DAYS)
        val result = if (usageAccess) {
            queryDailyUsage(packageName, dayBoundaries.first(), now)
        } else {
            DailyUsageResult(emptyList(), lastUsedMs = 0L, success = false)
        }
        val data = DailyUsageData(
            entries = result.entries,
            lastUsedMs = result.lastUsedMs,
            success = result.success,
            usageAccess = usageAccess,
            dayStartMs = todayStart,
            loadedAtElapsed = SystemClock.elapsedRealtime()
        )
        synchronized(packageDetailsCacheLock) {
            // Do not cache data computed across an invalidation.
            if (packageDetailsGeneration == generation) {
                dailyUsageCache[packageName] = data
            }
        }
        return data
    }

    /** Reads raw daily buckets once; callers spread them over their own windows. */
    private fun queryDailyUsage(
        packageName: String,
        start: Long,
        end: Long
    ): DailyUsageResult {
        val manager = usageStatsManager
            ?: return DailyUsageResult(emptyList(), lastUsedMs = 0L, success = false)
        return try {
            @Suppress("DEPRECATION")
            val stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                start,
                end
            ) ?: return DailyUsageResult(emptyList(), lastUsedMs = 0L, success = false)
            val entries = mutableListOf<DailyUsageEntry>()
            var lastUsed = 0L
            for (entry in stats) {
                if (entry.packageName != packageName) continue
                if (entry.lastTimeUsed > lastUsed) {
                    lastUsed = entry.lastTimeUsed
                }
                val total = entry.totalTimeInForeground
                if (total <= 0L) continue
                entries.add(
                    DailyUsageEntry(
                        firstTimestamp = entry.firstTimeStamp,
                        lastTimestamp = entry.lastTimeStamp,
                        totalMs = total
                    )
                )
            }
            DailyUsageResult(entries, lastUsed, success = true)
        } catch (_: Throwable) {
            DailyUsageResult(emptyList(), lastUsedMs = 0L, success = false)
        }
    }

    /**
     * UsageStats daily buckets are aligned to the device time zone. Split each
     * value across Kolkata day boundaries by the fraction of the bucket that
     * overlaps each day, so a non-Kolkata device still produces Kolkata days.
     */
    private fun addUsageToDayBuckets(
        values: LongArray,
        dayBoundaries: LongArray,
        firstTimestamp: Long,
        lastTimestamp: Long,
        totalMs: Long,
        queryStart: Long,
        queryEnd: Long
    ) {
        if (lastTimestamp <= firstTimestamp) {
            val clamped = firstTimestamp.coerceIn(queryStart, queryEnd)
            val index = dayIndexFor(clamped, dayBoundaries)
            if (index in values.indices) {
                values[index] += totalMs
            }
            return
        }
        val clippedStart = maxOf(firstTimestamp, queryStart)
        val clippedEnd = minOf(lastTimestamp, queryEnd)
        if (clippedEnd <= clippedStart) return

        val span = (lastTimestamp - firstTimestamp).toDouble()
        val total = totalMs.toDouble()
        var previousShare = total * (clippedStart - firstTimestamp).toDouble() / span
        var index = dayIndexFor(clippedStart, dayBoundaries)
        var cursor = clippedStart
        while (cursor < clippedEnd && index < values.size) {
            val bucketEnd = minOf(dayBoundaries[index + 1], clippedEnd)
            if (bucketEnd <= cursor) {
                index++
                continue
            }
            val share = total * (bucketEnd - firstTimestamp).toDouble() / span
            values[index] += (share - previousShare).toLong()
            previousShare = share
            cursor = bucketEnd
            index++
        }
    }

    private fun addIntervalToHourBuckets(
        values: LongArray,
        hourBoundaries: LongArray,
        start: Long,
        end: Long
    ) {
        val clippedStart = maxOf(start, hourBoundaries.first())
        val clippedEnd = minOf(end, hourBoundaries.last())
        if (clippedEnd <= clippedStart) return

        var cursor = clippedStart
        while (cursor < clippedEnd) {
            val hour = hourIndexFor(cursor, hourBoundaries)
            val bucketEnd = minOf(hourBoundaries[hour + 1], clippedEnd)
            if (bucketEnd <= cursor) break
            values[hour] += bucketEnd - cursor
            cursor = bucketEnd
        }
    }

    private fun elapsedHourCount(now: Long, hourBoundaries: LongArray): Int {
        var count = 0
        for (hour in 0 until 24) {
            if (now < hourBoundaries[hour]) break
            count = hour + 1
        }
        return count
    }

    private fun hourIndexFor(timestamp: Long, hourBoundaries: LongArray): Int {
        var low = 0
        var high = 23
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (hourBoundaries[mid] <= timestamp) low = mid else high = mid - 1
        }
        return low
    }

    private fun dayIndexFor(timestamp: Long, dayBoundaries: LongArray): Int {
        var low = 0
        var high = dayBoundaries.size - 2
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (dayBoundaries[mid] <= timestamp) low = mid else high = mid - 1
        }
        return low
    }

    private fun kolkataDayStart(timeMs: Long): Long {
        val calendar = Calendar.getInstance(KOLKATA_TIME_ZONE)
        calendar.timeInMillis = timeMs
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun kolkataDayBoundaries(endDayStart: Long, dayCount: Int): LongArray {
        val calendar = Calendar.getInstance(KOLKATA_TIME_ZONE)
        calendar.timeInMillis = endDayStart
        calendar.add(Calendar.DAY_OF_YEAR, -(dayCount - 1))
        val boundaries = LongArray(dayCount + 1)
        for (index in 0 until dayCount) {
            boundaries[index] = calendar.timeInMillis
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        boundaries[dayCount] = calendar.timeInMillis
        return boundaries
    }

    private fun buildSeriesLabels(
        dayBoundaries: LongArray,
        bucketSizes: IntArray
    ): List<String> {
        return if (bucketSizes.all { it == 1 }) {
            val format = SimpleDateFormat("EEE", Locale.US).apply {
                timeZone = KOLKATA_TIME_ZONE
            }
            List(bucketSizes.size) { index ->
                format.format(Date(dayBoundaries[index]))
            }
        } else {
            val format = SimpleDateFormat("d MMM", Locale.US).apply {
                timeZone = KOLKATA_TIME_ZONE
            }
            var firstDay = 0
            List(bucketSizes.size) { bucket ->
                firstDay += bucketSizes[bucket]
                format.format(Date(dayBoundaries[firstDay - 1]))
            }
        }
    }

    private fun buildUsageSeries(
        labels: List<String>,
        values: LongArray,
        available: BooleanArray
    ): UsageSeries {
        var count = 0
        var sum = 0L
        var maximum = 0L
        var minimum = Long.MAX_VALUE
        for (index in values.indices) {
            if (!available[index]) continue
            val value = values[index].coerceAtLeast(0L)
            count++
            sum += value
            if (value > maximum) maximum = value
            if (value < minimum) minimum = value
        }
        return UsageSeries(
            labels = labels,
            values = values.toList(),
            available = available.toList(),
            averageMs = if (count == 0) 0L else sum / count,
            maxMs = if (count == 0) 0L else maximum,
            minMs = if (count == 0) 0L else minimum
        )
    }

    private fun lookupUsageSeries(
        packageName: String,
        range: DetailRange,
        usageAccess: Boolean,
        dayStartMs: Long
    ): UsageSeriesCacheLookup {
        val nowElapsed = SystemClock.elapsedRealtime()
        val key = UsageSeriesKey(packageName, range)
        synchronized(packageDetailsCacheLock) {
            val cached = usageSeriesCache[key]
            if (cached != null) {
                val valid = cached.usageAccess == usageAccess &&
                    cached.dayStartMs == dayStartMs &&
                    nowElapsed - cached.loadedAtElapsed < SERIES_CACHE_MS
                if (valid) {
                    return UsageSeriesCacheLookup(
                        cached.series,
                        packageDetailsGeneration
                    )
                }
                usageSeriesCache.remove(key)
            }
            return UsageSeriesCacheLookup(null, packageDetailsGeneration)
        }
    }

    private fun cacheUsageSeries(
        packageName: String,
        range: DetailRange,
        usageAccess: Boolean,
        dayStartMs: Long,
        series: UsageSeries,
        generation: Long
    ) {
        val entry = CachedUsageSeries(
            series = series,
            usageAccess = usageAccess,
            dayStartMs = dayStartMs,
            loadedAtElapsed = SystemClock.elapsedRealtime()
        )
        synchronized(packageDetailsCacheLock) {
            // Do not cache a series computed across an invalidation.
            if (packageDetailsGeneration != generation) return
            usageSeriesCache[UsageSeriesKey(packageName, range)] = entry
        }
    }

    private fun removeUsageSeriesFor(packageName: String) {
        val iterator = usageSeriesCache.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().packageName == packageName) {
                iterator.remove()
            }
        }
    }

    private fun removeUsageSeriesFor(packageNames: Set<String>) {
        val iterator = usageSeriesCache.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().packageName in packageNames) {
                iterator.remove()
            }
        }
    }

    companion object {
        private const val STORAGE_CACHE_MS = 60_000L
        private const val STORAGE_PROGRESS_INTERVAL = 8
        private const val DETAILS_CACHE_MS = 15_000L
        private const val DETAILS_CACHE_MAX_ENTRIES = 8
        private const val SERIES_CACHE_MS = 15_000L
        private const val SERIES_CACHE_MAX_ENTRIES = 24
        private const val DAILY_WINDOW_DAYS = 30
        private const val DAILY_CACHE_MAX_ENTRIES = 24
        private const val HOUR_MS = 60L * 60L * 1_000L
        private const val MIDNIGHT_STATE_LOOKBACK_MS = 24 * HOUR_MS
        // UsageEvents.Event.CONTINUE_PREVIOUS_DAY is hidden in the public SDK.
        private const val EVENT_CONTINUE_PREVIOUS_DAY = 4

        private val KOLKATA_TIME_ZONE: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

        // Process-wide so new screens/repository instances can reuse recent results.
        private val packageDetailsCacheLock = Any()
        private var packageDetailsGeneration = 0L
        private val packageDetailsCache = object : LinkedHashMap<String, CachedPackageDetails>(
            DETAILS_CACHE_MAX_ENTRIES,
            0.75f,
            true
        ) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, CachedPackageDetails>?
            ): Boolean = size > DETAILS_CACHE_MAX_ENTRIES
        }
        private val usageSeriesCache = object :
            LinkedHashMap<UsageSeriesKey, CachedUsageSeries>(
                SERIES_CACHE_MAX_ENTRIES,
                0.75f,
                true
            ) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<UsageSeriesKey, CachedUsageSeries>?
            ): Boolean = size > SERIES_CACHE_MAX_ENTRIES
        }
        private val dailyUsageCache = object :
            LinkedHashMap<String, DailyUsageData>(
                DAILY_CACHE_MAX_ENTRIES,
                0.75f,
                true
            ) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, DailyUsageData>?
            ): Boolean = size > DAILY_CACHE_MAX_ENTRIES
        }
    }

    private fun lookupPackageDetails(
        packageName: String,
        usageAccess: Boolean,
        todayStart: Long
    ): DetailsCacheLookup {
        val nowElapsed = SystemClock.elapsedRealtime()
        synchronized(packageDetailsCacheLock) {
            val cached = packageDetailsCache[packageName]
            if (cached != null) {
                val valid = cached.usageAccess == usageAccess &&
                    cached.details.todayStartMs == todayStart &&
                    nowElapsed - cached.loadedAtElapsed < DETAILS_CACHE_MS
                if (valid) {
                    return DetailsCacheLookup(cached.details, packageDetailsGeneration)
                }
                packageDetailsCache.remove(packageName)
            }
            return DetailsCacheLookup(null, packageDetailsGeneration)
        }
    }

    private fun cachePackageDetails(
        packageName: String,
        details: PackageUsageDetails,
        usageAccess: Boolean,
        generation: Long
    ) {
        val entry = CachedPackageDetails(
            details = details,
            usageAccess = usageAccess,
            loadedAtElapsed = SystemClock.elapsedRealtime()
        )
        synchronized(packageDetailsCacheLock) {
            // An invalidation happened while the details were being computed, so
            // the result may predate a cache clear/refresh; do not cache it.
            if (packageDetailsGeneration != generation) return
            packageDetailsCache[packageName] = entry
        }
    }

    private fun readStorageFor(
        installed: List<InstalledApp>,
        isCancelled: () -> Boolean,
        onStorageProgress: (loaded: Int, total: Int) -> Unit
    ): Map<String, StorageStats> {
        val manager = context.getSystemService(StorageStatsManager::class.java)
            ?: return emptyMap()
        val result = mutableMapOf<String, StorageStats>()
        for ((index, app) in installed.withIndex()) {
            if (isCancelled()) {
                throw java.util.concurrent.CancellationException("Storage scan cancelled")
            }
            readStorageStats(manager, app.packageName, app.storageUuid)?.let { stats ->
                result[app.packageName] = stats
            }
            if ((index + 1) % STORAGE_PROGRESS_INTERVAL == 0 ||
                index == installed.lastIndex
            ) {
                onStorageProgress(index + 1, installed.size)
            }
        }
        return result
    }

    private fun queryLastUsed(packageName: String): Long {
        val manager = usageStatsManager ?: return 0L
        return try {
            @Suppress("DEPRECATION")
            manager.queryUsageStats(
                UsageStatsManager.INTERVAL_YEARLY,
                0L,
                System.currentTimeMillis()
            )?.filter { it.packageName == packageName }
                ?.maxOfOrNull { it.lastTimeUsed } ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun queryFirstForeground(
        packageName: String,
        start: Long,
        end: Long
    ): FirstForegroundResult {
        val manager = usageStatsManager
            ?: return FirstForegroundResult(null, available = false)
        return try {
            val events = manager.queryEvents(start, end)
                ?: return FirstForegroundResult(null, available = false)
            val event = UsageEvents.Event()
            var first: Long? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName == packageName &&
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                        event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
                ) {
                    first = event.timeStamp
                    break
                }
            }
            FirstForegroundResult(first, available = true)
        } catch (_: Throwable) {
            FirstForegroundResult(null, available = false)
        }
    }

    private fun queryAllUsage(start: Long, end: Long): AllUsageResult {
        val manager = usageStatsManager
            ?: return AllUsageResult(emptyMap(), emptyMap(), success = false)
        val queryStart = start - MIDNIGHT_STATE_LOOKBACK_MS
        return try {
            val events = manager.queryEvents(queryStart, end)
                ?: return AllUsageResult(emptyMap(), emptyMap(), success = false)
            val totals = mutableMapOf<String, Long>()
            val lastUsed = mutableMapOf<String, Long>()
            val active = mutableMapOf<String, MutableSet<String>>()
            val starts = mutableMapOf<String, Long>()
            val seen = mutableSetOf<String>()
            val event = UsageEvents.Event()
            fun activityKey(): String {
                return event.className?.toString()?.takeIf { it.isNotBlank() }
                    ?: event.packageName?.toString().orEmpty()
            }
            fun addInterval(packageName: String, from: Long, to: Long) {
                val clippedStart = maxOf(from, start)
                val clippedEnd = minOf(to, end)
                if (clippedEnd > clippedStart) {
                    totals[packageName] = (totals[packageName] ?: 0L) +
                        (clippedEnd - clippedStart)
                }
            }
            fun closeForeground(packageName: String, end: Long) {
                val foregroundStart = starts.remove(packageName) ?: return
                addInterval(packageName, foregroundStart, end)
            }
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val packageName = event.packageName?.toString() ?: continue
                val timestamp = event.timeStamp.coerceIn(queryStart, end)
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND,
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    EVENT_CONTINUE_PREVIOUS_DAY -> {
                        seen.add(packageName)
                        lastUsed[packageName] = maxOf(lastUsed[packageName] ?: 0L, timestamp)
                        val activities = active.getOrPut(packageName) { mutableSetOf() }
                        activities.add(activityKey())
                        if (activities.size == 1) {
                            starts[packageName] = timestamp
                        }
                    }
                    UsageEvents.Event.MOVE_TO_BACKGROUND,
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (packageName !in seen && timestamp > queryStart) {
                            addInterval(packageName, queryStart, timestamp)
                        }
                        seen.add(packageName)
                        lastUsed[packageName] = maxOf(lastUsed[packageName] ?: 0L, timestamp)
                        val activities = active[packageName]
                        if (activities != null) {
                            activities.remove(activityKey())
                            if (activities.isEmpty()) {
                                closeForeground(packageName, timestamp)
                            }
                        }
                    }
                    UsageEvents.Event.DEVICE_SHUTDOWN -> {
                        starts.keys.toList().forEach { closeForeground(it, timestamp) }
                        active.clear()
                        starts.clear()
                    }
                    UsageEvents.Event.DEVICE_STARTUP -> {
                        active.clear()
                        starts.clear()
                    }
                }
            }
            starts.keys.toList().forEach { closeForeground(it, end) }
            AllUsageResult(totals, lastUsed, success = true)
        } catch (_: Throwable) {
            AllUsageResult(emptyMap(), emptyMap(), success = false)
        }
    }

    private fun queryUsage(start: Long, end: Long): UsageQueryResult {
        val manager = usageStatsManager
            ?: return UsageQueryResult(emptyMap(), success = false)
        return try {
            @Suppress("DEPRECATION")
            val stats = manager.queryAndAggregateUsageStats(start, end)
            UsageQueryResult(stats, success = true)
        } catch (_: Throwable) {
            UsageQueryResult(emptyMap(), success = false)
        }
    }

    private fun readStorageStats(
        manager: StorageStatsManager,
        packageName: String,
        storageUuid: java.util.UUID?
    ): StorageStats? {
        return try {
            val uuid = storageUuid ?: run {
                val appInfo = if (Build.VERSION.SDK_INT >= 33) {
                    packageManager.getApplicationInfo(
                        packageName,
                        PackageManager.ApplicationInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getApplicationInfo(packageName, 0)
                }
                appInfo.storageUuid
            }
            val stats = manager.queryStatsForPackage(
                uuid,
                packageName,
                Process.myUserHandle()
            )
            StorageStats(
                appBytes = stats.appBytes,
                dataBytes = stats.dataBytes,
                cacheBytes = stats.cacheBytes
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun rawApplications(): List<ApplicationInfo> {
        return if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(0)
        }
    }

    private fun toInstalledApp(info: ApplicationInfo): InstalledApp {
        return InstalledApp(
            packageName = info.packageName,
            label = packageManager.getApplicationLabel(info).toString(),
            isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            storageUuid = info.storageUuid
        )
    }

    private fun emitChunks(
        apps: List<InstalledApp>,
        chunkSize: Int,
        onChunk: (chunk: List<InstalledApp>, loaded: Int, total: Int) -> Unit
    ) {
        val size = chunkSize.coerceAtLeast(1)
        var loaded = 0
        for (chunk in apps.chunked(size)) {
            loaded += chunk.size
            onChunk(chunk, loaded, apps.size)
        }
    }
}