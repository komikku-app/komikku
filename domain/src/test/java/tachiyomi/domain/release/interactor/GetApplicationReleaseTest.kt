package tachiyomi.domain.release.interactor

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService
import java.time.Instant

class GetApplicationReleaseTest {

    private lateinit var getApplicationRelease: GetApplicationRelease
    private lateinit var releaseService: ReleaseService
    private lateinit var preference: Preference<Long>

    // KMK -->
    private lateinit var commitCountPreference: Preference<Int>
    // KMK <--

    @BeforeEach
    fun beforeEach() {
        val preferenceStore = mockk<PreferenceStore>()
        preference = mockk()
        every { preferenceStore.getLong(any(), any()) } returns preference
        // KMK -->
        commitCountPreference = mockk()
        every { preferenceStore.getInt(any(), any()) } returns commitCountPreference
        every { commitCountPreference.get() } returns 0
        every { commitCountPreference.set(any()) }.answers { }
        // KMK <--
        releaseService = mockk()

        getApplicationRelease = GetApplicationRelease(releaseService, preferenceStore)
    }

    @Test
    fun `When has update but is preview expect new update`() = runTest {
        every { preference.get() } returns 0
        every { preference.set(any()) }.answers { }

        val releases = listOf(
            Release(
                "r2000",
                "info",
                "http://example.com/release_link",
                "http://example.com/release_link.apk",
            ),
        )

        coEvery { releaseService.releaseNotes(any()) } returns releases

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                isFoss = false,
                isPreview = true,
                commitCount = 1000,
                versionName = "",
                repository = "test",
            ),
        )

        // KMK: Don't cast, will throw exception if the result is different from expected
        result shouldBe GetApplicationRelease.Result.NewUpdate(releases.getLatest()!!)
    }

    @Test
    fun `When has update expect new update`() = runTest {
        every { preference.get() } returns 0
        every { preference.set(any()) }.answers { }

        val releases =
            listOf(
                Release(
                    "v2.0.0",
                    "info",
                    "http://example.com/release_link",
                    "http://example.com/release_link.apk",
                ),
            )

        coEvery { releaseService.releaseNotes(any()) } returns releases

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                isFoss = false,
                isPreview = false,
                commitCount = 0,
                versionName = "v1.0.0",
                repository = "test",
            ),
        )

        // KMK: Don't cast, will throw exception if the result is different from expected
        result shouldBe GetApplicationRelease.Result.NewUpdate(releases.getLatest()!!)
    }

    @Test
    fun `When has no update expect no new update`() = runTest {
        every { preference.get() } returns 0
        every { preference.set(any()) }.answers { }

        val releases = listOf(
            Release(
                "v1.0.0",
                "info",
                "http://example.com/release_link",
                "http://example.com/release_link.apk",
            ),
        )

        coEvery { releaseService.releaseNotes(any()) } returns releases

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                isFoss = false,
                isPreview = false,
                commitCount = 0,
                versionName = "v2.0.0",
                repository = "test",
            ),
        )

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When now is before two days expect no new update`() = runTest {
        every { preference.get() } returns Instant.now().toEpochMilli()
        every { preference.set(any()) }.answers { }

        val releases = listOf(
            Release(
                "v2.0.0",
                "info",
                "http://example.com/release_link",
                "http://example.com/release_link.apk",
            ),
        )

        coEvery { releaseService.releaseNotes(any()) } returns releases

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                isFoss = false,
                isPreview = false,
                commitCount = 0,
                versionName = "v1.0.0",
                repository = "test",
            ),
        )

        coVerify(exactly = 0) { releaseService.latest(any()) }
        coVerify(exactly = 0) { releaseService.releaseNotes(any()) }
        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    // KMK -->
    private fun release(version: String, preRelease: Boolean = false) = Release(
        version = version,
        info = "info $version",
        releaseLink = "http://example.com/$version",
        downloadLink = "http://example.com/$version.apk",
        preRelease = preRelease,
    )

    private fun stableArguments(
        versionName: String,
        commitCount: Int = 0,
        peek: Boolean = false,
    ) = GetApplicationRelease.Arguments(
        isFoss = false,
        isPreview = false,
        commitCount = commitCount,
        versionName = versionName,
        repository = "test",
        peek = peek,
    )

    private fun previewArguments(commitCount: Int) = GetApplicationRelease.Arguments(
        isFoss = false,
        isPreview = true,
        commitCount = commitCount,
        versionName = "",
        repository = "test",
    )

    private fun neverChecked() {
        every { preference.get() } returns 0
        every { preference.set(any()) }.answers { }
    }

    @Test
    fun `When several stable updates expect the smallest newer version only`() = runTest {
        neverChecked()
        val next = release("v1.1.0")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v1.3.0"),
            next,
            release("v1.2.0"),
            release("v0.9.0"),
        )

        val result = getApplicationRelease.await(stableArguments("v1.0.0"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
        val info = (result as GetApplicationRelease.Result.NewUpdate).release.info
        info shouldContain "info v1.1.0"
        info shouldNotContain "v1.2.0"
        info shouldNotContain "v1.3.0"
    }

    @Test
    fun `When several preview updates expect the smallest newer commit count only`() = runTest {
        neverChecked()
        val next = release("r1050")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("r1200"),
            next,
            release("r1100"),
            release("r900"),
        )

        val result = getApplicationRelease.await(previewArguments(commitCount = 1000))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
    }

    @Test
    fun `When installed version is older than all fetched releases expect the oldest one`() = runTest {
        neverChecked()
        val oldest = release("v2.0.0")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v2.3.0"),
            release("v2.2.0"),
            release("v2.1.0"),
            oldest,
        )

        val result = getApplicationRelease.await(stableArguments("v1.0.0"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(oldest).getLatest()!!)
    }

    @Test
    fun `When latest release is the installed version expect no new update`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v1.2.0"),
            release("v1.1.0"),
        )

        val result = getApplicationRelease.await(stableArguments("v1.2.0"))

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When comparing stable versions expect numbers not text`() = runTest {
        neverChecked()
        val next = release("v1.10.0")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(next, release("v1.8.0"))

        val result = getApplicationRelease.await(stableArguments("v1.9.0"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
    }

    @Test
    fun `When versions differ only by trailing zero expect no new update`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.2"))

        val result = getApplicationRelease.await(stableArguments("1.2.0"))

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When smaller pre-release or unparseable tag expect them skipped`() = runTest {
        neverChecked()
        val next = release("v1.2.0")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v1.3.0"),
            next,
            release("v1.1.0", preRelease = true),
            release("nightly"),
            release("v1.x.0"),
        )

        val result = getApplicationRelease.await(stableArguments("v1.0.0"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
    }

    @Test
    fun `When a preview release tag is not a commit count expect it skipped`() = runTest {
        neverChecked()
        val next = release("r2000")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("r12.4"), next)

        val result = getApplicationRelease.await(previewArguments(commitCount = 1000))

        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
    }

    @Test
    fun `When a release tag has fewer parts and is older expect no new update`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.0"))

        val result = getApplicationRelease.await(stableArguments("v1.0.1"))

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When peeking expect all newer versions combined`() = runTest {
        neverChecked()
        val newer = listOf(release("v1.2.0"), release("v1.1.0"))
        coEvery { releaseService.releaseNotes(any()) } returns newer + release("v1.0.0")

        val result = getApplicationRelease.await(stableArguments("v1.0.0", peek = true))

        result shouldBe GetApplicationRelease.Result.NewUpdate(newer.getLatest()!!)
    }

    @Test
    fun `When peeking expect the check not recorded`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.1.0"))

        getApplicationRelease.await(stableArguments("v1.0.0", commitCount = 120, peek = true))

        verify(exactly = 0) { preference.set(any()) }
        verify(exactly = 0) { commitCountPreference.set(any()) }
    }

    @Test
    fun `When peeking finds nothing newer expect no new update`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.0.0"))

        val result = getApplicationRelease.await(stableArguments("v1.0.0", peek = true))

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When checked recently by the same build expect no check`() = runTest {
        every { preference.get() } returns Instant.now().toEpochMilli()
        every { commitCountPreference.get() } returns 100
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v2.0.0"))

        val result = getApplicationRelease.await(stableArguments("v1.0.0", commitCount = 100))

        coVerify(exactly = 0) { releaseService.releaseNotes(any()) }
        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When checked recently but app was updated since expect check right away`() = runTest {
        every { preference.get() } returns Instant.now().toEpochMilli()
        every { preference.set(any()) }.answers { }
        every { commitCountPreference.get() } returns 100
        val next = release("v1.2.0")
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.3.0"), next)

        val result = getApplicationRelease.await(stableArguments("v1.1.0", commitCount = 120))

        coVerify(exactly = 1) { releaseService.releaseNotes(any()) }
        result shouldBe GetApplicationRelease.Result.NewUpdate(listOf(next).getLatest()!!)
        verify { preference.set(any()) }
        verify { commitCountPreference.set(120) }
    }

    @Test
    fun `When no newer release expect the check not recorded`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.0.0"))

        getApplicationRelease.await(stableArguments("v1.0.0", commitCount = 120))

        verify(exactly = 0) { preference.set(any()) }
        verify(exactly = 0) { commitCountPreference.set(any()) }
    }

    @Test
    fun `When getting release notes expect only installed and older versions`() = runTest {
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v1.3.0"),
            release("v1.2.0"),
            release("v1.1.0"),
            release("v1.0.0"),
        )

        val result = getApplicationRelease.awaitReleaseNotes(stableArguments("v1.1.0"))

        result.shouldBeInstanceOf<GetApplicationRelease.Result.NewUpdate>()
        result.release.version shouldBe "v1.1.0"
        result.release.info shouldContain "## v1.1.0"
        result.release.info shouldContain "## v1.0.0"
        result.release.info shouldNotContain "v1.2.0"
        result.release.info shouldNotContain "v1.3.0"
    }

    @Test
    fun `When getting preview release notes expect only installed and older versions`() = runTest {
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("r1200"),
            release("r1100"),
            release("r1000"),
        )

        val result = getApplicationRelease.awaitReleaseNotes(previewArguments(commitCount = 1100))

        result.shouldBeInstanceOf<GetApplicationRelease.Result.NewUpdate>()
        result.release.version shouldBe "r1100"
        result.release.info shouldNotContain "r1200"
    }

    @Test
    fun `When getting release notes older than every fetched release expect no notes`() = runTest {
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("r1200"),
            release("r1100"),
        )

        val result = getApplicationRelease.awaitReleaseNotes(previewArguments(commitCount = 900))

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `When installed version name can't be parsed expect an error`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(release("v1.1.0"))

        val error = shouldThrow<IllegalStateException> {
            getApplicationRelease.await(stableArguments("dev"))
        }

        error.message shouldContain "dev"
        coVerify(exactly = 0) { releaseService.releaseNotes(any()) }
    }

    @Test
    fun `When installed version name can't be parsed expect all release notes`() = runTest {
        val releases = listOf(release("v1.2.0"), release("v1.1.0"))
        coEvery { releaseService.releaseNotes(any()) } returns releases

        val result = getApplicationRelease.awaitReleaseNotes(stableArguments("dev"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(releases.getLatest()!!)
    }

    @Test
    fun `When a backport was published last expect release notes in version order`() = runTest {
        // GitHub lists releases by publish date: v1.13.5 was published after v1.14.0
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("v1.13.5"),
            release("v1.14.0"),
            release("v1.13.4"),
        )

        val result = getApplicationRelease.awaitReleaseNotes(stableArguments("v1.14.0"))

        result shouldBe GetApplicationRelease.Result.NewUpdate(
            listOf(release("v1.14.0"), release("v1.13.5"), release("v1.13.4")).getLatest()!!,
        )
    }

    @Test
    fun `When peeking at releases published out of order expect version order`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } returns listOf(
            release("r1100"),
            release("r1200"),
            release("r900"),
        )

        val result = getApplicationRelease.await(
            previewArguments(commitCount = 1000).copy(forceCheck = true, peek = true),
        )

        result shouldBe GetApplicationRelease.Result.NewUpdate(
            listOf(release("r1200"), release("r1100")).getLatest()!!,
        )
    }

    @Test
    fun `When fetching releases fails expect the check not recorded`() = runTest {
        neverChecked()
        coEvery { releaseService.releaseNotes(any()) } throws IllegalStateException("HTTP 403")

        shouldThrow<IllegalStateException> {
            getApplicationRelease.await(stableArguments("v1.0.0", commitCount = 120))
        }

        verify(exactly = 0) { preference.set(any()) }
        verify(exactly = 0) { commitCountPreference.set(any()) }
    }

    @Test
    fun `When sorting releases by version expect unparseable ones last`() {
        val sorted = listOf(release("nightly"), release("v1.2.0"), release("v1.10.0"), release("v1.9"))
            .map { it to parseReleaseVersion(isPreview = false, versionTag = it.version) }
            .sortedByVersionDescending()

        sorted.map { it.version } shouldBe listOf("v1.10.0", "v1.9", "v1.2.0", "nightly")
    }

    @Test
    fun `When parsing versions expect prefixes and debug suffix ignored`() {
        parseReleaseVersion(isPreview = false, versionTag = "v1.14.2") shouldBe listOf(1, 14, 2)
        parseReleaseVersion(isPreview = false, versionTag = "1.14.2-1234") shouldBe listOf(1, 14, 2)
        parseReleaseVersion(isPreview = true, versionTag = "r1234") shouldBe listOf(1234)
        parseReleaseVersion(isPreview = true, versionTag = "v1.2.3") shouldBe null
        parseReleaseVersion(isPreview = false, versionTag = "nightly") shouldBe null

        compareReleaseVersions(listOf(1, 2), listOf(1, 2, 0)) shouldBe 0
        (compareReleaseVersions(listOf(1, 10), listOf(1, 9, 9)) > 0) shouldBe true
        (compareReleaseVersions(listOf(1), listOf(1, 0, 1)) < 0) shouldBe true
    }
    // KMK <--
}
