package exh.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ThrottleManager(
    private val max: Duration = THROTTLE_MAX,
    private val inc: Duration = THROTTLE_INC,
    private val initial: Duration = Duration.ZERO,
    // KMK -->
    // A test seam: the throttle math is time based, so unit tests drive the clock by hand
    private val clock: () -> Duration = { System.currentTimeMillis().milliseconds },
    // KMK <--
) {
    // KMK -->
    // Migration searches several titles at once, so throttle() can be entered from
    // concurrent coroutines and its read/modify/write of the reservation must serialize
    private val mutex = Mutex()
    // KMK <--

    private var lastThrottleTime = Duration.ZERO

    var throttleTime = initial
        private set

    // KMK -->
    // E-Hentai and ExHentai are the only callers (through UpdateMangaFromRemote's
    // throttleFunc), and their extensions share a tight per-IP budget, so they keep sharing
    // this one waiting time and its full 5.5s cap instead of getting a lane per source id
    suspend fun throttle() {
        var previousLastThrottleTime = Duration.ZERO
        var previousThrottleTime = Duration.ZERO
        var reservedTime = Duration.ZERO
        val wait = mutex.withLock {
            previousLastThrottleTime = lastThrottleTime
            previousThrottleTime = throttleTime
            val now = clock()
            val timeDiff = now - lastThrottleTime
            val delayTime = if (timeDiff < throttleTime) throttleTime - timeDiff else Duration.ZERO
            if (throttleTime < max) {
                throttleTime = (throttleTime + inc).coerceAtMost(max)
            }
            reservedTime = now + delayTime
            lastThrottleTime = reservedTime
            delayTime
        }
        if (wait.isPositive()) {
            try {
                delay(wait)
            } catch (e: CancellationException) {
                // Give the slot back, unless a later caller already reserved behind it
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (lastThrottleTime == reservedTime) {
                            lastThrottleTime = previousLastThrottleTime
                            throttleTime = previousThrottleTime
                        }
                    }
                }
                throw e
            }
        }
    }

    // Callers reset before they fan out, never while a throttle() is in flight
    fun resetThrottle() {
        lastThrottleTime = Duration.ZERO
        throttleTime = initial
    }
    // KMK <--

    companion object {
        val THROTTLE_MAX = 5.5.seconds
        val THROTTLE_INC = 20.milliseconds
    }
}
