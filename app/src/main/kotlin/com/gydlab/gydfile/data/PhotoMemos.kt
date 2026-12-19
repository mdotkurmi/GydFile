package com.gydlab.gydfile.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.text.TextRecognizer
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.photos.PhotoPrint
import com.gydlab.gydfile.core.photos.PicInfo
import com.gydlab.gydfile.core.photos.PicKind
import com.gydlab.gydfile.core.photos.PicVerdict
import com.gydlab.gydfile.core.photos.ScreenSorter
import com.gydlab.gydfile.core.photos.SimilarPhotos
import com.gydlab.gydfile.core.util.FileMemo
import com.gydlab.gydfile.core.vfs.VEntry
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * What GydFile has already worked out about each photo (its fingerprint for similar photos, and
 * whether it's a screenshot or a picture of a document), so each photo is looked at once.
 * The background check fills these in; the screens read them.
 */
object PhotoMemos {
    private val dir get() = File(GydFileApp.app.filesDir, "gydfile")
    val prints by lazy { FileMemo(File(dir, "photo-prints.tsv")) }
    val sorts by lazy { FileMemo(File(dir, "photo-sorts.tsv")) }

    /** The phone photos the screenshot sorter looks through. */
    fun sortable(app: GydFileApp, skip: Collection<String>): List<VEntry> {
        val root = app.locations.internal.root
        val skipDirs = skip.map { "$root/$it/".lowercase() }
        return app.media.byExtensions(setOf("jpg", "jpeg", "png", "heic", "webp"), 6000).filter { e ->
            val p = e.path.lowercase()
            (p.startsWith("$root/dcim/".lowercase()) || p.startsWith("$root/pictures/".lowercase())) && skipDirs.none { p.startsWith(it) }
        }
    }

    fun screenSizes(c: Context): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        runCatching {
            val d = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            @Suppress("DEPRECATION") DisplayMetrics().also { d.getRealMetrics(it) }.let { out += it.widthPixels to it.heightPixels }
        }
        c.resources.displayMetrics.let { out += it.widthPixels to it.heightPixels }
        return out.distinct()
    }

    /** Fingerprint for similar photos, remembered per file. */
    fun print(e: VEntry): PhotoPrint? {
        val f = File(e.path)
        val mod = f.lastModified(); val len = f.length()
        prints.get(e.path, len, mod)?.split('\t')?.takeIf { it.size == 4 }?.let { p ->
            return PhotoPrint(e.path, p[0].toLongOrNull() ?: return@let, p[1].toInt(), p[2].toInt(), len, p[3].toDouble())
        }
        val p = printOf(e.path, len) ?: return null
        prints.put(e.path, len, mod, "${p.hash}\t${p.width}\t${p.height}\t${p.sharpness}")
        return p
    }

    private fun printOf(path: String, bytes: Long): PhotoPrint? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 96 && bounds.outHeight / (sample * 2) >= 96) sample *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        fun gray(b: Bitmap): IntArray = IntArray(b.width * b.height).also { px ->
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            for (i in px.indices) { val c = px[i]; px[i] = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 }
        }
        val tiny = Bitmap.createScaledBitmap(bmp, 9, 8, true)
        val mid = Bitmap.createScaledBitmap(bmp, 64, 64, true)
        val print = PhotoPrint(path, SimilarPhotos.dHash(gray(tiny)), bounds.outWidth, bounds.outHeight, bytes, SimilarPhotos.sharpness(gray(mid), 64, 64))
        bmp.recycle(); tiny.recycle(); mid.recycle()
        return print
    }

    /** A remembered full verdict (with the on-phone picture checks), if the file hasn't changed. */
    fun rememberedVerdict(f: File): PicVerdict? {
        val v = sorts.get(f.path, f.length(), f.lastModified())?.split('\t', limit = 8)?.takeIf { it.size == 8 } ?: return null
        val kind = runCatching { PicKind.valueOf(v[0]) }.getOrNull() ?: return null
        val info = PicInfo(f.path, f.name, v[2].toIntOrNull() ?: 0, v[3].toIntOrNull() ?: 0, v[4].ifEmpty { null }, v[5] == "1", v[6].ifEmpty { null })
        return PicVerdict(info, kind, v[7], v[1].toFloatOrNull() ?: 0f)
    }

    /**
     * Decides what a picture is. With [lookInside], camera photos are also checked on the phone for
     * screens and printed text. [onChecksMissing] is called when Play services' checks aren't ready.
     */
    suspend fun judge(app: GydFileApp, f: File, screens: List<Pair<Int, Int>>, lookInside: Boolean,
                      labeler: ImageLabeler?, reader: TextRecognizer?, onChecksMissing: () -> Unit = {}): PicVerdict? {
        if (lookInside) rememberedVerdict(f)?.let { return it }
        val exif = runCatching { ExifInterface(f.path) }.getOrNull()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
        if (bounds.outWidth <= 0) return null
        val info = PicInfo(f.path, f.name, bounds.outWidth, bounds.outHeight, exif?.getAttribute(ExifInterface.TAG_MAKE)?.takeIf { it.isNotBlank() },
            exif?.getAttribute(ExifInterface.TAG_EXPOSURE_TIME) != null, app.media.ownerApp(f.path))
        var verdict = ScreenSorter.judge(info, screens)
        var complete = true
        if (verdict.kind == PicKind.PHOTO && lookInside && (info.cameraMake != null || info.hasExposure) && labeler != null && reader != null) {
            val bmp = small(f) ?: return verdict
            try {
                val img = InputImage.fromBitmap(bmp, 0)
                val labels = runCatching { labeler.process(img).await().associate { it.text to it.confidence } }.onFailure { complete = false; onChecksMissing() }.getOrNull()
                val text = runCatching { reader.process(img).await() }.onFailure { complete = false; onChecksMissing() }.getOrNull()
                if (labels != null || text != null) {
                    val lines = text?.textBlocks?.sumOf { it.lines.size } ?: 0
                    verdict = ScreenSorter.judge(info, screens, labels.orEmpty(), text?.text?.count { !it.isWhitespace() } ?: 0, lines)
                }
            } finally { bmp.recycle() }
        }
        if (lookInside && complete) {
            val i = verdict.info
            sorts.put(f.path, f.length(), f.lastModified(), listOf(verdict.kind.name, verdict.confidence.toString(), i.width.toString(), i.height.toString(),
                (i.cameraMake ?: "").replace('\t', ' '), if (i.hasExposure) "1" else "0", (i.ownerPackage ?: "").replace('\t', ' '), verdict.reason.replace('\t', ' ').replace('\n', ' ')).joinToString("\t"))
        }
        return verdict
    }

    /** A small copy for the picture checks: they need about 800 pixels, not 12 megapixels. */
    fun small(f: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 640) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }
}
