package tachiyomi.source.local.image

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.source.local.io.LocalSourceFileSystem
import java.io.File
import java.io.IOException
import java.io.InputStream

class LocalCoverManagerTest {

    @TempDir
    lateinit var folder: File

    private val cover get() = File(folder, "cover.jpg")

    private val manga = SManga.create().apply {
        url = "manga"
        title = "manga"
    }

    private val coverFile = mockk<UniFile> {
        every { uri } returns mockk(relaxed = true)
        // Opening a file to write it empties it
        every { openOutputStream() } answers { cover.outputStream() }
    }

    private val directory = mockk<UniFile> {
        every { exists() } returns true
        every { findFile(".nomedia") } returns mockk()
        every { createFile("cover.jpg") } answers {
            cover.createNewFile()
            coverFile
        }
    }

    private val fileSystem = mockk<LocalSourceFileSystem> {
        every { getMangaDirectory(manga.url) } returns directory
        // Telling whether a listed file is an image needs Android, createFile() returns the existing cover instead
        every { getFilesInMangaDirectory(manga.url) } returns emptyList()
    }

    @Test
    fun `picking the cover itself as the new cover keeps it`() {
        cover.writeText("image")

        update(cover.inputStream())

        cover.readText() shouldBe "image"
    }

    @Test
    fun `an image that can't be read leaves no empty cover`() {
        val unreadable = object : InputStream() {
            override fun read(): Int = throw IOException("unreadable")
        }

        shouldThrow<IOException> { update(unreadable) }

        verify(exactly = 0) { directory.createFile(any()) }
        cover.exists() shouldBe false
    }

    private fun update(image: InputStream) {
        LocalCoverManager(mockk(), fileSystem).update(manga, image, encrypted = false)
    }
}
