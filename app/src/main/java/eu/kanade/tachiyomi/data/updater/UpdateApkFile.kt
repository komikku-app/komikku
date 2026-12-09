package eu.kanade.tachiyomi.data.updater

import java.io.File
import java.io.IOException

/**
 * The file every app update is downloaded to, with a record next to it of what it holds.
 *
 * All releases share the file and a download resumes from the file's length, so the record keeps
 * a download from resuming into another release's APK and tells a complete APK from a partial one.
 * It is a text file, `update.apk.url`: the URL the APK is downloaded from, and on a second line
 * the APK's size once its download is complete, or [REJECTED] when the APK was found invalid.
 *
 * @param isValidApk whether a downloaded file can be read as an APK.
 */
internal class UpdateApkFile(
    dir: File?,
    private val isValidApk: (File) -> Boolean,
) {
    val file = File(dir, "update.apk")

    private val record = File(file.path + ".url")

    /** The URL [file] is or was being downloaded from, if any. */
    val url: String?
        get() = readRecord().firstOrNull()

    /** Whether [file] holds the whole APK downloaded from [url]. */
    fun isDownloaded(url: String): Boolean {
        if (!file.exists()) return false
        val lines = readRecord()
        return lines.getOrNull(0) == url && lines.getOrNull(1)?.toLongOrNull() == file.length()
    }

    /**
     * Whether the APK downloaded from [url] was found invalid, see [reject]. An automatic download
     * shouldn't fetch it again; one the user starts may.
     */
    fun isRejected(url: String): Boolean {
        val lines = readRecord()
        return lines.getOrNull(0) == url && lines.getOrNull(1) == REJECTED
    }

    /**
     * Gets [file] ready for a download of [url]. A partial download of the same URL is kept, so
     * that it resumes. Anything else is deleted: resuming into it would mix two APKs.
     *
     * @throws IOException if what [file] holds can't be deleted, as the download would resume
     * into it.
     */
    fun prepare(url: String) {
        if (this.url != url || isRejected(url)) {
            if (!file.delete() && file.exists()) {
                throw IOException("Can't delete the previous update APK")
            }
            record.writeText(url)
        }
    }

    /**
     * Records that [file] now holds the whole APK of [url].
     *
     * A file that isn't a valid APK is rejected instead, see [reject].
     *
     * @throws IOException if the file isn't a valid APK.
     */
    fun markDownloaded(url: String) {
        if (!isValidApk(file)) {
            reject(url)
            throw IOException("The downloaded update is not a valid APK")
        }
        record.writeText("$url\n${file.length()}")
    }

    /**
     * Deletes the APK of [url] that turned out to be invalid and records that the URL was rejected,
     * so that the next download of it starts over and automatic downloads don't repeat it.
     *
     * Does nothing if [file] is no longer a download of [url]: another release may have replaced
     * it by the time an install of [url] fails.
     */
    fun reject(url: String) {
        if (this.url != url) return
        file.delete()
        record.writeText("$url\n$REJECTED")
    }

    /** Deletes the APK and its record. */
    fun delete() {
        file.delete()
        record.delete()
    }

    private fun readRecord(): List<String> {
        return try {
            record.readLines()
        } catch (_: IOException) {
            emptyList()
        }
    }

    private companion object {
        const val REJECTED = "rejected"
    }
}
