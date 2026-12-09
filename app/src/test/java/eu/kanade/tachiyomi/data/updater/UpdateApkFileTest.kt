package eu.kanade.tachiyomi.data.updater

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class UpdateApkFileTest {

    @TempDir
    lateinit var dir: File

    private var validApk = true

    private fun updateApk() = UpdateApkFile(dir) { validApk }

    @Test
    fun `nothing is downloaded before any download`() {
        val updateApk = updateApk()

        updateApk.isDownloaded(URL) shouldBe false
        updateApk.url shouldBe null
    }

    @Test
    fun `a download that hasn't finished isn't downloaded`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("half")

        updateApk.isDownloaded(URL) shouldBe false
        updateApk.url shouldBe URL
    }

    @Test
    fun `a finished download is downloaded for its URL only`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.isDownloaded(URL) shouldBe true
        updateApk.isDownloaded(OTHER_URL) shouldBe false
        updateApk.url shouldBe URL
    }

    @Test
    fun `the record outlives the object that wrote it`() {
        updateApk().apply {
            prepare(URL)
            file.writeText("whole apk")
            markDownloaded(URL)
        }

        updateApk().isDownloaded(URL) shouldBe true
    }

    @Test
    fun `preparing the same URL keeps a partial download so it resumes`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("half")

        updateApk.prepare(URL)

        updateApk.file.readText() shouldBe "half"
    }

    @Test
    fun `preparing another URL deletes what was downloaded`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.prepare(OTHER_URL)

        updateApk.file.exists() shouldBe false
        updateApk.url shouldBe OTHER_URL
        updateApk.isDownloaded(URL) shouldBe false
        updateApk.isDownloaded(OTHER_URL) shouldBe false
    }

    @Test
    fun `an APK without a record is deleted before a download`() {
        val updateApk = updateApk()
        updateApk.file.writeText("left over from an older version")

        updateApk.prepare(URL)

        updateApk.file.exists() shouldBe false
    }

    @Test
    fun `a downloaded APK whose size changed isn't downloaded`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.file.appendText("more")

        updateApk.isDownloaded(URL) shouldBe false
    }

    @Test
    fun `a downloaded APK that was deleted isn't downloaded`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.file.delete()

        updateApk.isDownloaded(URL) shouldBe false
    }

    @Test
    fun `an invalid APK is deleted and its URL rejected instead of recorded`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("not an apk")
        validApk = false

        shouldThrow<IOException> { updateApk.markDownloaded(URL) }

        updateApk.file.exists() shouldBe false
        updateApk.isDownloaded(URL) shouldBe false
        updateApk.isRejected(URL) shouldBe true
        updateApk.isRejected(OTHER_URL) shouldBe false
    }

    @Test
    fun `rejecting a downloaded APK deletes it and rejects its URL`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.reject(URL)

        updateApk.file.exists() shouldBe false
        updateApk.isDownloaded(URL) shouldBe false
        updateApk.isRejected(URL) shouldBe true
    }

    @Test
    fun `rejecting a URL the file no longer holds leaves the other download alone`() {
        val updateApk = updateApk()
        updateApk.prepare(OTHER_URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(OTHER_URL)

        updateApk.reject(URL)

        updateApk.isDownloaded(OTHER_URL) shouldBe true
        updateApk.isRejected(URL) shouldBe false
    }

    @Test
    fun `preparing fails when what the file holds can't be deleted`() {
        val updateApk = updateApk()
        // A directory that isn't empty can't be deleted
        updateApk.file.mkdir()
        File(updateApk.file, "child").writeText("x")

        shouldThrow<IOException> { updateApk.prepare(URL) }

        updateApk.url shouldBe null
    }

    @Test
    fun `a rejected URL can be downloaded again and is no longer rejected once it starts`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("not an apk")
        updateApk.reject(URL)

        updateApk.prepare(URL)

        updateApk.isRejected(URL) shouldBe false
        updateApk.url shouldBe URL
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)
        updateApk.isDownloaded(URL) shouldBe true
    }

    @Test
    fun `a partial or complete download isn't rejected`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("half")
        updateApk.isRejected(URL) shouldBe false

        updateApk.markDownloaded(URL)
        updateApk.isRejected(URL) shouldBe false
    }

    @Test
    fun `delete removes the APK and its record`() {
        val updateApk = updateApk()
        updateApk.prepare(URL)
        updateApk.file.writeText("whole apk")
        updateApk.markDownloaded(URL)

        updateApk.delete()

        updateApk.file.exists() shouldBe false
        updateApk.url shouldBe null
        dir.list()!!.toList() shouldBe emptyList()
    }

    private companion object {
        const val URL = "https://example.org/v1.2.0/app.apk"
        const val OTHER_URL = "https://example.org/v1.3.0/app.apk"
    }
}
