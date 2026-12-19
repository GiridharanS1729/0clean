package com.zero.clean

enum class SortField(val label: String) {
    USAGE("Usage"),
    LAST_USED("Last used"),
    STORAGE("Storage"),
    APP_SIZE("App size"),
    DATA_SIZE("Data size"),
    CACHE_SIZE("Cache size"),
    NAME("Name")
}

enum class SortDirection(val label: String) {
    DESC("High to low"),
    ASC("Low to high");

    fun toggled(): SortDirection = if (this == DESC) ASC else DESC
}

object AppSorter {
    fun sort(
        apps: List<AppUsage>,
        field: SortField,
        direction: SortDirection
    ): List<AppUsage> {
        if (field == SortField.NAME) {
            val primary = if (direction == SortDirection.DESC) {
                compareByDescending<AppUsage> { it.label.lowercase() }
            } else {
                compareBy { it.label.lowercase() }
            }
            return apps.sortedWith(primary.thenBy { it.packageName })
        }

        val known = apps.filter { app ->
            when (field) {
                SortField.USAGE -> app.usageAvailable
                SortField.LAST_USED -> app.usageAvailable && app.lastUsedMs > 0L
                SortField.STORAGE -> app.storageBytes != null
                SortField.APP_SIZE -> app.appBytes != null
                SortField.DATA_SIZE -> app.dataBytes != null
                SortField.CACHE_SIZE -> app.cacheBytes != null
                SortField.NAME -> true
            }
        }
        val unknown = apps.filterNot { app ->
            when (field) {
                SortField.USAGE -> app.usageAvailable
                SortField.LAST_USED -> app.usageAvailable && app.lastUsedMs > 0L
                SortField.STORAGE -> app.storageBytes != null
                SortField.APP_SIZE -> app.appBytes != null
                SortField.DATA_SIZE -> app.dataBytes != null
                SortField.CACHE_SIZE -> app.cacheBytes != null
                SortField.NAME -> true
            }
        }

        val primary: Comparator<AppUsage> = when (field) {
            SortField.USAGE -> if (direction == SortDirection.DESC) {
                compareByDescending { it.usageTimeMs }
            } else {
                compareBy { it.usageTimeMs }
            }
            SortField.LAST_USED -> if (direction == SortDirection.DESC) {
                compareByDescending { it.lastUsedMs }
            } else {
                compareBy { it.lastUsedMs }
            }
            SortField.STORAGE -> if (direction == SortDirection.DESC) {
                compareByDescending { it.storageBytes ?: 0L }
            } else {
                compareBy { it.storageBytes ?: 0L }
            }
            SortField.APP_SIZE -> if (direction == SortDirection.DESC) {
                compareByDescending { it.appBytes ?: 0L }
            } else {
                compareBy { it.appBytes ?: 0L }
            }
            SortField.DATA_SIZE -> if (direction == SortDirection.DESC) {
                compareByDescending { it.nonCacheDataBytes ?: 0L }
            } else {
                compareBy { it.nonCacheDataBytes ?: 0L }
            }
            SortField.CACHE_SIZE -> if (direction == SortDirection.DESC) {
                compareByDescending { it.cacheBytes ?: 0L }
            } else {
                compareBy { it.cacheBytes ?: 0L }
            }
            SortField.NAME -> error("Handled above")
        }

        val tieBreakers = when (field) {
            SortField.LAST_USED -> compareByDescending<AppUsage> { it.usageTimeMs }
            else -> compareByDescending<AppUsage> { it.lastUsedMs }
        }.thenBy { it.label.lowercase() }.thenBy { it.packageName }

        return known.sortedWith(primary.then(tieBreakers)) +
            unknown.sortedWith(tieBreakers)
    }
}