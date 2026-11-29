package app.drawingapp.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.core.content.FileProvider
import app.drawingapp.canvas.StrokeRenderer
import app.drawingapp.model.Drawing
import app.drawingapp.storage.SvgFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

enum class ExportFormat(val extension: String, val mimeType: String) {
    Png("png", "image/png"),
    Svg("svg", "image/svg+xml"),
}

/** What to export. Exports contain what you see: hidden layers are left out. */
data class ExportOptions(
    val format: ExportFormat = ExportFormat.Png,
    /** PNG only: pixels per canvas unit. */
    val scale: Float = 2f,
    /** True for a white background, false for transparent. */
    val whiteBackground: Boolean = true,
    /** Include picture layers (usually a tracing reference you don't want in the result). */
    val includePictures: Boolean = false,
)

/** Turns drawings into PNG/SVG files and hands them to other apps. */
object Exporter {

    /** Builds the exported file's contents. Runs on a background thread. */
    suspend fun bytes(drawing: Drawing, name: String, options: ExportOptions): ByteArray =
        withContext(Dispatchers.Default) {
            val background = if (options.whiteBackground) 0xFFFFFFFF.toInt() else null
            when (options.format) {
                ExportFormat.Svg ->
                    SvgFormat.write(
                        drawing,
                        name,
                        includeHidden = false,
                        includeAppData = false,
                        background = background,
                        includePictures = options.includePictures,
                    ).toByteArray(Charsets.UTF_8)
                ExportFormat.Png -> {
                    val bitmap = renderPng(drawing, options.scale, background, options.includePictures)
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    bitmap.recycle()
                    out.toByteArray()
                }
            }
        }

    private fun renderPng(drawing: Drawing, requestedScale: Float, background: Int?, includePictures: Boolean): Bitmap {
        val page = SvgFormat.pageBounds(drawing, includeHidden = false, includePictures = includePictures)
        val size = ExportMath.pngSize(page, requestedScale)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (background != null) canvas.drawColor(background)
        canvas.scale(size.scale, size.scale)
        canvas.translate(-page.left, -page.top)
        StrokeRenderer().drawLayers(canvas, drawing, includePictures = includePictures)
        return bitmap
    }

    /** Writes the export to a place the user picked with the system "save" screen. */
    suspend fun writeTo(context: Context, uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Couldn't open the file to write")
        stream.use { it.write(bytes) }
    }

    /** Opens the Android share sheet with the exported file. */
    suspend fun share(context: Context, bytes: ByteArray, fileName: String, format: ExportFormat) {
        val file = withContext(Dispatchers.IO) {
            // Keep only the latest shared file in the cache.
            val dir = File(context.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
            File(dir, fileName).apply { writeBytes(bytes) }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share \"$fileName\""))
    }
}
