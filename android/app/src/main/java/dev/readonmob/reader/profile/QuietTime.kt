package dev.readonmob.reader.profile

import kotlinx.coroutines.delay

/** Work in the background waits here until nobody has touched the screen for [pause] milliseconds, so a swipe has the phone to itself. */
internal class QuietTime(private val pause: Long, private val now: () -> Long) {
    @Volatile private var quietFrom = Long.MIN_VALUE

    fun touched() {
        quietFrom = now() + pause
    }

    suspend fun await() {
        while (true) {
            val left = quietFrom - now()
            if (quietFrom == Long.MIN_VALUE || left <= 0) return
            delay(left)
        }
    }
}
