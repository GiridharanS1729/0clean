package com.zero.clean

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class AppDetailsActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private lateinit var repository: UsageRepository
    private lateinit var iconLoader: AppIconLoader
    private lateinit var iconView: ImageView
    private lateinit var nameView: TextView
    private lateinit var packageView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var statusView: TextView
    private lateinit var usageView: TextView
    private lateinit var storageView: TextView
    private lateinit var graphView: UsageGraphView
    private lateinit var rangeStatsView: TextView
    private lateinit var graphTitleView: TextView
    private lateinit var todayTab: Button
    private lateinit var weekTab: Button
    private lateinit var monthTab: Button
    private lateinit var pdfButton: Button
    private lateinit var pngButton: Button
    private lateinit var appInfoButton: Button

    private var packageName: String = ""
    private var label: String = ""
    private var details: UsageRepository.PackageUsageDetails? = null
    private var currentRange = UsageRepository.DetailRange.WEEK
    private var currentSeries: UsageRepository.UsageSeries? = null
    private var seriesRequest = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_details)
        SystemInsets.apply(this)
        repository = UsageRepository(this)
        iconLoader = AppIconLoader(this)

        packageName = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { packageName }
        if (packageName.isBlank()) {
            finish()
            return
        }

        iconView = findViewById(R.id.detailAppIcon)
        nameView = findViewById(R.id.detailAppName)
        packageView = findViewById(R.id.detailPackage)
        progress = findViewById(R.id.detailProgress)
        statusView = findViewById(R.id.detailStatus)
        usageView = findViewById(R.id.detailUsage)
        storageView = findViewById(R.id.detailStorage)
        graphView = findViewById(R.id.detailGraph)
        rangeStatsView = findViewById(R.id.detailRangeStats)
        graphTitleView = findViewById(R.id.detailGraphTitle)
        todayTab = findViewById(R.id.detailTodayTab)
        weekTab = findViewById(R.id.detailWeekTab)
        monthTab = findViewById(R.id.detailMonthTab)
        pdfButton = findViewById(R.id.detailPdfButton)
        pngButton = findViewById(R.id.detailPngButton)
        appInfoButton = findViewById(R.id.detailAppInfoButton)

        nameView.text = label
        packageView.text = packageName
        iconLoader.load(packageName, iconView)
        progress.visibility = View.VISIBLE

        pdfButton.setOnClickListener { exportReport(ReportExporter.Format.PDF) }
        pngButton.setOnClickListener { exportReport(ReportExporter.Format.PNG) }
        appInfoButton.setOnClickListener { openSystemAppInfo() }
        todayTab.setOnClickListener { selectRange(UsageRepository.DetailRange.TODAY) }
        weekTab.setOnClickListener { selectRange(UsageRepository.DetailRange.WEEK) }
        monthTab.setOnClickListener { selectRange(UsageRepository.DetailRange.MONTH) }
        updateRangeTabs()

        executor.execute {
            try {
                val loaded = repository.loadPackageDetails(packageName)
                handler.post {
                    if (!isDestroyed && !isFinishing && !cancelled.get()) {
                        render(loaded)
                    }
                }
            } catch (error: Throwable) {
                handler.post {
                    if (!isDestroyed && !isFinishing && !cancelled.get()) {
                        progress.visibility = View.GONE
                        statusView.text = error.message ?: "Unable to load app details"
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        cancelled.set(true)
        handler.removeCallbacksAndMessages(null)
        iconLoader.shutdown()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun render(details: UsageRepository.PackageUsageDetails) {
        this.details = details
        progress.visibility = View.GONE
        statusView.text = when {
            !details.usageAvailable -> "Usage unavailable"
            !details.todayAvailable || !details.weekAvailable ||
                !details.monthAvailable || details.dailyAvailable.any { !it } ->
                "Partial data"
            else -> "Updated"
        }
        val usage = buildString {
            appendLine("Day starts: ${Formatters.exactDateTime(details.todayStartMs)}")
            appendLine("First open: ${firstOpenedText(details)}")
            appendLine("Today: ${formatUsage(details.todayUsageMs, details.todayAvailable)}")
            appendLine("7 days: ${formatUsage(details.weekUsageMs, details.weekAvailable)}")
            appendLine("30 days: ${formatUsage(details.monthUsageMs, details.monthAvailable)}")
            appendLine("Last used: ${Formatters.exactDateTime(details.lastUsedMs)}")
        }
        usageView.text = usage.trimEnd()

        val storage = details.storage
        val nonCacheData = storage?.dataBytes?.let { data ->
            (data - (storage.cacheBytes ?: 0L)).coerceAtLeast(0L)
        }
        val storageText = buildString {
            appendLine("App: ${Formatters.bytes(storage?.appBytes)}")
            appendLine("User data: ${Formatters.bytes(nonCacheData)}")
            appendLine("Cache: ${Formatters.bytes(storage?.cacheBytes)}")
            appendLine("Total: ${Formatters.bytes(storage?.totalBytes)}")
        }
        storageView.text = storageText.trimEnd()
        loadSeries(currentRange)
    }

    private fun selectRange(range: UsageRepository.DetailRange) {
        if (range == currentRange && currentSeries != null) return
        currentRange = range
        updateRangeTabs()
        loadSeries(range)
    }

    private fun updateRangeTabs() {
        todayTab.isSelected = currentRange == UsageRepository.DetailRange.TODAY
        weekTab.isSelected = currentRange == UsageRepository.DetailRange.WEEK
        monthTab.isSelected = currentRange == UsageRepository.DetailRange.MONTH
    }

    private fun loadSeries(range: UsageRepository.DetailRange) {
        val request = ++seriesRequest
        progress.visibility = View.VISIBLE
        executor.execute {
            val series = try {
                repository.loadUsageSeries(packageName, range)
            } catch (_: Throwable) {
                null
            }
            handler.post {
                if (isDestroyed || isFinishing || cancelled.get() || request != seriesRequest) {
                    return@post
                }
                progress.visibility = View.GONE
                if (series != null) {
                    currentSeries = series
                    renderSeries(series)
                } else {
                    rangeStatsView.text = "Usage unavailable"
                }
            }
        }
    }

    private fun renderSeries(series: UsageRepository.UsageSeries) {
        graphTitleView.text = when (currentRange) {
            UsageRepository.DetailRange.TODAY -> "Today by hour"
            UsageRepository.DetailRange.WEEK -> "Last 7 days"
            UsageRepository.DetailRange.MONTH -> "Last 30 days by week"
        }
        val statsAvailable = series.available.any()
        rangeStatsView.text = "Avg ${formatUsage(series.averageMs, statsAvailable)} • " +
            "Max ${formatUsage(series.maxMs, statsAvailable)} • " +
            "Min ${formatUsage(series.minMs, statsAvailable)}"
        graphView.setData(series.values, series.labels, series.available)
    }

    private fun formatUsage(value: Long, available: Boolean): String {
        return if (available) Formatters.usageDuration(value) else "-"
    }

    private fun firstOpenedText(details: UsageRepository.PackageUsageDetails): String {
        return when {
            !details.todayAvailable || !details.firstForegroundAvailable -> "-"
            details.firstForegroundTodayMs != null ->
                Formatters.exactDateTime(details.firstForegroundTodayMs)
            details.todayUsageMs > 0L -> "Before 00:00"
            else -> "Not opened"
        }
    }

    private fun exportReport(format: ReportExporter.Format) {
        val loaded = details
        if (loaded == null) {
            toast("Details are still loading")
            return
        }
        val storage = loaded.storage
        val nonCacheData = storage?.dataBytes?.let { data ->
            (data - (storage.cacheBytes ?: 0L)).coerceAtLeast(0L)
        }
        val app = AppUsage(
            packageName = loaded.packageName,
            label = loaded.label,
            isSystem = false,
            usageTimeMs = loaded.todayUsageMs,
            lastUsedMs = loaded.lastUsedMs,
            storageBytes = storage?.totalBytes,
            appBytes = storage?.appBytes,
            dataBytes = storage?.dataBytes,
            cacheBytes = storage?.cacheBytes,
            usageAvailable = loaded.todayAvailable,
            storageAvailable = storage?.totalBytes != null,
            usageAccessGranted = loaded.usageAvailable,
            usageQuerySucceeded = loaded.todayAvailable
        )
        val content = ReportExporter.Content(
            generatedAt = System.currentTimeMillis(),
            periodLabel = "Today / 7 days / 30 days",
            appCount = 1,
            usageStatusText = if (loaded.usageAvailable) {
                "Usage access on"
            } else {
                "Usage unavailable"
            },
            foregroundTimeText = formatUsage(loaded.todayUsageMs, loaded.todayAvailable),
            ramText = "-",
            deviceStorageText = "-",
            scopeLabel = loaded.label,
            topUsage = listOf(app),
            topStorage = listOf(app),
            detailLines = buildList {
                add("Day starts: ${Formatters.exactDateTime(loaded.todayStartMs)}")
                add("First open: ${firstOpenedText(loaded)}")
                add("Today: ${formatUsage(loaded.todayUsageMs, loaded.todayAvailable)}")
                add("7 days: ${formatUsage(loaded.weekUsageMs, loaded.weekAvailable)}")
                add("30 days: ${formatUsage(loaded.monthUsageMs, loaded.monthAvailable)}")
                add("Last used: ${Formatters.exactDateTime(loaded.lastUsedMs)}")
                add(
                    "Daily: " + loaded.dailyLabels.mapIndexed { index, day ->
                        val value = loaded.dailyUsageMs.getOrElse(index) { 0L }
                        val available = loaded.dailyAvailable.getOrNull(index) != false
                        "$day ${formatUsage(value, available)}"
                    }.joinToString()
                )
                add("App: ${Formatters.bytes(storage?.appBytes)}")
                add("User data: ${Formatters.bytes(nonCacheData)}")
                add("Cache: ${Formatters.bytes(storage?.cacheBytes)}")
                add("Total: ${Formatters.bytes(storage?.totalBytes)}")
                currentSeries?.let { series ->
                    val available = series.available.any()
                    add("View: ${graphTitleView.text}")
                    add(
                        "Avg ${formatUsage(series.averageMs, available)} • " +
                            "Max ${formatUsage(series.maxMs, available)} • " +
                            "Min ${formatUsage(series.minMs, available)}"
                    )
                }
            }
        )
        executor.execute {
            try {
                val file = ReportExporter.create(this, format, content)
                if (format == ReportExporter.Format.PNG) {
                    val path = ReportExporter.savePngToDownloads(this, file)
                    handler.post {
                        toast(if (path != null) "Saved to $path" else "Unable to save PNG")
                    }
                } else {
                    val path = ReportExporter.savePdfToDownloads(this, file)
                    handler.post {
                        toast(if (path != null) "Saved to $path" else "Unable to save PDF")
                    }
                }
            } catch (error: Throwable) {
                handler.post {
                    toast(error.message ?: "Unable to create report")
                }
            }
        }
    }

    private fun openSystemAppInfo() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Throwable) {
            toast("Unable to open App Info")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_LABEL = "label"
    }
}