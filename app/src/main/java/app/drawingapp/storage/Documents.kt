package app.drawingapp.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reading files the user picked with the system file picker. */
object Documents {
    /** SVG files can be labelled in different ways depending on where they come from. */
    val SVG_TYPES = arrayOf("image/svg+xml", "application/svg+xml", "text/xml", "application/xml")

    private const val MAX_BYTES = 50 * 1024 * 1024

    /** The file's contents. Throws if it can't be read or is too big to be a sensible drawing. */
    suspend fun readBytes(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= MAX_BYTES) { "File is too big" }
            }
            out.toByteArray()
        } ?: error("Couldn't open the file")
    }

    /** The file's name without ".svg", e.g. "logo", or "Imported drawing" if it has none. */
    suspend fun displayName(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val name = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        name?.substringBeforeLast('.')?.trim()?.ifEmpty { null } ?: "Imported drawing"
    }
}
