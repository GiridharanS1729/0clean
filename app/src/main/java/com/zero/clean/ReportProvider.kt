package com.zero.clean

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.database.Cursor
import android.database.MatrixCursor
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

class ReportProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        return when (uri.lastPathSegment?.substringAfterLast('.', "")) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = reportFile(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = reportFile(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns, 1)
        val row = arrayOfNulls<Any>(columns.size)
        for (index in columns.indices) {
            when (columns[index]) {
                OpenableColumns.DISPLAY_NAME -> row[index] = file.name
                OpenableColumns.SIZE -> row[index] = file.length()
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    private fun reportFile(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Missing report name")
        if (!name.matches(Regex("[A-Za-z0-9._-]+"))) {
            throw FileNotFoundException("Invalid report name")
        }
        val context = context ?: throw FileNotFoundException("No context")
        val file = File(File(context.cacheDir, "reports"), name)
        if (!file.isFile) throw FileNotFoundException("Report not found")
        return file
    }
}