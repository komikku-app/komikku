package eu.kanade.tachiyomi.data.export

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import exh.log.xLogW
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

object LibraryExporter {

    data class ExportOptions(
        val includeTitle: Boolean,
        val includeAuthor: Boolean,
        val includeArtist: Boolean,
    )

    suspend fun exportToCsv(
        context: Context,
        uri: Uri,
        favorites: List<Manga>,
        options: ExportOptions,
        onExportComplete: () -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            // KMK -->
            val csvData = generateCsvData(favorites, options).toByteArray()
            val file = UniFile.fromUri(context, uri) ?: throw IOException("Can't write to $uri")
            replaceContent(file, csvData)
            // KMK <--
            onExportComplete()
        }
    }

    // KMK -->
    /** Kept in memory while exporting, since the storage may be full. */
    private const val MAX_RESTORABLE_SIZE = 8L * 1024 * 1024

    /**
     * Opening [file] empties it, so when the new content can't be written, an earlier export that was picked to be
     * replaced is put back. A file over [MAX_RESTORABLE_SIZE] is no library export, and is replaced without that.
     */
    internal fun replaceContent(file: UniFile, content: ByteArray) {
        val previousContent = try {
            file.openInputStream().source().buffer().use {
                // request() is true when there is more than the limit, reading no further than that
                if (it.request(MAX_RESTORABLE_SIZE + 1)) null else it.readByteArray()
            }
        } catch (e: Exception) {
            // Some providers only let the file be written, which is no reason to refuse the export
            xLogW("Can't read the file to replace, it won't be restored if the export fails", e)
            null
        }
        var opened = false
        try {
            // Unlike ContentResolver's, UniFile's stream truncates a file picked to be replaced
            file.openOutputStream().use {
                opened = true
                it.write(content)
            }
        } catch (e: Exception) {
            if (previousContent != null) {
                try {
                    // A file that failed to open is untouched unless it is now empty, and opening it again would only put
                    // it at risk. Once it was opened, reading it proves nothing: a provider may save it after closing.
                    val isIntact = !opened &&
                        runCatching { file.openInputStream().use { it.read() != -1 } }.getOrDefault(false)
                    if (!isIntact) file.openOutputStream().use { it.write(previousContent) }
                } catch (restoreError: Exception) {
                    e.addSuppressed(restoreError)
                }
            }
            throw e
        }
    }
    // KMK <--

    private val escapeRequired = listOf("\r", "\n", "\"", ",")

    private fun generateCsvData(favorites: List<Manga>, options: ExportOptions): String {
        val columnSize = listOf(
            options.includeTitle,
            options.includeAuthor,
            options.includeArtist,
        )
            .count { it }

        val rows = buildList(favorites.size) {
            favorites.forEach { manga ->
                buildList(columnSize) {
                    if (options.includeTitle) add(manga.title)
                    if (options.includeAuthor) add(manga.author)
                    if (options.includeArtist) add(manga.artist)
                }
                    .let(::add)
            }
        }
        return rows.joinToString("\r\n") { columns ->
            columns.joinToString(",") columns@{ column ->
                if (column.isNullOrBlank()) return@columns ""
                if (escapeRequired.any { column.contains(it) }) {
                    column.replace("\"", "\"\"").let { "\"$it\"" }
                } else {
                    column
                }
            }
        }
    }
}
