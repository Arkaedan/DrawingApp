package app.drawingapp.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Reads a picture the user picked, shrinking big photos so drawings stay small and fast. */
object PictureImporter {
    /** Longest side of an imported picture, in pixels. Plenty for tracing. */
    const val MAX_SIDE = 2048

    class Imported(val bytes: ByteArray, val mimeType: String, val pixelWidth: Int, val pixelHeight: Int)

    suspend fun read(context: Context, uri: Uri): Imported = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        // ImageDecoder also turns photos the right way up (EXIF rotation).
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val longest = max(w, h)
            if (longest > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / longest
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
            }
        }
        // Keep transparency if the picture has it; otherwise JPEG keeps photos much smaller.
        val png = bitmap.hasAlpha()
        val out = ByteArrayOutputStream()
        bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        val result = Imported(out.toByteArray(), if (png) "image/png" else "image/jpeg", bitmap.width, bitmap.height)
        bitmap.recycle()
        result
    }
}
