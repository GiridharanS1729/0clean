package com.zero.clean

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Environment
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: UsageRepository
    private lateinit var adapter: AppAdapter
    private lateinit var iconLoader: AppIconLoader

    private lateinit var ramValue: TextView
    private lateinit var screenTimeValue: TextView
    private lateinit var appsValue: TextView
    private lateinit var usageStatus: TextView
    private lateinit var storageAnalysisText: TextView
    private lateinit var usageAccessButton: ImageButton
    private lateinit var refreshButton: Button
    private lateinit var settingsButton: ImageButton
    private lateinit var selectModeButton: Button
    private lateinit var searchInput: EditText
    private lateinit var sortSpinner: Spinner
    private lateinit var sortDirectionButton: Button
    private lateinit var periodTodayButton: Button
    private lateinit var periodWeekButton: Button
    private lateinit var periodMonthButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var loadingText: TextView
    private lateinit var appList: ListView
    private lateinit var emptyText: TextView
    private lateinit var pdfReportButton: Button
    private lateinit var pngReportButton: Button
    private lateinit var accessibilitySettingsButton: ImageButton
    private lateinit var selectionBar: LinearLayout
    private lateinit var selectionText: TextView
    private lateinit var selectAllButton: Button
    private lateinit var stopSelectedButton: Button
    private lateinit var cacheSelectedButton: Button
    private lateinit var doneSelectionButton: Button

    private val allApps = mutableListOf<AppUsage>()
    private var filteredApps: List<AppUsage> = emptyList()
    private var period = UsagePeriod.TODAY
    private var sortField = SortField.STORAGE
    private var sortDirection = SortDirection.DESC
    private var searchQuery = ""

    private var metadataLoading = false
    private var usageLoading = false
    private var usageRequestGeneration = 0
    private var pendingRefresh: Boolean? = null
    private var metadataDurationMs = 0L
    private var usageDurationMs = 0L
    private var usageAccessGranted = false
    private var usageDataAvailable = false
    private var analyticsStale = false
    private var storageAvailable = false
    private var usageDialogShown = false
    private var refreshOnResume = false
    private var selectionMode = false
    private var batchRunning = false
    private val maintenancePackages = mutableSetOf<String>()
    private val storageBaseline = mutableMapOf<String, StorageBaseline>()
    private var storageAnalysisPending = false
    private var deviceStorageText = "-"

    private data class StorageBaseline(
        val totalBytes: Long?,
        val cacheBytes: Long?
    )
    private val cancelled = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentTaskId = taskId
        setContentView(R.layout.activity_main)
        SystemInsets.apply(this)
        try {
            startService(Intent(this, TaskRemovalService::class.java))
        } catch (_: Throwable) {
            // Android can block background service starts; onResume retries.
        }

        repository = UsageRepository(this)
        iconLoader = AppIconLoader(this)
        adapter = AppAdapter(
            this,
            layoutInflater,
            iconLoader,
            onStopClick = { app -> startStop(app) },
            onCacheClick = { app -> confirmClearCache(app) },
            onRowClick = { app ->
                if (selectionMode) {
                    adapter.toggle(app.packageName)
                    updateSelectionUi()
                } else {
                    showAppDetails(app)
                }
            }
        )

        ramValue = findViewById(R.id.ramValue)
        screenTimeValue = findViewById(R.id.screenTimeValue)
        appsValue = findViewById(R.id.appsValue)
        usageStatus = findViewById(R.id.usageStatus)
        storageAnalysisText = findViewById(R.id.storageAnalysisText)
        refreshButton = findViewById(R.id.refreshButton)
        settingsButton = findViewById(R.id.settingsButton)
        selectModeButton = findViewById(R.id.selectModeButton)
        searchInput = findViewById(R.id.searchInput)
        sortSpinner = findViewById(R.id.sortSpinner)
        sortDirectionButton = findViewById(R.id.sortDirectionButton)
        periodTodayButton = findViewById(R.id.periodTodayButton)
        periodWeekButton = findViewById(R.id.periodWeekButton)
        periodMonthButton = findViewById(R.id.periodMonthButton)
        progressBar = findViewById(R.id.progressBar)
        loadingText = findViewById(R.id.loadingText)
        appList = findViewById(R.id.appList)
        emptyText = findViewById(R.id.emptyText)
        pdfReportButton = findViewById(R.id.pdfReportButton)
        pngReportButton = findViewById(R.id.pngReportButton)
        accessibilitySettingsButton = findViewById(R.id.accessibilitySettingsButton)
        usageAccessButton = findViewById(R.id.usageAccessButton)
        selectionBar = findViewById(R.id.selectionBar)
        selectionText = findViewById(R.id.selectionText)
        selectionText.setOnClickListener { showSelectedApps() }
        selectAllButton = findViewById(R.id.selectAllButton)
        stopSelectedButton = findViewById(R.id.stopSelectedButton)
        cacheSelectedButton = findViewById(R.id.cacheSelectedButton)
        doneSelectionButton = findViewById(R.id.doneSelectionButton)

        appList.adapter = adapter
        appList.emptyView = emptyText
        appList.setOnItemLongClickListener { _, _, position, _ ->
            val app = adapter.getItem(position) ?: return@setOnItemLongClickListener true
            if (!selectionMode) {
                enterSelectionMode()
                adapter.toggle(app.packageName)
                updateSelectionUi()
            } else {
                showAppDetails(app)
            }
            true
        }

        setupSortControls()
        setupSearch()
        setupButtons()
        updatePeriodButtons()
        updateUsageAccessUi()
        loadAppsMetadata()

        mainHandler.postDelayed({
            if (!isDestroyed && !isFinishing && !usageAccessGranted && !usageDialogShown) {
                showUsageAccessDialog()
            }
        }, 600)
    }

    override fun onResume() {
        super.onResume()
        try {
            startService(Intent(this, TaskRemovalService::class.java))
        } catch (_: Throwable) {
            // Android can refuse a background start; onCreate already starts it.
        }
        if (!::repository.isInitialized) return
        val granted = repository.hasUsageAccess()
        if (refreshOnResume) {
            refreshOnResume = false
            if (granted && allApps.isNotEmpty()) {
                usageAccessGranted = true
                updateUsageAccessUi()
                scheduleMaintenanceRefresh()
                return
            }
        }
        if (granted == usageAccessGranted) return

        usageAccessGranted = granted
        updateUsageAccessUi()
        if (granted) {
            if (allApps.isNotEmpty() && !metadataLoading) {
                refreshUsage()
            }
        } else {
            maintenancePackages.clear()
            clearUsageData()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::repository.isInitialized) {
            updateUsageAccessUi()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selectionMode) {
            exitSelectionMode()
            return
        }
        super.onBackPressed()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::iconLoader.isInitialized && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            iconLoader.clear()
        }
        if (::repository.isInitialized && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            repository.clearTransientCaches()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            MaintenanceAccessibilityService.disableIfRunning()
        }
        if (currentTaskId == taskId) {
            currentTaskId = -1
        }
        if (batchRunning) {
            MaintenanceAccessibilityService.cancelBatch(returnToApp = false)
        }
        cancelled.set(true)
        mainHandler.removeCallbacksAndMessages(null)
        iconLoader.shutdown()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun setupSortControls() {
        val labels = SortField.values().map { it.label }
        val sortAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        sortAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sortSpinner.adapter = sortAdapter
        sortSpinner.setSelection(sortField.ordinal)
        sortSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                sortField = SortField.values()[position]
                        updateSortDirectionButton()
                applyView()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        updateSortDirectionButton()
        sortDirectionButton.setOnClickListener {
            sortDirection = sortDirection.toggled()
                updateSortDirectionButton()
            applyView()
        }
    }

    private fun setupSearch() {
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                        applyView()
            }
        })
    }

    private fun setupButtons() {
        selectModeButton.setOnClickListener {
            if (selectionMode) exitSelectionMode() else enterSelectionMode()
        }
        selectAllButton.setOnClickListener { toggleSelectAll() }
        doneSelectionButton.setOnClickListener { exitSelectionMode() }
        stopSelectedButton.setOnClickListener { startBatch(MaintenanceAccessibilityService.Action.FORCE_STOP_ONLY) }
        cacheSelectedButton.setOnClickListener { startBatch(MaintenanceAccessibilityService.Action.CLEAR_CACHE) }
        usageAccessButton.setOnClickListener {
            toast("Turn off Usage access for 0clean in Settings")
            openUsageAccessSettings()
        }
        accessibilitySettingsButton.setOnClickListener {
            openAccessibilitySettings()
        }
        refreshButton.setOnClickListener {
            repository.invalidateCache()
            loadAppsMetadata()
        }
        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        periodTodayButton.setOnClickListener { setPeriod(UsagePeriod.TODAY) }
        periodWeekButton.setOnClickListener { setPeriod(UsagePeriod.WEEK) }
        periodMonthButton.setOnClickListener { setPeriod(UsagePeriod.MONTH) }
        pdfReportButton.setOnClickListener {
            exportFromButton(ReportExporter.Format.PDF)
        }
        pngReportButton.setOnClickListener {
            exportFromButton(ReportExporter.Format.PNG)
        }
    }

    private fun exportFromButton(format: ReportExporter.Format) {
        val selected = selectedApps()
        if (selected.isNotEmpty()) {
            shareReport(
                format,
                "Selected ${selected.size} apps",
                AppSorter.sort(selected, sortField, sortDirection)
            )
        } else {
            showReportScopeDialog(format)
        }
    }

    private fun setPeriod(newPeriod: UsagePeriod) {
        if (period == newPeriod) return
        period = newPeriod
        updatePeriodButtons()
        if (usageAccessGranted) {
            refreshUsage()
        } else {
            applyView()
        }
    }

    private fun enterSelectionMode() {
        if (batchRunning) return
        selectionMode = true
        adapter.selectionMode = true
        selectionBar.visibility = View.VISIBLE
        selectModeButton.text = "Done"
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun exitSelectionMode() {
        if (batchRunning) {
            toast("Batch is running")
            return
        }
        selectionMode = false
        adapter.selectionMode = false
        adapter.clearSelection()
        selectionBar.visibility = View.GONE
        selectModeButton.text = "Select"
        updateSelectionUi()
    }

    private fun toggleSelectAll() {
        val filteredPackages = filteredApps.map { it.packageName }.toSet()
        if (filteredPackages.isEmpty()) return
        val selected = adapter.selectedPackageNames()
        if (filteredPackages.all { it in selected }) {
            adapter.deselect(filteredPackages)
        } else {
            adapter.selectAll(filteredPackages)
        }
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        val count = adapter.selectionCount()
        val selected = selectedApps().sortedByDescending { it.storageBytes ?: -1L }
        selectionText.text = if (selected.isEmpty()) {
            "0 selected"
        } else {
            val total = selected.sumOf { it.storageBytes ?: 0L }
            selected.joinToString(", ") { app ->
                "${app.label} ${Formatters.bytes(app.storageBytes)}"
            } + " • Total ${Formatters.bytes(total)}"
        }
        val filteredPackages = filteredApps.map { it.packageName }.toSet()
        val selectedFiltered = adapter.selectedPackageNames().count { it in filteredPackages }
        selectAllButton.text = if (
            filteredPackages.isNotEmpty() && selectedFiltered == filteredPackages.size
        ) {
            "Clear"
        } else {
            "Select all"
        }
        stopSelectedButton.isEnabled = count > 0 && !batchRunning
        cacheSelectedButton.isEnabled = count > 0 && !batchRunning
        doneSelectionButton.isEnabled = !batchRunning
    }

    private fun updatePeriodButtons() {
        periodTodayButton.isSelected = period == UsagePeriod.TODAY
        periodWeekButton.isSelected = period == UsagePeriod.WEEK
        periodMonthButton.isSelected = period == UsagePeriod.MONTH
    }

    private fun updateSortDirectionButton() {
        sortDirectionButton.text = when {
            sortField == SortField.NAME && sortDirection == SortDirection.ASC -> "A-Z"
            sortField == SortField.NAME -> "Z-A"
            sortField == SortField.LAST_USED && sortDirection == SortDirection.DESC -> "Recent"
            sortField == SortField.LAST_USED -> "Oldest"
            sortDirection == SortDirection.DESC -> "High"
            else -> "Low"
        }
    }

    private fun loadAppsMetadata() {
        if (metadataLoading) return
        metadataLoading = true
        allApps.clear()
        adapter.replace(emptyList())
        updateLoadingUi()
        val start = SystemClock.elapsedRealtime()

        executor.execute {
            try {
                repository.userAppsChunked(APP_CHUNK_SIZE) { chunk, loaded, total ->
                    val accessAtStart = usageAccessGranted
                    val chunkApps = chunk.map { app ->
                        AppUsage(
                            packageName = app.packageName,
                            label = app.label,
                            isSystem = app.isSystem,
                            usageAvailable = accessAtStart
                        )
                    }
                    postIfAlive {
                        if (!metadataLoading) return@postIfAlive
                        allApps.addAll(chunkApps)
                        appsValue.text = allApps.size.toString()
                        if (loaded == total) {
                            applyView()
                        }
                        val elapsed = SystemClock.elapsedRealtime() - start
                        loadingText.text = "Loading apps… $loaded/$total • " +
                            Formatters.duration(elapsed)
                        progressBar.isIndeterminate = false
                        progressBar.max = total.coerceAtLeast(1)
                        progressBar.progress = loaded
                        progressBar.visibility = View.VISIBLE
                    }
                }
                postIfAlive {
                    metadataDurationMs = SystemClock.elapsedRealtime() - start
                    metadataLoading = false
                    allApps.sortBy { it.label.lowercase(Locale.US) }
                    usageAccessGranted = repository.hasUsageAccess()
                    updateUsageAccessUi()
                    applyView()
                    if (usageAccessGranted) {
                        refreshUsage()
                    } else {
                        updateLoadingUi()
                    }
                }
            } catch (error: Throwable) {
                postIfAlive {
                    metadataLoading = false
                    updateLoadingUi()
                    toast(error.message ?: "Unable to load apps")
                }
            }
        }
    }

    private fun captureStorageBaseline(packageNames: Collection<String>) {
        for (packageName in packageNames) {
            val app = allApps.firstOrNull { it.packageName == packageName }
            storageBaseline[packageName] = StorageBaseline(
                totalBytes = app?.storageBytes,
                cacheBytes = app?.cacheBytes
            )
        }
        if (packageNames.isNotEmpty()) {
            storageAnalysisPending = true
            storageAnalysisText.text = "Storage analysis pending…"
        }
    }

    private fun scheduleMaintenanceRefresh() {
        val packages = maintenancePackages.toSet()
        maintenancePackages.clear()
        if (packages.isEmpty()) return
        mainHandler.post {
            if (!isDestroyed && !isFinishing) {
                refreshStorageFor(packages)
            }
        }
        mainHandler.postDelayed({
            if (!isDestroyed && !isFinishing) {
                refreshStorageFor(packages)
            }
        }, MAINTENANCE_REFRESH_DELAY_MS)
        mainHandler.postDelayed({
            if (!isDestroyed && !isFinishing) {
                refreshStorageFor(packages)
            }
        }, MAINTENANCE_REFRESH_SECOND_DELAY_MS)
    }

    private fun refreshStorageFor(packageNames: Set<String>) {
        val baseline = packageNames.mapNotNull { packageName ->
            storageBaseline[packageName]?.let { packageName to it }
        }.toMap()
        executor.execute {
            try {
                val fresh = repository.refreshStorageFor(
                    packageNames,
                    isCancelled = { cancelled.get() }
                )
                postIfAlive {
                    var changed = false
                    for ((packageName, stats) in fresh) {
                        val index = allApps.indexOfFirst { it.packageName == packageName }
                        if (index >= 0) {
                            allApps[index] = allApps[index].copy(
                                storageBytes = stats.totalBytes,
                                appBytes = stats.appBytes,
                                dataBytes = stats.dataBytes,
                                cacheBytes = stats.cacheBytes,
                                storageAvailable = stats.totalBytes != null
                            )
                            changed = true
                        }
                    }
                    refreshDeviceStorage()
                    val analysis = analyzeStorage(baseline, fresh)
                    if (analysis != null) {
                        storageAnalysisText.text = analysis
                        toast(analysis)
                    } else if (!storageAnalysisPending) {
                        storageAnalysisText.text = "Storage: $deviceStorageText"
                    }
                    if (changed) {
                        applyView()
                    }
                }
            } catch (_: java.util.concurrent.CancellationException) {
                // Activity is closing.
            } catch (error: Throwable) {
                postIfAlive {
                    storageAnalysisText.text = "Storage refresh failed"
                    toast(error.message ?: "Storage refresh failed")
                }
            }
        }
    }

    private fun analyzeStorage(
        baseline: Map<String, StorageBaseline>,
        fresh: Map<String, StorageStats>
    ): String? {
        if (baseline.isEmpty()) return null
        var cacheFreed = 0L
        var totalFreed = 0L
        var known = false
        for ((packageName, before) in baseline) {
            val after = fresh[packageName] ?: continue
            if (before.cacheBytes != null && after.cacheBytes != null) {
                cacheFreed += before.cacheBytes - after.cacheBytes
                known = true
            }
            val beforeTotal = before.totalBytes
            val afterTotal = after.totalBytes
            if (beforeTotal != null && afterTotal != null) {
                totalFreed += beforeTotal - afterTotal
                known = true
            }
        }
        storageBaseline.keys.removeAll(baseline.keys)
        storageAnalysisPending = false
        if (!known) return "Storage updated"
        val freed = maxOf(cacheFreed, totalFreed).coerceAtLeast(0L)
        return if (freed > 0L) {
            "Freed ${Formatters.bytes(freed)} • $deviceStorageText"
        } else {
            "Storage updated • $deviceStorageText"
        }
    }

    private fun refreshDeviceStorage() {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        val free = stat.availableBlocksLong * stat.blockSizeLong
        val total = stat.blockCountLong * stat.blockSizeLong
        deviceStorageText = "${Formatters.bytes(free)} free of ${Formatters.bytes(total)}"
        if (!storageAnalysisPending) {
            storageAnalysisText.text = "Storage: $deviceStorageText"
        }
    }

    private fun refreshUsage(forceStorageRefresh: Boolean = false) {
        if (usageLoading || metadataLoading) {
            pendingRefresh = (pendingRefresh ?: false) || forceStorageRefresh
            return
        }
        if (!repository.hasUsageAccess()) {
            usageAccessGranted = false
            updateUsageAccessUi()
            showUsageAccessDialog()
            return
        }

        val requestedPeriod = period
        val generation = ++usageRequestGeneration
        val forceStorage = forceStorageRefresh || (pendingRefresh == true)
        pendingRefresh = null
        usageLoading = true
        updateLoadingUi()
        val start = SystemClock.elapsedRealtime()
        executor.execute {
            try {
                val snapshot = repository.loadSnapshot(
                    period = requestedPeriod,
                    forceStorageRefresh = forceStorage,
                    isCancelled = { cancelled.get() || generation != usageRequestGeneration }
                ) { loaded, total ->
                    postIfAlive {
                        loadingText.text = "Reading storage… $loaded/$total"
                        progressBar.isIndeterminate = false
                        progressBar.max = total.coerceAtLeast(1)
                        progressBar.progress = loaded
                        progressBar.visibility = View.VISIBLE
                    }
                }
                postIfAlive {
                    if (generation != usageRequestGeneration) return@postIfAlive
                    usageDurationMs = SystemClock.elapsedRealtime() - start
                    usageLoading = false
                    val pending = pendingRefresh
                    pendingRefresh = null
                    if (pending != null) {
                        refreshUsage(forceStorageRefresh = pending)
                        return@postIfAlive
                    }
                    usageAccessGranted = true
                    usageDataAvailable = snapshot.usageAvailable
                    analyticsStale = false
                    storageAvailable = snapshot.storageAvailable
                    allApps.clear()
                    allApps.addAll(snapshot.apps)
                    updateDashboard(snapshot)
                    updateUsageAccessUi()
                    applyView()
                    updateLoadingUi()
                }
            } catch (error: Throwable) {
                postIfAlive {
                    if (generation != usageRequestGeneration) return@postIfAlive
                    usageLoading = false
                    val pending = pendingRefresh
                    pendingRefresh = null
                    if (pending != null) {
                        refreshUsage(forceStorageRefresh = pending)
                        return@postIfAlive
                    }
                    if (error is java.util.concurrent.CancellationException) {
                        updateLoadingUi()
                    } else {
                        analyticsStale = true
                        updateLoadingUi()
                        toast(error.message ?: "Unable to read usage analytics")
                    }
                }
            }
        }
    }

    private fun applyView() {
        val query = searchQuery.trim().lowercase(Locale.US)
        val filtered = allApps.filter { app ->
            query.isEmpty() ||
                app.label.lowercase(Locale.US).contains(query) ||
                app.packageName.lowercase(Locale.US).contains(query)
        }
        filteredApps = AppSorter.sort(filtered, sortField, sortDirection)
        appsValue.text = allApps.size.toString()
        adapter.retainSelection(allApps.mapTo(mutableSetOf()) { it.packageName })
        renderPage()
    }

    private fun renderPage() {
        adapter.replace(filteredApps)
        emptyText.visibility =
            if (filteredApps.isEmpty() && !metadataLoading) View.VISIBLE else View.GONE
        updateSelectionUi()
    }

    private fun updateDashboard(snapshot: DeviceSnapshot) {
        ramValue.text = "${Formatters.bytes(snapshot.availableRamBytes)} / " +
            Formatters.bytes(snapshot.totalRamBytes)
        screenTimeValue.text = if (snapshot.usageAvailable) {
            Formatters.usageDuration(snapshot.apps.sumOf { it.usageTimeMs })
        } else {
            "-"
        }
        appsValue.text = snapshot.apps.size.toString()
        deviceStorageText = "${Formatters.bytes(snapshot.availableStorageBytes)} free of " +
            Formatters.bytes(snapshot.totalStorageBytes)
        if (!storageAnalysisPending) {
            storageAnalysisText.text = "Storage: $deviceStorageText"
        }
    }

    private fun updateUsageAccessUi() {
        val usageText = if (usageAccessGranted) "Usage access on" else "Usage access off"
        val accessibilityText = if (MaintenanceAccessibilityService.isEnabled(this)) {
            "Accessibility on"
        } else {
            "Accessibility off"
        }
        usageStatus.text = "$usageText • $accessibilityText"
        usageAccessButton.isSelected = usageAccessGranted
        usageAccessButton.contentDescription = if (usageAccessGranted) {
            "Usage access settings (on)"
        } else {
            "Usage access settings (off)"
        }
        val accessibilityOn = MaintenanceAccessibilityService.isEnabled(this)
        accessibilitySettingsButton.isSelected = accessibilityOn
        accessibilitySettingsButton.contentDescription = if (accessibilityOn) {
            "Accessibility settings (on)"
        } else {
            "Accessibility settings (off)"
        }
    }

    private fun updateLoadingUi() {
        when {
            metadataLoading -> {
                loadingText.text = "Loading app chunks…"
                progressBar.isIndeterminate = false
                progressBar.visibility = View.VISIBLE
            }
            usageLoading -> {
                loadingText.text = "Reading usage and storage…"
                progressBar.isIndeterminate = true
                progressBar.visibility = View.VISIBLE
            }
            else -> {
                val base = if (usageAccessGranted) {
                    "Apps loaded in ${Formatters.duration(metadataDurationMs)}" +
                        " • analytics ${Formatters.duration(usageDurationMs)}" +
                        " • $deviceStorageText"
                } else {
                    "Apps loaded in ${Formatters.duration(metadataDurationMs)}" +
                        " • grant usage access for analytics"
                }
                loadingText.text = if (analyticsStale) "$base • refresh failed" else base
                progressBar.visibility = View.GONE
            }
        }
        refreshButton.isEnabled = !metadataLoading && !usageLoading
        val canShare = allApps.isNotEmpty() && !analyticsStale &&
            !metadataLoading && !usageLoading &&
            usageAccessGranted && usageDataAvailable
        pdfReportButton.isEnabled = canShare
        pngReportButton.isEnabled = canShare
    }

    private fun clearUsageData() {
        for (index in allApps.indices) {
            allApps[index] = allApps[index].copy(
                usageTimeMs = 0L,
                lastUsedMs = 0L,
                storageBytes = null,
                appBytes = null,
                dataBytes = null,
                cacheBytes = null,
                usageAvailable = false,
                storageAvailable = false
            )
        }
        storageAvailable = false
        usageDataAvailable = false
        analyticsStale = false
        usageDurationMs = 0L
        deviceStorageText = "-"
        screenTimeValue.text = "-"
        ramValue.text = "-"
        updateUsageAccessUi()
        applyView()
        updateLoadingUi()
    }

    private fun showUsageAccessDialog() {
        if (isDestroyed || isFinishing) return
        usageDialogShown = true
        AlertDialog.Builder(this)
            .setTitle("Allow usage access?")
            .setMessage(
                "0clean uses Android's Usage Access to show per-app screen time, " +
                    "last-used time, and app/data/cache sizes. It does not read messages " +
                    "or personal content. You can turn this off at any time in Settings."
            )
            .setNegativeButton("Not now", null)
            .setPositiveButton("Open settings") { _, _ -> openUsageAccessSettings() }
            .show()
    }

    private fun openUsageAccessSettings() {
        usageDialogShown = true
        val packageIntent = Intent(
            Settings.ACTION_USAGE_ACCESS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        if (startSystemActivity(packageIntent)) return
        if (startSystemActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) return
        toast("Unable to open usage access settings")
    }

    private fun selectedApps(): List<AppUsage> {
        val selected = adapter.selectedPackageNames()
        return allApps.filter { it.packageName in selected }
    }

    private fun showSelectedApps() {
        val selected = selectedApps().sortedByDescending { it.storageBytes ?: -1L }
        if (selected.isEmpty()) return
        val total = selected.sumOf { it.storageBytes ?: 0L }
        val lines = selected.joinToString("\n") { app ->
            "${app.label} - ${Formatters.bytes(app.storageBytes)}"
        }
        AlertDialog.Builder(this)
            .setTitle("${selected.size} selected • ${Formatters.bytes(total)}")
            .setMessage(lines)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun startBatch(action: MaintenanceAccessibilityService.Action) {
        if (batchRunning) return
        val selected = selectedApps()
        if (selected.isEmpty()) {
            toast("Select at least one app")
            return
        }
        if (!ensureAccessibilityReady()) return
        val duplicateNames = selected.groupBy { it.label.trim().lowercase(Locale.US) }
            .filter { it.value.size > 1 }
            .keys
        if (duplicateNames.isNotEmpty()) {
            toast("Duplicate app names: ${duplicateNames.joinToString()}")
            return
        }

        val title = if (action == MaintenanceAccessibilityService.Action.CLEAR_CACHE) {
            "Clear cache for ${selected.size} app(s)?"
        } else {
            "Stop ${selected.size} app(s)?"
        }
        val message = buildString {
            selected.take(8).forEach { appendLine("• ${it.label}") }
            if (selected.size > 8) appendLine("• …and ${selected.size - 8} more")
            appendLine()
            if (action == MaintenanceAccessibilityService.Action.CLEAR_CACHE) {
                append("Only temporary cache will be cleared. App data is not touched.")
            } else {
                append("Apps will be force-stopped. This may release RAM/CPU, but apps can restart.")
            }
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                if (action == MaintenanceAccessibilityService.Action.CLEAR_CACHE) {
                    "Clear cache"
                } else {
                    "Stop"
                }
            ) { _, _ -> performBatch(action, selected) }
            .show()
    }

    private fun performBatch(
        action: MaintenanceAccessibilityService.Action,
        selected: List<AppUsage>
    ) {
        batchRunning = true
        val packages = selected.map { it.packageName }
        captureStorageBaseline(packages)
        maintenancePackages.addAll(packages)
        refreshOnResume = true
        updateSelectionUi()
        val knownLabels = allApps.map { it.label.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val targets = selected.map { app ->
            MaintenanceAccessibilityService.BatchTarget(app.packageName, app.label)
        }
        MaintenanceAccessibilityService.requestBatch(
            action = action,
            targets = targets,
            knownLabels = knownLabels,
            knownLabelsLower = knownLabels.map { it.lowercase() }.toSet(),
            listener = batchListener
        )
    }

    private val batchListener = object : MaintenanceAccessibilityService.BatchListener {
        override fun onBatchProgress(
            completed: Int,
            total: Int,
            label: String,
            action: MaintenanceAccessibilityService.Action
        ) {
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                val verb = if (action == MaintenanceAccessibilityService.Action.CLEAR_CACHE) {
                    "Clearing cache"
                } else {
                    "Stopping"
                }
                selectionText.text = "$verb ${completed + 1}/$total: $label"
            }
        }

        override fun onBatchFinished(
            results: List<MaintenanceAccessibilityService.BatchResult>
        ) {
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                batchRunning = false
                if (results.isEmpty()) {
                    toast("Unable to start batch")
                    updateSelectionUi()
                    return@post
                }
                val succeeded = results.count { it.success }
                val failed = results.filter { !it.success }
                val summary = buildString {
                    append("Succeeded: ").append(succeeded).append('\n')
                    append("Failed or skipped: ").append(failed.size).append('\n')
                    append("Storage is updating…")
                    if (failed.isNotEmpty()) {
                        append("\n\n")
                        failed.take(6).forEach { result ->
                            append("• ").append(result.label).append(": ")
                                .append(result.message).append('\n')
                        }
                        if (failed.size > 6) {
                            append("• …and ").append(failed.size - 6).append(" more")
                        }
                    }
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Batch complete")
                    .setMessage(summary)
                    .setPositiveButton("OK", null)
                    .show()
                exitSelectionMode()
            }
        }
    }

    private fun startStop(app: AppUsage) {
        startAccessibilityAction(
            app,
            MaintenanceAccessibilityService.Action.FORCE_STOP_OR_CACHE
        )
    }

    private fun confirmClearCache(app: AppUsage) {
        AlertDialog.Builder(this)
            .setTitle("Clear ${app.label} cache?")
            .setMessage(
                "0clean will open App Info and tap Clear cache only. " +
                    "It will never tap Clear storage or Clear data."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear cache") { _, _ ->
                startAccessibilityAction(
                    app,
                    MaintenanceAccessibilityService.Action.CLEAR_CACHE
                )
            }
            .show()
    }

    private fun startAccessibilityAction(
        app: AppUsage,
        action: MaintenanceAccessibilityService.Action
    ) {
        if (!ensureAccessibilityReady()) return
        val duplicateLabels = allApps.count { other ->
            other.label.trim().equals(app.label.trim(), ignoreCase = true)
        }
        if (duplicateLabels > 1) {
            toast("Stop/Cache is unavailable for apps with duplicate names")
            return
        }
        val knownLabels = allApps.map { it.label.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        MaintenanceAccessibilityService.request(
            MaintenanceAccessibilityService.Job(
                packageName = app.packageName,
                label = app.label,
                action = action,
                knownLabels = knownLabels,
                knownLabelsLower = knownLabels.map { it.lowercase() }.toSet()
            )
        )
        maintenancePackages.add(app.packageName)
        if (action == MaintenanceAccessibilityService.Action.CLEAR_CACHE ||
            action == MaintenanceAccessibilityService.Action.FORCE_STOP_OR_CACHE
        ) {
            captureStorageBaseline(listOf(app.packageName))
        }
        refreshOnResume = true
        if (!openAppDetails(app)) {
            maintenancePackages.remove(app.packageName)
            MaintenanceAccessibilityService.cancelPending()
            refreshOnResume = false
            return
        }
        toast("Opening App Info…")
    }

    private fun ensureAccessibilityReady(): Boolean {
        if (!MaintenanceAccessibilityService.isEnabled(this)) {
            showAccessibilitySetup()
            return false
        }
        if (!MaintenanceAccessibilityService.isConnected()) {
            toast("Accessibility isn't connected. Turn 0clean off and on.")
            openAccessibilitySettings()
            return false
        }
        return true
    }

    private fun showAccessibilitySetup() {
        AlertDialog.Builder(this)
            .setTitle("Enable Accessibility")
            .setMessage(
                "Open Installed apps → 0clean and turn it on to use Stop and Cache. " +
                    "It turns off only when you quit 0clean and never clears app data."
            )
            .setPositiveButton("Open") { _, _ -> openAccessibilitySettings() }
            .setNeutralButton("App info") { _, _ -> openOwnAppInfo() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openOwnAppInfo() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        if (!startSystemActivity(intent)) {
            toast("Unable to open 0clean App Info")
        }
    }

    private fun showAppDetails(app: AppUsage) {
        val intent = Intent(this, AppDetailsActivity::class.java).apply {
            putExtra(AppDetailsActivity.EXTRA_PACKAGE, app.packageName)
            putExtra(AppDetailsActivity.EXTRA_LABEL, app.label)
        }
        startActivity(intent)
    }

    private fun openAppDetails(app: AppUsage): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${app.packageName}")
        )
        if (!startSystemActivity(intent)) {
            toast("Unable to open App Info")
            return false
        }
        return true
    }

    private fun startSystemActivity(intent: Intent): Boolean {
        val launched = try {
            val resolved = if (Build.VERSION.SDK_INT >= 33) {
                packageManager.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(
                        PackageManager.MATCH_DEFAULT_ONLY.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(
                    intent,
                    PackageManager.MATCH_DEFAULT_ONLY
                )
            }
            val activityInfo = resolved?.activityInfo
            val isSystem = activityInfo != null &&
                (activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (activityInfo == null || !isSystem) {
                false
            } else {
                intent.setClassName(activityInfo.packageName, activityInfo.name)
                startActivity(intent)
                true
            }
        } catch (_: Throwable) {
            false
        }
        return launched
    }

    private fun showReportScopeDialog(format: ReportExporter.Format) {
        if (allApps.isEmpty()) {
            toast("No app data to share")
            return
        }
        val options = mutableListOf("Top 10", "Top 25", "Top N…", "All apps")
        val selectedCount = adapter.selectionCount()
        if (selectedCount > 0) {
            options.add("Selected apps ($selectedCount)")
        }
        AlertDialog.Builder(this)
            .setTitle("Report scope")
            .setItems(options.toTypedArray()) { _, which ->
                val choice = options[which]
                when {
                    choice == "Top 10" -> shareReport(
                        format,
                        "Top 10 apps",
                        topUsageApps().take(10)
                    )
                    choice == "Top 25" -> shareReport(
                        format,
                        "Top 25 apps",
                        topUsageApps().take(25)
                    )
                    choice == "Top N…" -> promptTopN(format)
                    choice == "All apps" -> shareReport(
                        format,
                        "All ${allApps.size} apps",
                        appsInCurrentOrder()
                    )
                    choice.startsWith("Selected apps") -> {
                        val selected = selectedApps()
                        shareReport(
                            format,
                            "Selected ${selected.size} apps",
                            AppSorter.sort(selected, sortField, sortDirection)
                        )
                    }
                }
            }
            .show()
    }

    private fun promptTopN(format: ReportExporter.Format) {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("10")
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("How many apps?")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val count = input.text.toString().toIntOrNull()
                    ?.coerceIn(1, allApps.size) ?: 10
                shareReport(format, "Top $count apps", topUsageApps().take(count))
            }
            .show()
    }

    private fun appsInCurrentOrder(): List<AppUsage> {
        return AppSorter.sort(allApps, sortField, sortDirection)
    }

    private fun topUsageApps(): List<AppUsage> {
        return AppSorter.sort(allApps, SortField.USAGE, SortDirection.DESC)
    }

    private fun shareReport(
        format: ReportExporter.Format,
        scopeLabel: String,
        apps: List<AppUsage>
    ) {
        if (apps.isEmpty()) {
            toast("No app data to share")
            return
        }
        if (analyticsStale) {
            toast("Refresh analytics before sharing")
            return
        }
        if (usageLoading || metadataLoading) {
            toast("Wait for analytics to finish loading")
            return
        }
        if (!usageAccessGranted || !usageDataAvailable) {
            toast("Usage analytics are unavailable")
            return
        }
        val effectiveScope = scopeLabel
        val usageStatusText = if (usageAccessGranted) "Usage access on" else "Usage access off"
        val content = ReportExporter.Content(
            generatedAt = System.currentTimeMillis(),
            periodLabel = period.label,
            appCount = apps.size,
            scopeLabel = effectiveScope,
            usageStatusText = usageStatusText,
            foregroundTimeText = Formatters.usageDuration(
                apps.sumOf { it.usageTimeMs }
            ),
            ramText = ramValue.text.toString(),
            deviceStorageText = deviceStorageText,
            topUsage = AppSorter.sort(
                apps,
                SortField.USAGE,
                SortDirection.DESC
            ),
            topStorage = AppSorter.sort(
                apps,
                SortField.STORAGE,
                SortDirection.DESC
            )
        )
        executor.execute {
            try {
                if (format == ReportExporter.Format.PNG) {
                    val pages = ReportExporter.createPngPages(this, content)
                    val paths = pages.mapNotNull { page ->
                        ReportExporter.savePngToDownloads(this, page)
                    }
                    postIfAlive {
                        when {
                            paths.isEmpty() -> toast("Unable to save PNG")
                            paths.size < pages.size ->
                                toast("Saved ${paths.size}/${pages.size} pages; some failed")
                            pages.size > 1 ->
                                toast("Saved ${pages.size} PNG pages to Download/0clean")
                            else -> toast("Saved to ${paths.first()}")
                        }
                    }
                } else {
                    val file = ReportExporter.create(this, format, content)
                    val uri = Uri.parse(
                        "content://${ReportExporter.AUTHORITY}/${file.name}"
                    )
                    postIfAlive { shareReportFile(uri, format) }
                }
            } catch (error: Throwable) {
                postIfAlive {
                    toast(error.message ?: "Unable to create report")
                }
            }
        }
    }

    private fun shareReportFile(uri: Uri, format: ReportExporter.Format) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, "0clean report", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share 0clean report"))
    }

    private fun openAccessibilitySettings() {
        if (MaintenanceAccessibilityService.openOwnAccessibilitySettings(this)) {
            toast("Open Installed apps → 0clean")
        } else {
            toast("Unable to open Accessibility settings")
        }
    }

    private fun postIfAlive(block: () -> Unit) {
        mainHandler.post {
            if (!isDestroyed && !isFinishing && !cancelled.get()) {
                block()
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val APP_CHUNK_SIZE = 25
        private const val MAINTENANCE_REFRESH_DELAY_MS = 1_000L
        private const val MAINTENANCE_REFRESH_SECOND_DELAY_MS = 3_500L

        @Volatile
        var currentTaskId: Int = -1
    }
}