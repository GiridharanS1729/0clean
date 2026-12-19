package com.zero.clean

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream

object ReportExporter {
    const val AUTHORITY = "com.giridharans1729.clean.reports"

    private const val PNG_WIDTH = 1080
    private const val PNG_MAX_HEIGHT = 4096
    private const val APPS_PER_PAGE = 20
    private const val REPORT_RETENTION_MS = 60L * 60L * 1000L

    private val reportLock = Any()

    private val COLOR_PRIMARY = 0xFF111111.toInt()
    private val COLOR_BODY = 0xFF222222.toInt()
    private val COLOR_MUTED = 0xFF666666.toInt()
    private val CPU_RAM_WORDS = Regex("\\b(?:CPU|RAM)\\b", RegexOption.IGNORE_CASE)

    enum class Format(val extension: String, val mimeType: String) {
        PDF("pdf", "application/pdf"),
        PNG("png", "image/png")
    }

    data class Content(
        val generatedAt: Long,
        val periodLabel: String,
        val appCount: Int,
        val scopeLabel: String,
        val usageStatusText: String,
        val foregroundTimeText: String,
        val ramText: String,
        val deviceStorageText: String,
        val topUsage: List<AppUsage>,
        val topStorage: List<AppUsage>,
        val detailLines: List<String> = emptyList(),
        val rankOffset: Int = 0
    )

    private data class Line(
        val text: String,
        val style: Style,
        val keepWithNext: Boolean = false
    )

    private enum class Style { TITLE, HEADING, APP, BODY, FOOTER }

    private class MeasuredLine(
        val line: Line,
        val layout: StaticLayout,
        val gap: Float
    )

    fun create(context: Context, format: Format, content: Content): File {
        return synchronized(reportLock) {
            val directory = reportDirectory(context)
            val file = writeReport(directory, format, content, "")
            cleanupReports(directory, setOf(file.name))
            file
        }
    }

    fun createPngPages(context: Context, content: Content): List<File> {
        return synchronized(reportLock) {
            val directory = reportDirectory(context)
            val pages = reportApps(content).chunked(APPS_PER_PAGE)
            val pageCount = maxOf(1, pages.size)
            val files = (0 until pageCount).map { index ->
                val pageContent = content.copy(
                    scopeLabel = if (pageCount > 1) {
                        "${content.scopeLabel} (page ${index + 1}/$pageCount)"
                    } else {
                        content.scopeLabel
                    },
                    topUsage = pages.getOrElse(index) { emptyList() },
                    topStorage = emptyList(),
                    rankOffset = index * APPS_PER_PAGE
                )
                writeReport(
                    directory,
                    Format.PNG,
                    pageContent,
                    if (pageCount > 1) "-p${index + 1}" else ""
                )
            }
            cleanupReports(directory, files.map { it.name }.toSet())
            files
        }
    }

    private fun reportDirectory(context: Context): File {
        return File(context.cacheDir, "reports").apply { mkdirs() }
    }

    private fun writeReport(
        directory: File,
        format: Format,
        content: Content,
        suffix: String
    ): File {
        val id = System.nanoTime()
        val file = File(directory, "0clean-report-$id$suffix.${format.extension}")
        val temp = File(directory, ".0clean-report-$id$suffix.tmp")
        try {
            val written = when (format) {
                Format.PDF -> writePdf(temp, content)
                Format.PNG -> writePng(temp, content)
            }
            if (!written.renameTo(file)) {
                throw java.io.IOException("Unable to finalize report")
            }
            return file
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun cleanupReports(directory: File, keep: Set<String>) {
        val now = System.currentTimeMillis()
        directory.listFiles()
            ?.filter { it.isFile }
            ?.filter { it.name !in keep }
            ?.filter { it.lastModified() < now - REPORT_RETENTION_MS }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(10)
            ?.forEach { it.delete() }
    }

    fun savePngToDownloads(context: Context, file: File): String? {
        return saveToDownloads(context, file, "image/png")
    }

    fun savePdfToDownloads(context: Context, file: File): String? {
        return saveToDownloads(context, file, "application/pdf")
    }

    private fun saveToDownloads(
        context: Context,
        file: File,
        mimeType: String
    ): String? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/0clean"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: throw java.io.IOException("Unable to open Downloads")
            val published = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, published, null, null)
            "${Environment.DIRECTORY_DOWNLOADS}/0clean/${file.name}"
        } catch (_: Throwable) {
            resolver.delete(uri, null, null)
            null
        }
    }

    private fun writePdf(file: File, content: Content): File {
        val paints = pdfPaints()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val contentWidth = (pageWidth - margin * 2).toInt()
        val lines = measureLines(reportLines(content), contentWidth, 1f) { style ->
            paints.forStyle(style)
        }
        val document = PdfDocument()
        var pageNumber = 1
        var page = document.startPage(
            PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
        )
        var canvas = page.canvas
        var y = margin

        fun ensureSpace(height: Float): Boolean {
            if (y + height <= pageHeight - margin || y <= margin) return false
            document.finishPage(page)
            pageNumber++
            page = document.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            )
            canvas = page.canvas
            y = margin
            return true
        }

        try {
            for (index in lines.indices) {
                val item = lines[index]
                val blockHeight = blockHeight(lines, index)
                val keepTogether = blockHeight <= pageHeight - margin * 2
                val pageBreak = ensureSpace(
                    if (keepTogether) blockHeight else item.gap + item.layout.height
                )
                if (!pageBreak) {
                    y += item.gap
                }
                canvas.save()
                canvas.translate(margin, y)
                item.layout.draw(canvas)
                canvas.restore()
                y += item.layout.height
            }
            document.finishPage(page)
            FileOutputStream(file).use { output -> document.writeTo(output) }
        } finally {
            document.close()
        }
        return file
    }

    private fun writePng(file: File, content: Content): File {
        val paints = pngPaints()
        val width = PNG_WIDTH
        val padding = 48
        val contentWidth = width - padding * 2
        val lines = measureLines(reportLines(content), contentWidth, 1.6f) { style ->
            paints.forStyle(style)
        }
        val contentHeight = lines.fold(0f) { total, item ->
            total + item.gap + item.layout.height
        }
        val height = (padding * 2 + contentHeight).coerceAtLeast(1f)
        var scale = (PNG_MAX_HEIGHT / height).coerceAtMost(1f)
        var bitmap: Bitmap
        while (true) {
            val bitmapWidth = (width * scale).toInt().coerceAtLeast(1)
            val bitmapHeight = (height * scale).toInt().coerceAtLeast(1)
            try {
                bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.RGB_565)
                break
            } catch (error: OutOfMemoryError) {
                if (bitmapHeight <= 512) throw error
                scale *= 0.5f
            }
        }
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.save()
        canvas.scale(
            bitmap.width / width.toFloat(),
            bitmap.height / height
        )
        var y = padding.toFloat()
        for (item in lines) {
            y += item.gap
            canvas.save()
            canvas.translate(padding.toFloat(), y)
            item.layout.draw(canvas)
            canvas.restore()
            y += item.layout.height
        }
        canvas.restore()
        FileOutputStream(file).use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        bitmap.recycle()
        return file
    }

    private fun measureLines(
        lines: List<Line>,
        width: Int,
        gapScale: Float,
        paintFor: (Style) -> TextPaint
    ): List<MeasuredLine> {
        var previous: Style? = null
        return lines.map { line ->
            val gap = gapBefore(previous, line.style) * gapScale
            previous = line.style
            MeasuredLine(
                line = line,
                layout = staticLayout(line.text, paintFor(line.style), width),
                gap = gap
            )
        }
    }

    private fun blockHeight(lines: List<MeasuredLine>, index: Int): Float {
        var height = lines[index].gap + lines[index].layout.height
        var cursor = index
        while (lines[cursor].line.keepWithNext && cursor + 1 < lines.size) {
            cursor++
            height += lines[cursor].gap + lines[cursor].layout.height
        }
        return height
    }

    private fun gapBefore(previous: Style?, current: Style): Float {
        if (previous == null) return 0f
        return when (current) {
            Style.TITLE -> 12f
            Style.HEADING -> 12f
            Style.APP -> if (previous == Style.HEADING) 6f else 8f
            Style.FOOTER -> 12f
            Style.BODY -> when (previous) {
                Style.TITLE -> 8f
                Style.HEADING -> 4f
                Style.APP -> 2f
                else -> 3f
            }
        }
    }

    private fun reportLines(content: Content): List<Line> {
        val apps = reportApps(content)
        val detailLines = content.detailLines.filterNot {
            CPU_RAM_WORDS.containsMatchIn(it)
        }
        val singleAppDetails = content.detailLines.isNotEmpty() && apps.size <= 1
        val appCountText = when {
            content.appCount > 0 -> content.appCount.toString()
            apps.isNotEmpty() -> apps.size.toString()
            else -> "-"
        }
        val lines = mutableListOf<Line>()
        lines += Line(
            if (singleAppDetails) "0clean app report" else "0clean report",
            Style.TITLE
        )
        lines += Line("Generated: ${generatedText(content.generatedAt)}", Style.BODY)
        lines += Line(
            "Period: ${valueOrDash(content.periodLabel)} · Apps: $appCountText",
            Style.BODY
        )
        lines += Line("Scope: ${valueOrDash(content.scopeLabel)}", Style.BODY)
        lines += Line("Status: ${valueOrDash(content.usageStatusText)}", Style.BODY)

        if (singleAppDetails) {
            lines += Line("Details", Style.HEADING, keepWithNext = true)
            detailLines.forEach { detail ->
                lines += Line(detail, Style.BODY)
            }
            return lines
        }

        lines += Line("Foreground: ${valueOrDash(content.foregroundTimeText)}", Style.BODY)
        lines += Line("Device storage: ${valueOrDash(content.deviceStorageText)}", Style.BODY)
        lines += Line("Apps", Style.HEADING, keepWithNext = true)
        if (apps.isEmpty()) {
            lines += Line("No app data", Style.BODY)
        } else {
            apps.forEachIndexed { index, app ->
                lines += Line(
                    text = "${content.rankOffset + index + 1}. ${appTitle(app)}" +
                        " - Size: ${storageText(app)}",
                    style = Style.APP,
                    keepWithNext = true
                )
                lines += Line(
                    text = "    Foreground: ${usageText(app)}",
                    style = Style.BODY,
                    keepWithNext = true
                )
                lines += Line(
                    text = "    Last used: ${lastUsedText(app)}",
                    style = Style.BODY
                )
            }
        }
        lines += Line("No root, ADB, or special access is used.", Style.FOOTER)
        return lines
    }

    private fun reportApps(content: Content): List<AppUsage> {
        if (content.topUsage.isEmpty()) return dedupe(content.topStorage)
        if (content.topStorage.isEmpty()) return dedupe(content.topUsage)
        val byPackage = LinkedHashMap<String, AppUsage>(
            content.topUsage.size + content.topStorage.size
        )
        content.topUsage.forEach { app -> byPackage[app.packageName] = app }
        content.topStorage.forEach { app ->
            val existing = byPackage[app.packageName]
            byPackage[app.packageName] = if (existing == null) {
                app
            } else {
                mergeApp(existing, app)
            }
        }
        return byPackage.values.toList()
    }

    private fun dedupe(apps: List<AppUsage>): List<AppUsage> {
        if (apps.size < 2) return apps
        val byPackage = LinkedHashMap<String, AppUsage>(apps.size)
        apps.forEach { app -> byPackage[app.packageName] = app }
        return byPackage.values.toList()
    }

    private fun mergeApp(primary: AppUsage, secondary: AppUsage): AppUsage {
        return primary.copy(
            usageTimeMs = if (primary.usageAvailable) {
                primary.usageTimeMs
            } else {
                secondary.usageTimeMs
            },
            lastUsedMs = maxOf(primary.lastUsedMs, secondary.lastUsedMs),
            storageBytes = primary.storageBytes ?: secondary.storageBytes,
            appBytes = primary.appBytes ?: secondary.appBytes,
            dataBytes = primary.dataBytes ?: secondary.dataBytes,
            cacheBytes = primary.cacheBytes ?: secondary.cacheBytes,
            usageAvailable = primary.usageAvailable || secondary.usageAvailable,
            storageAvailable = primary.storageAvailable || secondary.storageAvailable,
            usageAccessGranted = primary.usageAccessGranted || secondary.usageAccessGranted,
            usageQuerySucceeded = primary.usageQuerySucceeded || secondary.usageQuerySucceeded
        )
    }

    private fun appTitle(app: AppUsage): String {
        return valueOrDash(app.label.ifBlank { app.packageName })
    }

    private fun usageText(app: AppUsage): String {
        return if (app.usageAvailable) {
            Formatters.usageDuration(app.usageTimeMs)
        } else {
            "-"
        }
    }

    private fun storageText(app: AppUsage): String {
        val bytes = app.storageBytes
        return if (app.storageAvailable && bytes != null) {
            Formatters.bytes(bytes)
        } else {
            "-"
        }
    }

    private fun lastUsedText(app: AppUsage): String {
        return if (app.lastUsedMs > 0L) {
            Formatters.exactDateTime(app.lastUsedMs)
        } else {
            "-"
        }
    }

    private fun generatedText(timestamp: Long): String {
        return if (timestamp > 0L) Formatters.exactDateTime(timestamp) else "-"
    }

    private fun valueOrDash(value: String?): String {
        return value?.trim()?.ifEmpty { null } ?: "-"
    }

    @android.annotation.SuppressLint("WrongConstant")
    private fun staticLayout(text: String, paint: TextPaint, width: Int): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.05f)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    private fun textPaint(size: Float, bold: Boolean, color: Int): TextPaint {
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            textSize = size
            typeface = if (bold) {
                Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            } else {
                Typeface.DEFAULT
            }
        }
    }

    private class StylePaints(
        private val title: TextPaint,
        private val heading: TextPaint,
        private val app: TextPaint,
        private val body: TextPaint,
        private val footer: TextPaint
    ) {
        fun forStyle(style: Style): TextPaint = when (style) {
            Style.TITLE -> title
            Style.HEADING -> heading
            Style.APP -> app
            Style.BODY -> body
            Style.FOOTER -> footer
        }
    }

    private fun pdfPaints(): StylePaints {
        return StylePaints(
            title = textPaint(17f, bold = true, color = COLOR_PRIMARY),
            heading = textPaint(11f, bold = true, color = COLOR_PRIMARY),
            app = textPaint(10f, bold = true, color = COLOR_PRIMARY),
            body = textPaint(9.5f, bold = false, color = COLOR_BODY),
            footer = textPaint(8f, bold = false, color = COLOR_MUTED)
        )
    }

    private fun pngPaints(): StylePaints {
        return StylePaints(
            title = textPaint(26f, bold = true, color = COLOR_PRIMARY),
            heading = textPaint(19f, bold = true, color = COLOR_PRIMARY),
            app = textPaint(17f, bold = true, color = COLOR_PRIMARY),
            body = textPaint(16f, bold = false, color = COLOR_BODY),
            footer = textPaint(13f, bold = false, color = COLOR_MUTED)
        )
    }
}