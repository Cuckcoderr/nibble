package dev.readonmob.reader.profile

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuietTimeJvmTest {
    @Test fun workWaitsForTheLastTouchToRunOut() = runTest {
        val quiet = QuietTime(2_000) { currentTime }
        quiet.await()
        assertEquals("Nobody touched the screen yet", 0L, currentTime)
        quiet.touched()
        val work = launch { quiet.await() }
        delay(1_500)
        quiet.touched()
        work.join()
        assertEquals("The second touch starts the wait again", 3_500L, currentTime)
    }
}
