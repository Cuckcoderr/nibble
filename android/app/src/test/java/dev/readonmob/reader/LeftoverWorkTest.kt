package dev.readonmob.reader

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each test leaves work behind, and the other one must not meet it. See [LeftoverWork]. */
@RunWith(RobolectricTestRunner::class)
@Category(AndroidHostTest::class)
class LeftoverWorkTest {
    @Test
    fun oneTestLeavesWorkBehind() = meetNothingAndLeaveWork()

    @Test
    fun anotherTestLeavesWorkBehind() = meetNothingAndLeaveWork()

    private fun meetNothingAndLeaveWork() {
        assertFalse("Work of the test before this one still runs", running.get())
        running.set(true)
        CoroutineScope(Dispatchers.Default).launch {
            val end = System.nanoTime() + 1_500_000_000
            while (System.nanoTime() < end) Thread.sleep(10)
            running.set(false)
        }
    }

    private companion object {
        val running = AtomicBoolean()
    }
}
