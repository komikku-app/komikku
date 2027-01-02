package eu.kanade.domain.track.store

import android.content.Context
import android.content.SharedPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentHashMap

class DelayedTrackingStoreTest {

    @Test
    fun `a chapter is only removed when no later one is waiting`() {
        val store = trackingQueue(1L to 10.1f)

        store.removeUpTo(1L, 9f)
        store.get(1L) shouldBe 10.1f

        store.removeUpTo(1L, 10.1f)
        store.get(1L) shouldBe null

        store.removeUpTo(1L, 10.1f)
        store.getItems() shouldBe emptyList()
    }
}

/** A real store over preferences kept in memory. */
internal fun trackingQueue(vararg items: Pair<Long, Float>): DelayedTrackingStore {
    val values = ConcurrentHashMap<String, Any>(items.associate { (id, chapter) -> id.toString() to chapter })
    val editor = mockk<SharedPreferences.Editor>(relaxUnitFun = true)
    every { editor.putFloat(any(), any()) } answers {
        values[firstArg()] = secondArg<Float>()
        editor
    }
    every { editor.remove(any()) } answers {
        values.remove(firstArg<String>())
        editor
    }
    val preferences = mockk<SharedPreferences> {
        every { all } answers { values.toMap() }
        every { contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { getFloat(any(), any()) } answers { values[firstArg()] as Float? ?: secondArg() }
        every { edit() } returns editor
    }
    return DelayedTrackingStore(mockk<Context> { every { getSharedPreferences(any(), any()) } returns preferences })
}
