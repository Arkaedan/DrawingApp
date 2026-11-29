package app.drawingapp.storage

import android.content.Context
import android.graphics.Bitmap
import app.drawingapp.canvas.ThumbnailRenderer
import app.drawingapp.model.Drawing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** One saved drawing, as shown in the gallery. */
data class DrawingEntry(
    val id: String,
    val name: String,
    val modified: Long,
    val thumbnail: File,
)

/**
 * Keeps drawings in the app's private storage: `drawings/<id>.svg` plus `drawings/<id>.png`
 * (the gallery thumbnail). All file changes go through one lock so saves never overlap.
 */
class DrawingRepository(private val dir: File) {

    fun newId(): String = UUID.randomUUID().toString()

    suspend fun list(): List<DrawingEntry> = io {
        dir.listFiles { f -> f.extension == "svg" }.orEmpty()
            .map { file ->
                val start = file.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    val n = r.read(buf)
                    if (n > 0) String(buf, 0, n) else ""
                }
                DrawingEntry(
                    id = file.nameWithoutExtension,
                    name = SvgFormat.peekTitle(start)?.ifBlank { null } ?: "Untitled",
                    modified = file.lastModified(),
                    thumbnail = thumbFile(file.nameWithoutExtension),
                )
            }
            .sortedByDescending { it.modified }
    }

    /** Null if there's no such drawing. Throws if the file exists but can't be read. */
    suspend fun load(id: String): SvgFormat.Loaded? = io {
        val file = svgFile(id)
        if (!file.exists()) null else file.inputStream().use { SvgFormat.read(it) }
    }

    suspend fun save(id: String, name: String, drawing: Drawing) = locked {
        writeAtomically(svgFile(id)) { it.writer(Charsets.UTF_8).use { w -> w.write(SvgFormat.write(drawing, name)) } }
        val thumb = ThumbnailRenderer.render(drawing)
        writeAtomically(thumbFile(id)) { thumb.compress(Bitmap.CompressFormat.PNG, 100, it) }
        thumb.recycle()
    }

    suspend fun rename(id: String, newName: String) {
        val loaded = load(id) ?: return
        save(id, newName.trim().ifEmpty { loaded.title }, loaded.drawing)
    }

    suspend fun duplicate(id: String): String? {
        val loaded = load(id) ?: return null
        val copyId = newId()
        save(copyId, "${loaded.title} copy", loaded.drawing)
        return copyId
    }

    suspend fun delete(id: String) = locked {
        svgFile(id).delete()
        thumbFile(id).delete()
    }

    /** "Drawing N", one more than the highest number already used. */
    suspend fun nextName(): String {
        val pattern = Regex("""^Drawing (\d+)$""")
        val highest = list().mapNotNull { pattern.find(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "Drawing ${highest + 1}"
    }

    private fun svgFile(id: String) = File(dir, "$id.svg")
    private fun thumbFile(id: String) = File(dir, "$id.png")

    /** Writes to a temporary file first, then swaps it in, so a crash can't leave a half-written file. */
    private fun writeAtomically(target: File, write: (java.io.OutputStream) -> Unit) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.outputStream().use(write)
        if (!temp.renameTo(target)) {
            target.delete()
            check(temp.renameTo(target)) { "Couldn't save ${target.name}" }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        dir.mkdirs()
        block()
    }

    private suspend fun <T> locked(block: () -> T): T = lock.withLock { io(block) }

    companion object {
        /** One lock for the whole app, so the editor and the gallery never write at the same time. */
        private val lock = Mutex()

        /** Work that must finish even if the screen that started it goes away (e.g. saving on exit). */
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun forApp(context: Context) = DrawingRepository(File(context.filesDir, "drawings"))
    }
}
