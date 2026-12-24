package cat.receptari.app.data.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DownscaledJpegTest {

    /** A phone held upright stores a landscape image plus "turn this 90 degrees". */
    @Test
    fun turnsThePhotoTheWayItsExifTagSaysAndShrinksIt() {
        val file = File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "exif-test.jpg",
        )
        val landscape = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
            for (x in 0 until 200) for (y in 0 until 200) setPixel(x, y, Color.RED)
        }
        file.outputStream().use { landscape.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file.path).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
            )
            saveAttributes()
        }

        val jpeg = downscaledJpeg(file.readBytes(), maxEdgePx = 100)
        file.delete()

        val result = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(50, result.width)
        assertEquals(100, result.height)
        // Turned clockwise, the red left half ends up on top.
        assertTrue(Color.red(result.getPixel(25, 20)) > 200)
        assertTrue(Color.blue(result.getPixel(25, 80)) > 200)
    }
}
