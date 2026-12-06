package eu.kanade.tachiyomi.data.updater

import androidx.work.WorkInfo
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class AppUpdateDownloadJobTest {

    private fun download(url: String, state: WorkInfo.State) = mockk<WorkInfo> {
        every { tags } returns setOf("AppUpdateDownload", "AppUpdateDownload:$url")
        every { this@mockk.state } returns state
    }

    @Test
    fun `a queued, running or blocked download of the URL is unfinished`() {
        for (state in listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)) {
            AppUpdateDownloadJob.hasUnfinishedDownload(listOf(download(URL, state)), URL) shouldBe true
        }
    }

    @Test
    fun `a finished download of the URL isn't unfinished`() {
        for (state in listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)) {
            AppUpdateDownloadJob.hasUnfinishedDownload(listOf(download(URL, state)), URL) shouldBe false
        }
    }

    @Test
    fun `a download of another URL doesn't count`() {
        val infos = listOf(download(OTHER_URL, WorkInfo.State.RUNNING))

        AppUpdateDownloadJob.hasUnfinishedDownload(infos, URL) shouldBe false
    }

    @Test
    fun `no download at all doesn't count`() {
        AppUpdateDownloadJob.hasUnfinishedDownload(emptyList(), URL) shouldBe false
    }

    private companion object {
        const val URL = "https://example.org/v1.2.0/app.apk"
        const val OTHER_URL = "https://example.org/v1.3.0/app.apk"
    }
}
