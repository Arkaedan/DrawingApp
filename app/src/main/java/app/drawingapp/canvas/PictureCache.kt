package app.drawingapp.canvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.drawingapp.model.LayerImage
import java.util.WeakHashMap

/**
 * Decoded pictures, keyed by the image's bytes, so moving a picture (which keeps the same bytes)
 * doesn't decode it again. Safe to use from any thread.
 */
object PictureCache {
    private val cache = WeakHashMap<ByteArray, Bitmap>()

    fun bitmap(image: LayerImage): Bitmap? = synchronized(cache) {
        cache[image.bytes] ?: BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)?.also {
            cache[image.bytes] = it
        }
    }
}
