package com.zero.clean

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class MaintenanceAccessibilityService : AccessibilityService() {

    enum class Action {
        FORCE_STOP_OR_CACHE,
        FORCE_STOP_ONLY,
        CLEAR_CACHE
    }

    data class BatchTarget(val packageName: String, val label: String)

    data class BatchResult(
        val packageName: String,
        val label: String,
        val action: Action,
        val success: Boolean,
        val message: String
    )

    interface BatchListener {
        fun onBatchProgress(completed: Int, total: Int, label: String, action: Action)
        fun onBatchFinished(results: List<BatchResult>)
    }

    data class Job(
        val packageName: String,
        val label: String,
        val action: Action,
        val id: Long = System.nanoTime(),
        val requestedAt: Long = SystemClock.elapsedRealtime(),
        val knownLabels: Set<String> = emptySet(),
        val knownLabelsLower: Set<String> = emptySet()
    )

    private val handler = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var step = 0
    private var stepEnteredAt = 0L
    private var appVerified = false
    private var targetWindowId: Int? = null
    private var storageWindowId: Int? = null
    private var storageOpenedForJobId: Long? = null
    private var storageOpenedAt = 0L
    private var lastScrollAt = 0L
    private var lastForceStopBounds: Rect? = null
    private var timeout: Runnable? = null
    private var returnRunnable: Runnable? = null
    private var tickerScheduled = false
    private val batchQueue = ArrayDeque<Job>()
    private val batchResults = mutableListOf<BatchResult>()
    private var batchActive = false
    private var batchAction: Action? = null
    private var batchTotal = 0
    private var batchListener: BatchListener? = null

    private val ticker = object : Runnable {
        override fun run() {
            tickerScheduled = false
            consumePendingJob()
            val active = job
            if (active != null) {
                val root = rootInActiveWindow
                if (root != null && root.packageName?.toString() in SETTINGS_PACKAGES) {
                    handle(root, active)
                }
            }
            if (job != null || pendingJob != null) {
                ensureTicker()
            }
        }
    }

    private fun ensureTicker() {
        if (tickerScheduled) return
        tickerScheduled = true
        handler.postDelayed(ticker, TICK_MS)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        consumePendingJob()
        ensureTicker()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        consumePendingJob()
        ensureTicker()
        val active = job ?: return
        val root = rootInActiveWindow ?: event?.source ?: return
        if (root.packageName?.toString() !in SETTINGS_PACKAGES) return
        handle(root, active)
    }

    private fun consumePendingJob() {
        val pending = pendingJob ?: return
        if (SystemClock.elapsedRealtime() - pending.requestedAt > PENDING_JOB_TTL_MS) {
            pendingJob = null
            return
        }
        pendingJob = null
        if (job?.id != pending.id) {
            startJob(pending)
        }
    }

    override fun onInterrupt() {
        cancelBatch(returnToApp = false)
        cancelJob()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        cancelBatch(returnToApp = false)
        cancelJob()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun startJob(newJob: Job) {
        cancelJob()
        job = newJob
        step = if (newJob.action == Action.CLEAR_CACHE) STEP_STORAGE else STEP_FORCE_STOP
        stepEnteredAt = SystemClock.elapsedRealtime()
        appVerified = false
        targetWindowId = null
        storageWindowId = null
        storageOpenedForJobId = null
        storageOpenedAt = 0L
        lastScrollAt = 0L
        lastForceStopBounds = null
        val timeoutRunnable = Runnable {
            if (job?.id == newJob.id) {
                fail("Timed out. Check the app.")
            }
        }
        timeout = timeoutRunnable
        handler.postDelayed(timeoutRunnable, JOB_TIMEOUT_MS)
        ensureTicker()
    }

    private fun handle(root: AccessibilityNodeInfo, active: Job) {
        when (step) {
            STEP_FORCE_STOP, STEP_STORAGE -> {
                val windowId = root.windowId
                val targetWindow = targetWindowId
                if (targetWindow == null) {
                    if (!titleMatches(root, active)) {
                        if (appVerified && isDifferentAppVisible(root, active)) {
                            fail("App Info changed. No action.")
                        }
                        return
                    }
                    targetWindowId = windowId
                } else if (windowId != targetWindow || !titleMatches(root, active)) {
                    fail("App Info changed. No action.")
                    return
                }
                appVerified = true
            }
            STEP_CONFIRM_STOP -> {
                if (isDifferentAppVisible(root, active) ||
                    !isWindowPresent(targetWindowId)
                ) {
                    fail("App Info changed. No action.")
                    return
                }
            }
            STEP_CACHE -> {
                if (isDifferentAppVisible(root, active) ||
                    storageOpenedForJobId != active.id ||
                    SystemClock.elapsedRealtime() - storageOpenedAt > STORAGE_PAGE_TIMEOUT_MS
                ) {
                    fail("Storage changed. No action.")
                    return
                }
                if (root.windowId == targetWindowId) {
                    return
                }
                if (!hasCacheControl(root)) {
                    return
                }
                if (storageWindowId == null) {
                    storageWindowId = root.windowId
                } else if (root.windowId != storageWindowId) {
                    fail("Storage changed. No action.")
                    return
                }
            }
            STEP_CACHE_CONFIRM -> {
                if (isDifferentAppVisible(root, active) ||
                    !isWindowPresent(storageWindowId)
                ) {
                    fail("App Info changed. No action.")
                    return
                }
            }
        }

        when (step) {
            STEP_FORCE_STOP -> handleForceStop(root, active)
            STEP_CONFIRM_STOP -> handleForceStopConfirmation(root, active)
            STEP_STORAGE -> handleStorage(root, active)
            STEP_CACHE -> handleCache(root, active)
            STEP_CACHE_CONFIRM -> handleCacheConfirmation(root, active)
        }
    }

    private fun isWindowPresent(windowId: Int?): Boolean {
        if (windowId == null) return false
        return try {
            val windowList = windows.orEmpty()
            windowList.isNotEmpty() && windowList.any { it.id == windowId }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isTargetAppVisible(
        root: AccessibilityNodeInfo,
        active: Job
    ): Boolean {
        return titleMatches(root, active)
    }

    private fun titleMatches(root: AccessibilityNodeInfo, active: Job): Boolean {
        val label = active.label.trim()
        if (label.isEmpty()) return false
        val idTitle = findById(root, APP_TITLE_ID)?.text?.toString()?.trim().orEmpty()
        if (idTitle.isNotEmpty()) {
            return idTitle.equals(label, ignoreCase = true)
        }
        return topAreaContainsLabel(root, label)
    }

    private fun isDifferentAppVisible(
        root: AccessibilityNodeInfo,
        active: Job
    ): Boolean {
        fun hasDifferentTitle(candidate: AccessibilityNodeInfo): Boolean {
            val title = findById(candidate, APP_TITLE_ID)?.text?.toString()
                ?.trim().orEmpty()
            if (title.isNotEmpty()) {
                return !title.equals(active.label.trim(), ignoreCase = true)
            }
            return hasOtherAppLabel(candidate, active)
        }
        if (hasDifferentTitle(root)) return true
        return try {
            windows.orEmpty().any { window ->
                val windowRoot = window.root ?: return@any false
                val windowPackage = windowRoot.packageName?.toString()
                windowPackage in SETTINGS_PACKAGES && hasDifferentTitle(windowRoot)
            }
        } catch (_: Throwable) {
            true
        }
    }

    private fun topAreaContainsLabel(
        root: AccessibilityNodeInfo,
        label: String
    ): Boolean {
        return try {
            val rootBounds = Rect()
            root.getBoundsInScreen(rootBounds)
            val topLimit = rootBounds.top + rootBounds.height() * 3 / 5
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val text = node.text?.toString()?.trim().orEmpty()
                if (text.equals(label, ignoreCase = true) && node.isVisibleToUser) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    if (bounds.top <= topLimit) return true
                }
                for (index in 0 until node.childCount) {
                    node.getChild(index)?.let { stack.add(it) }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasOtherAppLabel(
        root: AccessibilityNodeInfo,
        active: Job
    ): Boolean {
        val target = active.label.trim().lowercase()
        val otherLabels = active.knownLabelsLower - target
        if (otherLabels.isEmpty()) return false
        return try {
            val rootBounds = Rect()
            root.getBoundsInScreen(rootBounds)
            val topLimit = rootBounds.top + rootBounds.height() * 3 / 5
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val text = node.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty() && node.isVisibleToUser) {
                    val normalized = text.lowercase()
                    if (normalized in otherLabels) {
                        val bounds = Rect()
                        node.getBoundsInScreen(bounds)
                        if (bounds.top <= topLimit) return true
                    }
                }
                for (index in 0 until node.childCount) {
                    node.getChild(index)?.let { stack.add(it) }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleForceStop(root: AccessibilityNodeInfo, active: Job) {
        if (!isTargetAppVisible(root, active)) return
        val forceStop = findById(root, FORCE_STOP_ID)
            ?: findByExactText(root, "Force stop")
                ?.takeIf { it.viewIdResourceName != APP_TITLE_ID }
        if (forceStop != null) {
            if (!hasLabel(forceStop, "Force stop")) {
                fail("Unknown Force stop control. No changes.")
                return
            }
            if (!forceStop.isEnabled) {
                if (active.action == Action.FORCE_STOP_ONLY) {
                    fail("Force stop unavailable. Cache untouched.")
                } else {
                    startCacheFallback("Force stop unavailable. Trying Clear cache.")
                }
                return
            }
            lastForceStopBounds = Rect().also { forceStop.getBoundsInScreen(it) }
            if (clickNodeOrAncestor(forceStop)) {
                setStep(STEP_CONFIRM_STOP)
            } else if (active.action == Action.FORCE_STOP_ONLY) {
                fail("Can't tap Force stop. Cache untouched.")
            } else {
                startCacheFallback("Can't tap Force stop. Trying Clear cache.")
            }
            return
        }
        if (SystemClock.elapsedRealtime() - stepEnteredAt > FORCE_STOP_SEARCH_MS) {
            if (active.action == Action.FORCE_STOP_ONLY) {
                fail("Force stop not found. Cache untouched.")
            } else {
                startCacheFallback("Force stop not found. Trying Clear cache.")
            }
        }
    }

    private fun handleForceStopConfirmation(root: AccessibilityNodeInfo, active: Job) {
        val dialogRoot = findDialogRoot("stop")
        if (dialogRoot == null) {
            if (SystemClock.elapsedRealtime() - stepEnteredAt > DIALOG_SEARCH_MS) {
                fail("No Force stop prompt. No changes.")
            }
            return
        }
        val ok = findById(dialogRoot, ANDROID_BUTTON_1)
            ?: findClickableTextNode(dialogRoot, "OK")
            ?: findClickableTextNode(dialogRoot, "Force stop")
        if (ok == null) {
            if (SystemClock.elapsedRealtime() - stepEnteredAt > DIALOG_SEARCH_MS) {
                fail("No Force stop button. No changes.")
            }
            return
        }
        val okText = ok.text?.toString() ?: ok.contentDescription?.toString()
        if (!okText.equals("OK", ignoreCase = true) &&
            !okText.equals("Force stop", ignoreCase = true)
        ) {
            fail("Unknown Force stop prompt. No changes.")
            return
        }
        val bounds = Rect().also { ok.getBoundsInScreen(it) }
        if (bounds == lastForceStopBounds) return
        if (clickNodeOrAncestor(ok)) {
            complete("Force stop requested for ${active.label}.", backSteps = 1)
        } else {
            fail("Can't tap Force stop. No changes.")
        }
    }

    private fun startCacheFallback(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        setStep(STEP_STORAGE)
    }

    private fun handleStorage(root: AccessibilityNodeInfo, active: Job) {
        if (!isTargetAppVisible(root, active)) return
        val storage = findStorageRow(root) ?: run {
            val now = SystemClock.elapsedRealtime()
            if (now - lastScrollAt > SCROLL_INTERVAL_MS) {
                val scrollable = findScrollable(root)
                if (scrollable != null &&
                    scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                ) {
                    lastScrollAt = now
                    return
                }
            }
            if (now - stepEnteredAt > STORAGE_SEARCH_MS) {
                fail("Storage not found. No changes.")
            }
            return
        }
        if (clickNodeOrAncestor(storage)) {
            storageOpenedForJobId = active.id
            storageOpenedAt = SystemClock.elapsedRealtime()
            setStep(STEP_CACHE)
        } else if (SystemClock.elapsedRealtime() - stepEnteredAt > STORAGE_SEARCH_MS) {
            fail("Can't open Storage. No changes.")
        }
    }

    private fun handleCache(root: AccessibilityNodeInfo, active: Job) {
        val cache = findById(root, CACHE_BUTTON_ID)
            ?: findByExactText(root, "Clear cache")
                ?.takeIf { it.viewIdResourceName != APP_TITLE_ID }
        if (cache == null) {
            if (SystemClock.elapsedRealtime() - stepEnteredAt > CACHE_SEARCH_MS) {
                fail("Clear cache not found. Storage untouched.")
            }
            return
        }
        if (!hasLabel(cache, "Clear cache")) {
            fail("Unknown cache control. No changes.")
            return
        }
        if (!cache.isEnabled) {
            complete(
                "Cache empty or unavailable. No changes.",
                backSteps = 2
            )
            return
        }
        if (clickNodeOrAncestor(cache)) {
            setStep(STEP_CACHE_CONFIRM)
            val jobId = job?.id
            handler.postDelayed({
                if (jobId != null && job?.id == jobId && step == STEP_CACHE_CONFIRM) {
                    val dialogVisible = findDialogRoot("cache") != null
                    if (!dialogVisible) {
                        complete("Cache action sent; not confirmed.", backSteps = 2)
                    }
                }
            }, CACHE_CONFIRM_MS)
        } else {
            fail("Can't tap Clear cache. Storage untouched.")
        }
    }

    private fun handleCacheConfirmation(root: AccessibilityNodeInfo, active: Job) {
        val dialogRoot = findDialogRoot("cache")
        if (dialogRoot != null) {
            val combined = dialogText(dialogRoot).lowercase()
            val hasCache = "cache" in combined || "cached" in combined
            val scrubbed = combined
                .replace("clear cached data", "")
                .replace("cached data", "")
                .replace("cache", "")
            val dangerousPhrases = listOf(
                "clear data",
                "clear storage",
                "delete data",
                "delete all",
                "erase",
                "remove data",
                "wipe",
                "factory reset",
                "reset app",
                "app data",
                "user data",
                "all data",
                "account",
                "media",
                "files"
            )
            if (!hasCache || dangerousPhrases.any { it in scrubbed }) {
                fail("Safety check stopped it. Storage untouched.")
                return
            }

            val confirm = findById(dialogRoot, ANDROID_BUTTON_1)
                ?: findClickableTextNode(dialogRoot, "Clear cache")
                ?: findClickableTextNode(dialogRoot, "OK")
            if (confirm == null) {
                if (SystemClock.elapsedRealtime() - stepEnteredAt > DIALOG_SEARCH_MS) {
                    fail("Unknown cache prompt. No changes.")
                }
                return
            }
            val confirmText = confirm.text?.toString()
                ?: confirm.contentDescription?.toString()
            val validConfirm = confirmText.equals("Clear cache", ignoreCase = true) ||
                confirmText.equals("OK", ignoreCase = true)
            if (!validConfirm) {
                fail("Unknown cache prompt. No changes.")
                return
            }
            if (clickNodeOrAncestor(confirm)) {
                complete("Clear cache requested.", backSteps = 2)
            } else {
                fail("Can't confirm Clear cache. Storage untouched.")
            }
            return
        }

        if (SystemClock.elapsedRealtime() - stepEnteredAt > CACHE_CONFIRM_MS) {
            complete("Cache action sent; not confirmed.", backSteps = 2)
        }
    }

    private fun setStep(newStep: Int) {
        step = newStep
        stepEnteredAt = SystemClock.elapsedRealtime()
    }

    private fun startBatch(
        action: Action,
        targets: List<BatchTarget>,
        knownLabels: Set<String>,
        knownLabelsLower: Set<String>,
        listener: BatchListener
    ) {
        if (batchActive || job != null) {
            listener.onBatchFinished(emptyList())
            return
        }
        batchActive = true
        batchAction = action
        batchResults.clear()
        batchQueue.clear()
        batchTotal = targets.size
        batchListener = listener
        for (target in targets) {
            batchQueue.add(
                Job(
                    packageName = target.packageName,
                    label = target.label,
                    action = action,
                    knownLabels = knownLabels,
                    knownLabelsLower = knownLabelsLower
                )
            )
        }
        advanceBatch()
    }

    private fun advanceBatch() {
        if (!batchActive) return
        val next = batchQueue.removeFirstOrNull()
        if (next == null) {
            finishBatch()
            return
        }
        batchListener?.onBatchProgress(
            batchResults.size,
            batchTotal,
            next.label,
            next.action
        )
        startJob(next)
        if (!openAppInfoForBatch(next.packageName)) {
            batchResults.add(
                BatchResult(
                    next.packageName,
                    next.label,
                    next.action,
                    false,
                    "Can't open App Info"
                )
            )
            clearJob()
            handler.postDelayed({ advanceBatch() }, BATCH_STEP_DELAY_MS)
        }
    }

    private fun finishBatch() {
        val action = batchAction
        val results = batchResults.toList()
        batchActive = false
        batchAction = null
        batchQueue.clear()
        batchResults.clear()
        val listener = batchListener
        batchListener = null
        clearJob()
        returnToApp(if (action == Action.CLEAR_CACHE) 2 else 1)
        listener?.onBatchFinished(results)
    }

    private fun cancelBatch(returnToApp: Boolean = true) {
        val active = job
        val results = batchResults.toMutableList()
        if (batchActive && active != null) {
            results.add(
                BatchResult(
                    active.packageName,
                    active.label,
                    active.action,
                    false,
                    "Accessibility stopped"
                )
            )
        }
        batchQueue.clear()
        batchActive = false
        batchAction = null
        batchResults.clear()
        val listener = batchListener
        batchListener = null
        clearJob()
        if (returnToApp) {
            returnToApp(1)
        }
        listener?.onBatchFinished(results)
    }

    private fun openAppInfoForBatch(packageName: String): Boolean {
        return try {
            val intent = android.content.Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")
            ).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolved = if (android.os.Build.VERSION.SDK_INT >= 33) {
                packageManager.resolveActivity(
                    intent,
                    android.content.pm.PackageManager.ResolveInfoFlags.of(
                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(
                    intent,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                )
            }
            val activityInfo = resolved?.activityInfo ?: return false
            val isSystem = (activityInfo.applicationInfo.flags and
                android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            if (!isSystem) return false
            intent.setClassName(activityInfo.packageName, activityInfo.name)
            startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun complete(message: String, backSteps: Int = 0) {
        if (!batchActive) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
        val active = job
        if (batchActive && active != null) {
            batchResults.add(
                BatchResult(active.packageName, active.label, active.action, true, message)
            )
            clearJob()
            advanceBatch()
            return
        }
        clearJob()
        if (backSteps > 0) {
            returnToApp(backSteps)
        }
    }

    private fun canReturnToApp(foregroundPackage: String?): Boolean {
        if (foregroundPackage == null || foregroundPackage == packageName) return true
        if (foregroundPackage in SETTINGS_PACKAGES) return true
        return foregroundPackage == "com.android.systemui" ||
            foregroundPackage == "com.android.permissioncontroller" ||
            foregroundPackage == "com.google.android.permissioncontroller"
    }

    private fun returnToApp(maxBacks: Int) {
        returnRunnable?.let { handler.removeCallbacks(it) }
        var remaining = maxBacks
        var attempts = 0
        val runnable = object : Runnable {
            override fun run() {
                val currentPackage = rootInActiveWindow?.packageName?.toString()
                if (currentPackage == this@MaintenanceAccessibilityService.packageName) {
                    returnRunnable = null
                    return
                }
                if (attempts == 0 && !canReturnToApp(currentPackage)) {
                    returnRunnable = null
                    return
                }
                if (attempts == 0) {
                    attempts++
                    bringAppToFront()
                    handler.postDelayed(this, BACK_STEP_DELAY_MS)
                    return
                }
                if (currentPackage == null) {
                    if (attempts < MAX_RETURN_ATTEMPTS) {
                        attempts++
                        handler.postDelayed(this, BACK_STEP_DELAY_MS)
                    } else {
                        bringAppToFront()
                        returnRunnable = null
                    }
                    return
                }
                if (currentPackage in SETTINGS_PACKAGES && remaining > 0) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    remaining--
                    attempts++
                    handler.postDelayed(this, BACK_STEP_DELAY_MS)
                } else {
                    bringAppToFront()
                    returnRunnable = null
                }
            }
        }
        returnRunnable = runnable
        handler.postDelayed(runnable, BACK_INITIAL_DELAY_MS)
    }

    private fun bringAppToFront() {
        val taskId = MainActivity.currentTaskId
        if (taskId > 0) {
            try {
                val activityManager =
                    getSystemService(android.app.ActivityManager::class.java)
                val taskExists = activityManager?.appTasks?.any {
                    it.taskInfo?.taskId == taskId
                } == true
                if (taskExists) {
                    activityManager?.moveTaskToFront(taskId, 0)
                    return
                }
            } catch (_: Throwable) {
                // Fall through to a direct activity launch.
            }
        }
        try {
            val intent = android.content.Intent(this, MainActivity::class.java).apply {
                addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            startActivity(intent)
        } catch (_: Throwable) {
            // The Back actions above are the primary return path.
        }
    }

    private fun fail(message: String) {
        if (!batchActive) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
        val active = job
        if (batchActive && active != null) {
            batchResults.add(
                BatchResult(active.packageName, active.label, active.action, false, message)
            )
            clearJob()
            advanceBatch()
            return
        }
        val backSteps = if (step >= STEP_STORAGE) 2 else 1
        clearJob()
        returnToApp(backSteps)
    }

    private fun clearJob() {
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
        handler.removeCallbacks(ticker)
        tickerScheduled = false
        returnRunnable?.let { handler.removeCallbacks(it) }
        returnRunnable = null
        job = null
        pendingJob = null
        step = 0
    }

    private fun cancelJob() {
        clearJob()
    }

    private fun findById(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? {
        return root.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
    }

    private fun findByExactText(
        root: AccessibilityNodeInfo,
        text: String
    ): AccessibilityNodeInfo? {
        val candidates = root.findAccessibilityNodeInfosByText(text) ?: return null
        return candidates.firstOrNull { node ->
            node.text?.toString()?.equals(text, ignoreCase = true) == true ||
                node.contentDescription?.toString()?.equals(text, ignoreCase = true) == true
        }
    }

    private fun findTextNode(
        root: AccessibilityNodeInfo,
        predicate: (String) -> Boolean
    ): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            if (predicate(text) || predicate(description)) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { stack.add(it) }
            }
        }
        return null
    }

    private fun findClickableTextNode(
        root: AccessibilityNodeInfo,
        text: String
    ): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            val nodeText = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            if ((nodeText.equals(text, ignoreCase = true) ||
                    description.equals(text, ignoreCase = true)) &&
                hasClickableAncestor(node)
            ) {
                return node
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { stack.add(it) }
            }
        }
        return null
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.isEnabled) return true
            current = current.parent
        }
        return false
    }

    private fun dialogText(root: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                parts.add(it)
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { stack.add(it) }
            }
        }
        return parts.joinToString(" ")
    }

    private fun findDialogRoot(kind: String): AccessibilityNodeInfo? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots.add(it) }
        try {
            windows.orEmpty().forEach { window ->
                window.root?.let { roots.add(it) }
            }
        } catch (_: Throwable) {
            // Use the active root only.
        }
        for (root in roots) {
            val windowId = root.windowId
            if (windowId == targetWindowId || windowId == storageWindowId) continue
            when (kind) {
                "stop" -> {
                    val title = findTextNode(root) {
                        it.equals("Force stop?", ignoreCase = true) ||
                            it.equals("Force stop", ignoreCase = true)
                    }
                    val message = findTextNode(root) {
                        it.contains("force stop", ignoreCase = true) && it.length > 12
                    }
                    if (title != null && message != null) return root
                }
                "cache" -> {
                    val title = findTextNode(root) {
                        it.equals("Clear cache?", ignoreCase = true) ||
                            it.equals("Clear cache", ignoreCase = true)
                    }
                    val message = findTextNode(root) {
                        it.contains("cache", ignoreCase = true) && it.length > 12
                    }
                    if (title != null && message != null) return root
                }
            }
        }
        return null
    }

    private fun findScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.isScrollable && node.isEnabled) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { stack.add(it) }
            }
        }
        return null
    }

    private fun hasCacheControl(root: AccessibilityNodeInfo): Boolean {
        return findById(root, CACHE_BUTTON_ID) != null ||
            findByExactText(root, "Clear cache") != null
    }

    private fun findStorageRow(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val titles = root.findAccessibilityNodeInfosByViewId(ANDROID_TITLE_ID).orEmpty()
        val storage = titles.firstOrNull { node ->
            isStorageLabel(node.text?.toString())
        }
        if (storage != null) return storage
        return (findByExactText(root, "Storage & cache")
            ?: findByExactText(root, "Storage and cache")
            ?: findByExactText(root, "Storage"))
            ?.takeIf { it.viewIdResourceName != APP_TITLE_ID }
    }

    private fun isStorageLabel(text: String?): Boolean {
        val normalized = text?.trim()?.lowercase() ?: return false
        return normalized == "storage" ||
            normalized == "storage & cache" ||
            normalized == "storage and cache"
    }

    private fun hasLabel(node: AccessibilityNodeInfo, label: String): Boolean {
        val text = node.text?.toString()?.trim()
        val description = node.contentDescription?.toString()?.trim()
        return text.equals(label, ignoreCase = true) ||
            description.equals(label, ignoreCase = true)
    }

    private fun clickNodeOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.isEnabled) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return false
    }

    companion object {
        /** Short setup title for UI that sends the user to 0clean Accessibility. */
        const val ACCESSIBILITY_SETUP_TITLE = "Enable 0clean Accessibility"

        /** Short action label for turning 0clean Accessibility on. */
        const val ACCESSIBILITY_SETUP_ACTION = "Turn on 0clean"

        // Hidden @SystemApi action; not exposed by the public Android SDK.
        private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"

        private const val APP_TITLE_ID = "com.android.settings:id/entity_header_title"
        private const val FORCE_STOP_ID = "com.android.settings:id/forcestop_button"
        private const val CACHE_BUTTON_ID = "com.android.settings:id/cache_button"
        private const val ANDROID_TITLE_ID = "android:id/title"
        private const val ANDROID_BUTTON_1 = "android:id/button1"

        private const val STEP_FORCE_STOP = 0
        private const val STEP_CONFIRM_STOP = 1
        private const val STEP_STORAGE = 10
        private const val STEP_CACHE = 11
        private const val STEP_CACHE_CONFIRM = 12

        private const val JOB_TIMEOUT_MS = 15_000L
        private const val PENDING_JOB_TTL_MS = 10_000L
        private const val TICK_MS = 500L
        private const val FORCE_STOP_SEARCH_MS = 2_500L
        private const val DIALOG_SEARCH_MS = 2_000L
        private const val STORAGE_SEARCH_MS = 2_500L
        private const val SCROLL_INTERVAL_MS = 400L
        private const val BATCH_STEP_DELAY_MS = 300L
        private const val CACHE_SEARCH_MS = 2_500L
        private const val CACHE_CONFIRM_MS = 1_000L
        private const val STORAGE_PAGE_TIMEOUT_MS = 5_000L
        private const val BACK_INITIAL_DELAY_MS = 400L
        private const val BACK_STEP_DELAY_MS = 500L
        private const val MAX_RETURN_ATTEMPTS = 4
        
        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.google.android.settings",
            "com.samsung.android.settings"
        )

        @Volatile private var instance: MaintenanceAccessibilityService? = null
        @Volatile private var pendingJob: Job? = null

        fun request(job: Job) {
            pendingJob = job
            instance?.let {
                it.consumePendingJob()
                it.ensureTicker()
            }
        }

        fun requestBatch(
            action: Action,
            targets: List<BatchTarget>,
            knownLabels: Set<String>,
            knownLabelsLower: Set<String>,
            listener: BatchListener
        ) {
            val service = instance
            if (service == null) {
                listener.onBatchFinished(
                    targets.map {
                        BatchResult(
                            it.packageName,
                            it.label,
                            action,
                            false,
                            "Accessibility is off"
                        )
                    }
                )
                return
            }
            service.startBatch(
                action,
                targets,
                knownLabels,
                knownLabelsLower,
                listener
            )
        }

        fun cancelBatch(returnToApp: Boolean = true) {
            instance?.cancelBatch(returnToApp)
        }

        fun cancelPending() {
            pendingJob = null
            instance?.cancelJob()
        }

        fun disableIfRunning() {
            instance?.disableSelf()
        }

        fun isConnected(): Boolean = instance != null

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                ?: return false
            val expected = ComponentName(context, MaintenanceAccessibilityService::class.java)
            return manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ).any { info ->
                val service = info.resolveInfo?.serviceInfo
                if (service == null || service.packageName != expected.packageName) {
                    return@any false
                }
                val reportedName = service.name
                val fullName = if (reportedName.startsWith(".")) {
                    service.packageName + reportedName
                } else {
                    reportedName
                }
                fullName == expected.className
            }
        }

        /**
         * Opens 0clean's own Accessibility service details/enable page.
         *
         * Fallback order: Accessibility service details, Accessibility settings,
         * then 0clean App Info.
         *
         * @return true if an activity was launched.
         */
        fun openOwnAccessibilitySettings(context: Context): Boolean {
            val appContext = context.applicationContext ?: context
            val service = ComponentName(
                appContext,
                MaintenanceAccessibilityService::class.java
            )
            val details = Intent(ACTION_ACCESSIBILITY_DETAILS).apply {
                putExtra(Intent.EXTRA_COMPONENT_NAME, service.flattenToString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchSystemSettings(appContext, details)) return true

            val accessibility = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchSystemSettings(appContext, accessibility)) return true

            val appInfo = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return launchSystemSettings(appContext, appInfo)
        }

        private fun launchSystemSettings(context: Context, intent: Intent): Boolean {
            return try {
                val packageManager = context.packageManager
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
                val activityInfo = resolved?.activityInfo ?: return false
                val isSystem = (activityInfo.applicationInfo.flags and
                    ApplicationInfo.FLAG_SYSTEM) != 0
                if (!isSystem) return false
                intent.setClassName(activityInfo.packageName, activityInfo.name)
                context.startActivity(intent)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}