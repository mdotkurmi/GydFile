package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.photos.PicInfo
import com.gydlab.gydfile.core.photos.PicKind
import com.gydlab.gydfile.core.photos.ScreenSorter
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenSorterTest {
    private val screens = listOf(1080 to 2400)
    private fun pic(name: String, w: Int = 4000, h: Int = 3000, make: String? = "Xiaomi", exp: Boolean = true, owner: String? = null, path: String = "/DCIM/Camera/$name") =
        PicInfo(path, name, w, h, make, exp, owner)

    @Test fun findsScreenshots() {
        assertEquals(PicKind.SCREENSHOT, ScreenSorter.judge(pic("Screenshot_2026-12-19-15-30.jpg", make = null, exp = false), screens).kind)
        assertEquals(PicKind.SCREENSHOT, ScreenSorter.judge(pic("IMG_1.jpg", path = "/DCIM/Screenshots/IMG_1.jpg"), screens).kind)
        assertEquals(PicKind.SCREENSHOT, ScreenSorter.judge(pic("IMG_2.png", 2400, 1080, null, false), screens).kind)
        assertEquals(PicKind.SCREENSHOT, ScreenSorter.judge(pic("x.jpg", owner = "com.android.systemui"), screens).kind)
        // Screen-sized but taken by the camera: a photo.
        assertEquals(PicKind.PHOTO, ScreenSorter.judge(pic("IMG_3.jpg", 1080, 2400), screens).kind)
        assertEquals(PicKind.PHOTO, ScreenSorter.judge(pic("IMG_4.jpg"), screens).kind)
    }

    @Test fun findsPhotosOfScreens() {
        val v = ScreenSorter.judge(pic("IMG_5.jpg"), screens, mapOf("Monitor" to 0.82f, "Room" to 0.9f))
        assertEquals(PicKind.SCREEN_PHOTO, v.kind)
        assertEquals(PicKind.PHOTO, ScreenSorter.judge(pic("IMG_6.jpg"), screens, mapOf("Computer" to 0.6f, "Dog" to 0.9f)).kind)
        // A real screenshot is never called a photo of a screen.
        assertEquals(PicKind.SCREENSHOT, ScreenSorter.judge(pic("Screenshot_1.png", make = null, exp = false), screens, mapOf("Monitor" to 0.99f)).kind)
    }

    @Test fun findsDocuments() {
        assertEquals(PicKind.DOCUMENT, ScreenSorter.judge(pic("IMG_7.jpg"), screens, mapOf("Room" to 0.5f), textChars = 600, textLines = 20).kind)
        assertEquals(PicKind.DOCUMENT, ScreenSorter.judge(pic("IMG_8.jpg"), screens, mapOf("Paper" to 0.8f), textChars = 60, textLines = 3).kind)
        assertEquals(PicKind.PHOTO, ScreenSorter.judge(pic("IMG_9.jpg"), screens, mapOf("Car" to 0.9f), textChars = 12, textLines = 1).kind)
        // A photo of a laptop with text on it counts as a screen, not a document.
        assertEquals(PicKind.SCREEN_PHOTO, ScreenSorter.judge(pic("IMG_10.jpg"), screens, mapOf("Laptop" to 0.9f), textChars = 800, textLines = 30).kind)
    }
}
