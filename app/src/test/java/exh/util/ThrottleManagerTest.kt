package exh.util

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ThrottleManagerTest {

    /** The throttle math uses the wall clock, so tests move it by hand. */
    private class FakeClock(var now: Duration = 1.seconds)

    private fun manager(clock: FakeClock) = ThrottleManager(clock = { clock.now })

    /** Each call jumps the clock past the cap, so only the ramp shapes the state. */
    private suspend fun ramp(manager: ThrottleManager, clock: FakeClock) {
        repeat(400) {
            clock.now += ThrottleManager.THROTTLE_MAX
            manager.throttle()
        }
    }

    @Test
    fun `throttle ramps to the 5_5s cap`() = runTest {
        val clock = FakeClock()
        val manager = manager(clock)

        ramp(manager, clock)

        manager.throttleTime shouldBe ThrottleManager.THROTTLE_MAX
        // A clock that does not move waits exactly the current throttle time
        val start = currentTime
        manager.throttle()
        currentTime - start shouldBe ThrottleManager.THROTTLE_MAX.inWholeMilliseconds
    }

    @Test
    fun `concurrent callers are serialized instead of both skipping the wait`() = runTest {
        val clock = FakeClock()
        val manager = manager(clock)

        // Two titles updating E-Hentai targets at the same time. Without the lock both read
        // the same reservation and neither waits; with it the second one books the next slot
        val first = async { manager.throttle() }
        val second = async { manager.throttle() }
        first.await()
        second.await()

        manager.throttleTime shouldBe ThrottleManager.THROTTLE_INC * 2
        currentTime shouldBe ThrottleManager.THROTTLE_INC.inWholeMilliseconds
    }

    @Test
    fun `resetThrottle clears the ramp`() = runTest {
        val clock = FakeClock()
        val manager = manager(clock)
        ramp(manager, clock)
        manager.throttleTime shouldBe ThrottleManager.THROTTLE_MAX

        manager.resetThrottle()

        val start = currentTime
        manager.throttle()
        currentTime - start shouldBe 0L
        manager.throttleTime shouldBe ThrottleManager.THROTTLE_INC
    }

    @Test
    fun `a cancelled wait rolls its reservation back`() = runTest {
        val clock = FakeClock()
        val manager = manager(clock)

        manager.throttle()
        clock.now += 1.milliseconds

        // Reserves 19ms and parks in the delay
        val waiting = launch { manager.throttle() }
        runCurrent()
        waiting.isCompleted shouldBe false
        waiting.cancel()
        waiting.join()

        // The rollback restored the previous reservation, so the next wait is the same 19ms
        // instead of the doubled 59ms a leaked reservation would give
        val start = currentTime
        manager.throttle()
        currentTime - start shouldBe 19L
    }

    @Test
    fun `a cancelled wait keeps the slot a later caller booked behind it`() = runTest {
        val clock = FakeClock()
        val manager = manager(clock)

        manager.throttle()
        clock.now += 1.milliseconds

        // First waiter reserves 19ms, the second one books the slot after it (59ms out)
        val first = launch { manager.throttle() }
        runCurrent()
        val second = launch { manager.throttle() }
        runCurrent()
        first.cancel()
        first.join()

        // The rollback must not rewind past the second reservation: the next caller still
        // books behind it, one full throttle time after it instead of 19ms from now
        val start = currentTime
        manager.throttle()
        currentTime - start shouldBe 119L
        second.join()
    }
}
