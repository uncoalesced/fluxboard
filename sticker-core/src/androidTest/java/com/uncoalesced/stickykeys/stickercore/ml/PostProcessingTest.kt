// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PostProcessingTest {

    @Test
    fun boundingBoxCropper_accuratelyCropsCenteredSubject() {
        val size = 400
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Draw a solid subject in the center: rect from (150, 150) to (250, 250) (size 100x100)
        val paint = Paint().apply { color = Color.RED }
        canvas.drawRect(150f, 150f, 250f, 250f, paint)

        val bounds = BoundingBoxCropper.findContentBounds(bitmap, padding = 4)
        assertNotNull(bounds)
        assertEquals(150 - 4, bounds!!.left)
        assertEquals(150 - 4, bounds.top)
        assertEquals(250 + 4, bounds.right)
        assertEquals(250 + 4, bounds.bottom)

        val cropped = BoundingBoxCropper.cropToContent(bitmap, padding = 4)
        assertEquals(108, cropped.width)
        assertEquals(108, cropped.height)

        bitmap.recycle()
        cropped.recycle()
    }

    @Test
    fun boundingBoxCropper_handlesEmptyTransparentBitmapGracefully() {
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val bounds = BoundingBoxCropper.findContentBounds(bitmap)
        assertNull(bounds)

        val cropped = BoundingBoxCropper.cropToContent(bitmap)
        assertEquals(100, cropped.width)
        assertEquals(100, cropped.height)

        bitmap.recycle()
    }

    @Test
    fun stickerDieCutStroker_producesCleanWhiteBorder() {
        val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.BLUE }
        canvas.drawCircle(100f, 100f, 40f, paint)

        val dieCut = StickerDieCutStroker.applyDieCut(bitmap, strokeWidthPx = 12f)
        assertNotNull(dieCut)
        assertTrue(dieCut.width > 80)
        assertTrue(dieCut.height > 80)

        // Check that at least some white contour pixels exist around the border
        var foundWhiteBorderPixel = false
        val pixels = IntArray(dieCut.width * dieCut.height)
        dieCut.getPixels(pixels, 0, dieCut.width, 0, 0, dieCut.width, dieCut.height)
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val a = (p ushr 24) and 0xFF
            if (a > 200 && r > 240 && g > 240 && b > 240) {
                foundWhiteBorderPixel = true
                break
            }
        }
        assertTrue("Die-cut sticker must contain solid white border pixels", foundWhiteBorderPixel)

        bitmap.recycle()
        dieCut.recycle()
    }
}
