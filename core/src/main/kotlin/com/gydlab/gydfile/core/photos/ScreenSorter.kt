package com.gydlab.gydfile.core.photos

/** What GydFile knows about one picture when deciding whether it's a screenshot or a photo of a screen. */
data class PicInfo(
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    /** Camera details from the file (EXIF make, model, exposure); screenshots have none. */
    val cameraMake: String?,
    val hasExposure: Boolean,
    /** The app that saved it, when Android knows. */
    val ownerPackage: String?,
)

enum class PicKind { SCREENSHOT, SCREEN_PHOTO, DOCUMENT, PHOTO }

data class PicVerdict(val info: PicInfo, val kind: PicKind, val reason: String, val confidence: Float)

/**
 * Sorts phone screenshots and camera photos of screens out of the camera roll. Screenshots are
 * certain from their name, folder, the app that made them, or a screen-sized picture with no camera
 * details. Photos of screens need an image check, passed in as labels with confidences.
 */
object ScreenSorter {
    private val shotNames = Regex("(?i)(screenshot|screen_shot|screen shot|screencap|scr_\\d|^scr\\d|capture_\\d|截屏|スクリーンショット)")
    private val shotApps = setOf("com.android.systemui", "com.samsung.android.app.smartcapture", "com.miui.screenshot", "com.oplus.screenshot",
        "com.coloros.screenshot", "com.huawei.screenshot", "com.oneplus.screenshot", "com.vivo.smartshot", "com.motorola.screenshot")
    private val screenLabels = mapOf("monitor" to 1f, "screenshot" to 0.6f, "television" to 0.9f, "computer" to 0.8f, "laptop" to 0.85f,
        "display device" to 1f, "screen" to 1f, "led-backlit lcd display" to 1f, "computer monitor" to 1f, "website" to 0.7f, "web page" to 0.7f)

    /** Screen sizes (in pixels, either way round) a screenshot from this phone would have. */
    fun screenSized(w: Int, h: Int, screens: List<Pair<Int, Int>>): Boolean =
        screens.any { (sw, sh) -> (w == sw && h == sh) || (w == sh && h == sw) }

    fun isScreenshot(p: PicInfo, screens: List<Pair<Int, Int>>): Pair<Boolean, String> = when {
        shotNames.containsMatchIn(p.name) -> true to "its name says it's a screenshot"
        p.path.lowercase().contains("/screenshots/") -> true to "it's in a Screenshots folder"
        p.ownerPackage != null && p.ownerPackage in shotApps -> true to "the phone's screenshot tool saved it"
        p.cameraMake == null && !p.hasExposure && screenSized(p.width, p.height, screens) -> true to "it's exactly screen-sized and has no camera details"
        else -> false to ""
    }

    private val docLabels = setOf("paper", "receipt", "document", "text", "poster", "menu", "newspaper", "book", "envelope", "letter", "handwriting", "id card")

    /**
     * A camera photo of a document: lots of readable text (lines and letters found by the phone's
     * text reader), or a paper-like label with some text.
     */
    fun documentScore(labels: Map<String, Float>, textChars: Int, textLines: Int): Pair<Float, String> {
        val paper = labels.filterKeys { it.lowercase() in docLabels }.values.maxOrNull() ?: 0f
        return when {
            textChars >= 250 && textLines >= 8 -> 0.95f to "it has a page of text"
            textChars >= 120 && textLines >= 5 -> maxOf(0.7f, paper) to "it has several lines of text"
            paper >= 0.6f && textChars >= 40 -> paper to "it looks like paper with writing"
            else -> 0f to ""
        }
    }

    /** Score for a camera photo being a picture of a screen, from image labels (name to confidence). */
    fun screenScore(labels: Map<String, Float>): Pair<Float, String> {
        var best = 0f; var why = ""
        for ((label, conf) in labels) {
            val w = screenLabels[label.lowercase()] ?: continue
            val s = conf * w
            if (s > best) { best = s; why = label }
        }
        return best to why
    }

    fun judge(p: PicInfo, screens: List<Pair<Int, Int>>, labels: Map<String, Float>? = null, textChars: Int = 0, textLines: Int = 0, threshold: Float = 0.6f): PicVerdict {
        val (shot, reason) = isScreenshot(p, screens)
        if (shot) return PicVerdict(p, PicKind.SCREENSHOT, reason, 1f)
        if (labels != null && (p.cameraMake != null || p.hasExposure)) {
            val (score, label) = screenScore(labels)
            if (score >= threshold) return PicVerdict(p, PicKind.SCREEN_PHOTO, "it looks like a photo of a ${label.lowercase()}", score)
            val (doc, why) = documentScore(labels, textChars, textLines)
            if (doc >= threshold) return PicVerdict(p, PicKind.DOCUMENT, why, doc)
        }
        return PicVerdict(p, PicKind.PHOTO, "", 0f)
    }
}
