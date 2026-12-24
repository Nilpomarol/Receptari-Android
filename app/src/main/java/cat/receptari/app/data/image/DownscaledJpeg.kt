package cat.receptari.app.data.image

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream

private const val JPEG_QUALITY = 85

/**
 * Re-encodes a photo as a JPEG no longer than [maxEdgePx] on its longest side.
 *
 * Cookbook photos come off a modern phone camera at 50 megapixels, so the size is set before
 * decoding rather than after. `ImageDecoder` also turns the picture the way its EXIF tag says;
 * the tag itself is lost on the way to a new JPEG, so nothing later could.
 *
 * Throws [java.io.IOException] when the bytes are not an image.
 */
internal fun downscaledJpeg(bytes: ByteArray, maxEdgePx: Int): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(bytes)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // A file cut short still shows most of its picture.
        decoder.setOnPartialImageListener { true }
        val longestEdge = maxOf(info.size.width, info.size.height)
        if (longestEdge > maxEdgePx) {
            val scale = maxEdgePx.toFloat() / longestEdge
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }
    }
    return ByteArrayOutputStream().use { output ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
        bitmap.recycle()
        output.toByteArray()
    }
}
