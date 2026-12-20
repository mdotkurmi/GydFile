package com.gydlab.gydfile.data

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.gydlab.gydfile.core.vfs.VEntry
import java.io.File

/** Fast look-ups through Android's file index, so lists of photos or recent files don't need a full scan. */
class MediaQueries(private val context: Context) {
    private val uri = MediaStore.Files.getContentUri("external")

    @Suppress("DEPRECATION")
    private fun query(selection: String?, args: Array<String>?, order: String, limit: Int): List<VEntry> {
        val cols = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE)
        val out = mutableListOf<VEntry>()
        runCatching {
            context.contentResolver.query(uri, cols, selection, args, order)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val path = c.getString(0) ?: continue
                    val f = File(path)
                    if (f.isDirectory || path.contains("/.GydFileTrash/")) continue
                    out += VEntry(f.name, path, false, c.getLong(1), c.getLong(2) * 1000, c.getString(3))
                }
            }
        }
        return out
    }

    fun recent(limit: Int = 12): List<VEntry> =
        query("${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.DATA} NOT LIKE '%/.%'", null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC", limit)

    @Suppress("DEPRECATION")
    fun byExtensions(exts: Collection<String>, limit: Int = 2000): List<VEntry> {
        if (exts.isEmpty()) return emptyList()
        val sel = exts.joinToString(" OR ") { "${MediaStore.MediaColumns.DATA} LIKE ?" }
        return query("($sel) AND ${MediaStore.MediaColumns.SIZE} > 0", exts.map { "%.$it" }.toTypedArray(), "${MediaStore.MediaColumns.DATE_MODIFIED} DESC", limit)
    }

    fun search(text: String, limit: Int = 300): List<VEntry> =
        query("${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("%$text%"), "${MediaStore.MediaColumns.DATE_MODIFIED} DESC", limit)

    /**
     * When each photo and video was taken, by path. Copied or downloaded photos keep the camera's
     * date here even when the file itself is newer, so the timeline puts them in the right month.
     */
    @Suppress("DEPRECATION")
    fun takenDates(): Map<String, Long> {
        val out = HashMap<String, Long>()
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA, "datetaken"),
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (1, 3)", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    val t = c.getLong(1)
                    if (t > 0) out[path] = t
                }
            }
        }
        return out
    }

    /** The app that saved a file, when Android knows it (Android 10 and later). */
    @Suppress("DEPRECATION")
    fun ownerApp(path: String): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(path), null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    /** A readable name for an app package, such as "Gmail" for com.google.android.gm. */
    fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}
